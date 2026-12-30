package com.orbit.report;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.orbit.common.ClusterLock;

/**
 * 주간 리포트 자동 만들기. orbit.report.auto-generate=true (.env 의 REPORT_AUTO=true) 일 때만 켜져요.
 *
 * <p>"월요일 9시에 한 번" 이 아니라 30분마다 "아직 안 만든 지난주 리포트가 있으면 만든다" 로 검사해요.
 * <ul>
 *   <li>월요일 9시에 서버가 꺼져 있었어도, 그 주 안에 켜면 만들어요</li>
 *   <li>팀원마다 서버를 켜고 같은 DB 에 붙어도 한 서버만 만들어요 (ClusterLock). AI 도 팀마다 한 번만 불러요</li>
 *   <li>그래도 겹치면 weekly_reports 의 unique (team_id, week_start) 로 먼저 저장한 서버만 채팅에 올려요</li>
 *   <li>잠금 안에서는 저장까지만 해요. AI 한마디는 오래 걸릴 수 있어서 잠금을 푼 뒤에 하나씩 채워요</li>
 * </ul>
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "orbit.report.auto-generate", havingValue = "true")
public class ReportScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReportScheduler.class);

    private final ReportService service;
    private final ClusterLock lock;
    private final int generateHour;

    public ReportScheduler(ReportService service, ClusterLock lock,
                           @Value("${orbit.report.generate-hour:9}") int generateHour) {
        this.service = service;
        this.lock = lock;
        this.generateHour = generateHour;
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${orbit.report.check-interval:PT30M}")
    void run() {
        Map<Long, ReportDtos.Report> made = new LinkedHashMap<>();
        lock.runIfFree(ClusterLock.Job.WEEKLY_REPORT, () -> saveMissing(made));
        made.forEach((teamId, report) -> {
            try {
                service.addAiComment(teamId, report);
            } catch (RuntimeException e) {
                log.warn("주간 리포트 AI 한마디를 채우지 못했어요: 팀 {} · 리포트 {}", teamId, report.id(), e);
            }
        });
    }

    /** @param made 이번에 저장한 팀 → 리포트 */
    private void saveMissing(Map<Long, ReportDtos.Report> made) {
        Optional<LocalDate> week = ReportService.weekToGenerate(service.now(), generateHour);
        if (week.isEmpty()) {
            return;
        }
        for (Long teamId : service.teamsWithoutReport(week.get())) {
            try {
                service.save(teamId, week.get()).ifPresent(report -> made.put(teamId, report));
            } catch (RuntimeException e) {
                // 한 팀이 실패해도 다른 팀은 계속 만들어요. 다음 검사 때 다시 시도해요
                log.warn("주간 리포트를 만들지 못했어요: 팀 {} · {} 주", teamId, week.get(), e);
            }
        }
        if (!made.isEmpty()) {
            log.info("{} 주 주간 리포트 {}개를 만들었어요", week.get(), made.size());
        }
    }
}

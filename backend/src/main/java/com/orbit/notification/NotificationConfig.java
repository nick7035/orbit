package com.orbit.notification;

import java.time.Clock;
import java.time.ZoneId;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.orbit.common.ClusterLock;

/** 알림 설정: 시계(한국 시간), 마감 알림 정기 검사 */
@Configuration
@EnableScheduling
public class NotificationConfig {

    /** 알림 시각 계산용 시계. 방해 금지·마감일은 모두 한국 시간 기준이에요 */
    @Bean
    public Clock clock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }

    /** 마감 알림 정기 검사 (기본 10분마다, app.notification.deadline-check-interval 로 바꿀 수 있어요) */
    @Component
    static class DeadlineAlertScheduler {

        private static final Logger log = LoggerFactory.getLogger(DeadlineAlertScheduler.class);

        private final DeadlineAlertService service;
        private final ClusterLock lock;

        DeadlineAlertScheduler(DeadlineAlertService service, ClusterLock lock) {
            this.service = service;
            this.lock = lock;
        }

        @Scheduled(initialDelayString = "${app.notification.deadline-check-initial-delay:PT1M}",
                fixedDelayString = "${app.notification.deadline-check-interval:PT10M}")
        void run() {
            try {
                // 서버가 여러 대여도 한 서버만 검사해요 (같은 알림을 동시에 보내려다 한쪽이 통째로 되돌려지는 일 방지)
                lock.runIfFree(ClusterLock.Job.DEADLINE_ALERT, () -> {
                    var result = service.check();
                    if (result.sent() > 0) {
                        log.info("마감 알림 {}개를 보냈어요", result.sent());
                    }
                });
            } catch (RuntimeException e) {
                // 한 번 실패해도 다음 검사는 계속 돌아요 (보낸 기록도 함께 되돌려져서 다음에 다시 보내요)
                log.warn("마감 알림 검사 실패", e);
            }
        }
    }
}

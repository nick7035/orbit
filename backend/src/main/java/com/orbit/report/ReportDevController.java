package com.orbit.report;

import java.time.LocalDate;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 개발용: 월요일을 기다리지 않고 리포트를 바로 만들어요 (시연·확인용).
 * orbit.auth.dev-header=true (.env 의 DEV_AUTH=true) 일 때만 켜져요.
 */
@Tag(name = "개발용")
@RestController
@RequestMapping("/api/dev/reports")
@ConditionalOnProperty(name = "orbit.auth.dev-header", havingValue = "true")
public class ReportDevController {

    private final ReportService service;

    public ReportDevController(ReportService service) {
        this.service = service;
    }

    @Operation(summary = "주간 리포트 지금 만들기",
            description = "그 팀의 그 주 리포트를 만들어 저장하고 팀 채팅에 올려요. 이미 있으면 그대로 둬요. "
                    + "weekStart 를 비우면 지난주예요")
    @PostMapping("/run")
    public Map<String, Object> run(@RequestParam long teamId,
                                   @Parameter(description = "그 주의 아무 날짜 (YYYY-MM-DD). 비우면 지난주")
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                                   LocalDate weekStart) {
        LocalDate week = weekStart != null ? ReportService.weekStartOf(weekStart)
                : ReportService.weekStartOf(service.now().toLocalDate()).minusWeeks(1);
        return service.generate(teamId, week)
                .<Map<String, Object>>map(r -> Map.of("created", true, "reportId", r.id(), "weekStart", week))
                .orElseGet(() -> Map.of("created", false, "weekStart", week, "message", "그 주 리포트가 이미 있어요"));
    }
}

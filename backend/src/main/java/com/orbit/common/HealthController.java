package com.orbit.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 화면 ↔ 서버 ↔ DB 가 모두 연결됐는지 확인하는 API */
@Tag(name = "상태 확인", description = "서버·DB 연결 확인")
@RestController
@RequestMapping("/api")
public class HealthController {

    private static final Logger log = LoggerFactory.getLogger(HealthController.class);

    private final JdbcTemplate jdbc;

    public HealthController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Operation(summary = "서버·DB 연결 확인")
    @GetMapping("/health")
    public ApiResponse<HealthResponse> health() {
        try {
            jdbc.queryForObject("select 1", Integer.class);
            return ApiResponse.ok(new HealthResponse("orbit", true));
        } catch (RuntimeException e) {
            // 로그인 없이 열리는 API 라 버전·오류 내용은 응답에 담지 않고 서버 로그에만 남겨요
            log.warn("DB 연결 확인 실패: {}", e.getMessage());
            return ApiResponse.ok(new HealthResponse("orbit", false));
        }
    }

    public record HealthResponse(String app, boolean ok) {
    }
}

package com.orbit.market;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 마켓 서버가 켜졌는지 확인용 (첫날 뼈대) */
@Tag(name = "마켓", description = "외주·마켓 공통")
@RestController
@RequestMapping("/api/market")
public class MarketPingController {

    @Operation(summary = "마켓 확인", description = "마켓 API 가 살아 있으면 ok 를 돌려줘요")
    @GetMapping("/ping")
    public ApiResponse<Map<String, String>> ping() {
        return ApiResponse.ok(Map.of("market", "ok"));
    }
}

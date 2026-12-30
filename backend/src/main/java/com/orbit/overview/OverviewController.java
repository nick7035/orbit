package com.orbit.overview;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 팀 현황 한 번에 (B 담당) */
@Tag(name = "팀 현황 한 번에", description = "대시보드 + 최근 파일 + 다가오는 일정 + 최종 마감 + 내 일 메모 (팀원만)")
@RestController
@RequestMapping("/api/teams/{teamId}")
public class OverviewController {

    private final OverviewService overviewService;

    public OverviewController(OverviewService overviewService) {
        this.overviewService = overviewService;
    }

    @Operation(summary = "팀 현황 한 번에 보기",
            description = "진행률(팀·나·팀원별), 마감 임박, 내 할 일, 내 일 메모, 최근 파일, 다가오는 일정, 최종 마감까지 남은 날을 한 번에 줘요")
    @GetMapping("/overview")
    public ApiResponse<OverviewDtos.Overview> overview(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(overviewService.overview(teamId, userId));
    }
}

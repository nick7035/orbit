package com.orbit.dashboard;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "대시보드", description = "팀 현황을 한 번에 (팀원만)")
@RestController
@RequestMapping("/api/teams/{teamId}")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @Operation(summary = "대시보드 보기",
            description = "진행률(팀 전체·나·팀원별), 마감 임박 할 일, 내 할 일 목록을 한 번에 줘요")
    @GetMapping("/dashboard")
    public ApiResponse<DashboardDtos.Dashboard> dashboard(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(dashboardService.dashboard(teamId, userId));
    }
}

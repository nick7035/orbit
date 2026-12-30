package com.orbit.overview.layout;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "대시보드 배치", description = "팀 현황 화면의 위젯 배치 (팀원마다 따로)")
@RestController
@RequestMapping("/api/teams/{teamId}/dashboard-layout")
public class DashboardLayoutController {

    private final DashboardLayoutService service;

    public DashboardLayoutController(DashboardLayoutService service) {
        this.service = service;
    }

    @Operation(summary = "내 대시보드 배치 보기",
            description = "저장한 적이 없으면 layout 은 null. DB 에 V44 를 실행하기 전에는 available 이 false")
    @GetMapping
    public ApiResponse<DashboardLayoutDtos.Loaded> load(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.load(teamId, userId));
    }

    @Operation(summary = "내 대시보드 배치 저장",
            description = "본문 {\"version\": 읽은 버전, \"layout\": {\"widgets\": [...]}}. "
                    + "다른 창에서 먼저 저장했으면 200 에 conflict=true 와 지금 배치를 줘요")
    @PutMapping
    public ApiResponse<DashboardLayoutDtos.Saved> save(@PathVariable Long teamId, @RequestBody String body,
                                                       @LoginUser Long userId) {
        return ApiResponse.ok(service.save(teamId, userId, body));
    }
}

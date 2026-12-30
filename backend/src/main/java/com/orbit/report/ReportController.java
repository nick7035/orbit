package com.orbit.report;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "주간 리포트", description = "한 주 동안 팀이 한 일, 목표 달성, 다음 주에 할 일 (팀원만)")
@RestController
@RequestMapping("/api/teams/{teamId}/reports")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @Operation(summary = "리포트 목록",
            description = "저장된 주간 리포트. 최신 주부터. 요약 숫자(완료·밀림·진행률)와 목표 달성만 줘요")
    @GetMapping
    public ApiResponse<List<ReportDtos.ReportListItem>> list(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(reportService.list(teamId, userId));
    }

    @Operation(summary = "이번 주 미리 보기",
            description = "이번 주(월요일~지금) 리포트를 바로 계산해서 줘요. 저장하지 않아요. "
                    + "목표 = 이번 주에 마감인 카드, 다음 주에 할 일 = 밀린 일 + 다음 주에 마감인 카드")
    @GetMapping("/preview")
    public ApiResponse<ReportDtos.Report> preview(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(reportService.preview(teamId, userId));
    }

    @Operation(summary = "리포트 하나", description = "저장된 리포트 전체. 만든 때의 모습 그대로예요")
    @GetMapping("/{reportId}")
    public ApiResponse<ReportDtos.Report> get(@PathVariable Long teamId, @PathVariable Long reportId,
                                              @LoginUser Long userId) {
        return ApiResponse.ok(reportService.get(teamId, reportId, userId));
    }
}

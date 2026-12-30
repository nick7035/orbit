package com.orbit.market.report;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.admin.MarketAdminDtos.Paged;
import com.orbit.market.report.MarketReportDtos.HandleForm;
import com.orbit.market.report.MarketReportDtos.MyReport;
import com.orbit.market.report.MarketReportDtos.ReportForm;
import com.orbit.market.report.MarketReportDtos.ReportGroup;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 마켓 신고 API */
@Tag(name = "마켓 신고", description = "서비스·의뢰·프로필·리뷰·메시지·대화방 신고와 관리자 처리")
@RestController
@RequestMapping("/api/market")
public class MarketReportController {

    private final MarketReportService service;

    public MarketReportController(MarketReportService service) {
        this.service = service;
    }

    @Operation(summary = "신고하기", description = "targetType: SERVICE | REQUEST | PROFILE | REVIEW | MESSAGE | THREAD. 신고한 순간의 내용이 같이 저장돼요")
    @PostMapping("/reports")
    public ApiResponse<Void> report(@RequestBody ReportForm form, @LoginUser Long userId) {
        service.report(userId, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "내가 한 신고", description = "최근 100개")
    @GetMapping("/reports/mine")
    public ApiResponse<List<MyReport>> mine(@LoginUser Long userId) {
        return ApiResponse.ok(service.mine(userId));
    }

    @Operation(summary = "신고 목록 (관리자)", description = "같은 대상끼리 묶어요. status: OPEN | ACTIONED | DISMISSED")
    @GetMapping("/admin/reports")
    public ApiResponse<Paged<ReportGroup>> list(@RequestParam(required = false) String status, @RequestParam(defaultValue = "1") int page,
                                                @LoginUser Long userId) {
        return ApiResponse.ok(service.list(userId, status, page));
    }

    @Operation(summary = "신고 처리 (관리자)", description = "result: STOP(서비스·의뢰) | HIDE(리뷰) | WARN | DISMISS. 같은 대상의 신고가 한 번에 끝나요")
    @PostMapping("/admin/reports/{id}/handle")
    public ApiResponse<Void> handle(@PathVariable long id, @RequestBody HandleForm form, @LoginUser Long userId) {
        service.handle(userId, id, form);
        return ApiResponse.ok();
    }
}

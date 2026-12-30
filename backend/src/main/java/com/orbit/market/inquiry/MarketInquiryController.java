package com.orbit.market.inquiry;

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
import com.orbit.market.inquiry.MarketInquiryDtos.AnswerForm;
import com.orbit.market.inquiry.MarketInquiryDtos.HelpForm;
import com.orbit.market.inquiry.MarketInquiryDtos.HelpSent;
import com.orbit.market.inquiry.MarketInquiryDtos.InquiryForm;
import com.orbit.market.inquiry.MarketInquiryDtos.InquiryRow;
import com.orbit.market.inquiry.MarketInquiryDtos.MyInquiry;
import com.orbit.market.inquiry.MarketInquiryDtos.UnreadCount;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 마켓 문의 사항 API */
@Tag(name = "마켓 문의 사항", description = "관리자에게 문의하기와 답변")
@RestController
@RequestMapping("/api/market")
public class MarketInquiryController {

    private final MarketInquiryService service;

    public MarketInquiryController(MarketInquiryService service) {
        this.service = service;
    }

    @Operation(summary = "문의하기", description = "role: CLIENT | WORKER (문의한 화면). 사진은 3장까지, 만든 문의 번호를 돌려줘요")
    @PostMapping("/inquiries")
    public ApiResponse<Long> ask(@RequestBody InquiryForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.ask(userId, form));
    }

    @Operation(summary = "외주에서 도움 청하기", description = "reason: HelpReason. 의뢰인이 QUALITY·NO_RESPONSE 를 고르면 해결될 때까지 자동 확정을 멈춰요")
    @PostMapping("/contracts/{contractId}/inquiries")
    public ApiResponse<HelpSent> help(@PathVariable long contractId, @RequestBody HelpForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.askHelp(userId, contractId, form));
    }

    @Operation(summary = "내 문의", description = "최근 100개")
    @GetMapping("/inquiries")
    public ApiResponse<List<MyInquiry>> mine(@LoginUser Long userId) {
        return ApiResponse.ok(service.mine(userId));
    }

    @Operation(summary = "안 읽은 답변 수")
    @GetMapping("/inquiries/unread-count")
    public ApiResponse<UnreadCount> unread(@LoginUser Long userId) {
        return ApiResponse.ok(new UnreadCount(service.unread(userId)));
    }

    @Operation(summary = "답변을 읽었어요")
    @PostMapping("/inquiries/{id}/read")
    public ApiResponse<Void> read(@PathVariable long id, @LoginUser Long userId) {
        service.read(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "문의 목록 (관리자)", description = "status: OPEN(답변 전) | HELD(돈이 멈춘 것) | ANSWERED. 돈이 멈춘 것, 오래 기다린 것부터")
    @GetMapping("/admin/inquiries")
    public ApiResponse<Paged<InquiryRow>> list(@RequestParam(required = false) String status, @RequestParam(required = false) String q,
                                               @RequestParam(defaultValue = "1") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.list(userId, status, q, page));
    }

    @Operation(summary = "답변하기 (관리자)")
    @PostMapping("/admin/inquiries/{id}/answer")
    public ApiResponse<Void> answer(@PathVariable long id, @RequestBody AnswerForm form, @LoginUser Long userId) {
        service.answer(userId, id, form.answer());
        return ApiResponse.ok();
    }
}

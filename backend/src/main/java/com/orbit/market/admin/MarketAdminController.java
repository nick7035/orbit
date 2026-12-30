package com.orbit.market.admin;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.admin.MarketAdminActions.ActionRow;
import com.orbit.market.admin.MarketAdminDtos.ContractRow;
import com.orbit.market.admin.MarketAdminDtos.Me;
import com.orbit.market.admin.MarketAdminDtos.MemberRow;
import com.orbit.market.admin.MarketAdminDtos.Paged;
import com.orbit.market.admin.MarketAdminDtos.ReasonForm;
import com.orbit.market.admin.MarketAdminDtos.RequestRow;
import com.orbit.market.admin.MarketAdminDtos.ReviewRow;
import com.orbit.market.admin.MarketAdminDtos.ServiceRow;
import com.orbit.market.admin.MarketAdminDtos.Summary;
import com.orbit.market.admin.MarketAdminDtos.WithdrawalRow;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 마켓 관리자 페이지 API. 수수료·돈 흐름은 contract/AdminFeeController 에 있어요 */
@Tag(name = "마켓 관리자", description = "회원·서비스·의뢰·외주 보기, 멈추기, 리뷰 숨기기, 멈춘 외주 풀기. 설정의 관리자 이메일만 쓸 수 있어요")
@RestController
@RequestMapping("/api/market/admin")
public class MarketAdminController {

    private final MarketAdminService service;

    public MarketAdminController(MarketAdminService service) {
        this.service = service;
    }

    @Operation(summary = "내가 관리자인지", description = "canAct 가 false 면 처리 기록 표(V104)가 없어서 보기만 돼요")
    @GetMapping("/me")
    public ApiResponse<Me> me(@LoginUser Long userId) {
        return ApiResponse.ok(service.me(userId));
    }

    @Operation(summary = "대시보드", description = "처리할 일과 마켓 전체 숫자")
    @GetMapping("/summary")
    public ApiResponse<Summary> summary(@LoginUser Long userId) {
        return ApiResponse.ok(service.summary(userId));
    }

    @Operation(summary = "마켓 회원", description = "role: CLIENT | WORKER")
    @GetMapping("/members")
    public ApiResponse<Paged<MemberRow>> members(@RequestParam(required = false) String q, @RequestParam(required = false) String role,
                                                 @RequestParam(defaultValue = "1") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.members(userId, q, role, page));
    }

    @Operation(summary = "서비스", description = "status: PUBLISHED | PAUSED | STOPPED(관리자가 멈춤)")
    @GetMapping("/services")
    public ApiResponse<Paged<ServiceRow>> services(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
                                                   @RequestParam(defaultValue = "1") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.services(userId, q, status, page));
    }

    @Operation(summary = "서비스 판매 멈추기")
    @PostMapping("/services/{id}/stop")
    public ApiResponse<Void> stopService(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.stopService(userId, id, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "멈춘 서비스 풀기", description = "주인이 다시 판매를 시작할 수 있게 돼요")
    @PostMapping("/services/{id}/release")
    public ApiResponse<Void> releaseService(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.releaseService(userId, id, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "멈춘 서비스 지우기", description = "되돌릴 수 없어요")
    @PostMapping("/services/{id}/delete")
    public ApiResponse<Void> deleteService(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.deleteService(userId, id, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "의뢰", description = "status: OPEN | CLOSED | AWARDED | STOPPED(관리자가 멈춤)")
    @GetMapping("/requests")
    public ApiResponse<Paged<RequestRow>> requests(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
                                                   @RequestParam(defaultValue = "1") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.requests(userId, q, status, page));
    }

    @Operation(summary = "의뢰 멈추기")
    @PostMapping("/requests/{id}/stop")
    public ApiResponse<Void> stopRequest(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.stopRequest(userId, id, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "멈춘 의뢰 풀기", description = "의뢰인이 다시 열 수 있게 돼요")
    @PostMapping("/requests/{id}/release")
    public ApiResponse<Void> releaseRequest(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.releaseRequest(userId, id, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "멈춘 의뢰 지우기", description = "되돌릴 수 없어요")
    @PostMapping("/requests/{id}/delete")
    public ApiResponse<Void> deleteRequest(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.deleteRequest(userId, id, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "외주", description = "status: PENDING_PAYMENT | IN_PROGRESS | COMPLETED | CANCELLED | WAITING(수락 대기) | LATE(마감 지남)")
    @GetMapping("/contracts")
    public ApiResponse<Paged<ContractRow>> contracts(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
                                                     @RequestParam(defaultValue = "1") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.contracts(userId, q, status, page));
    }

    @Operation(summary = "멈춘 외주 풀기 (문의 해결)", description = "id 는 문의의 disputeId. reason 이 처리 내용으로 남고 의뢰인·전문가에게 가요. 환불·지급은 하지 않아요")
    @PostMapping("/disputes/{id}/resolve")
    public ApiResponse<Void> resolveDispute(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.resolveDispute(userId, id, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "리뷰", description = "filter: LOW(별점 2점 이하) | HIDDEN(숨긴 것)")
    @GetMapping("/reviews")
    public ApiResponse<Paged<ReviewRow>> reviews(@RequestParam(required = false) String q, @RequestParam(required = false) String filter,
                                                 @RequestParam(defaultValue = "1") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.reviews(userId, q, filter, page));
    }

    @Operation(summary = "리뷰 숨기기")
    @PostMapping("/reviews/{id}/hide")
    public ApiResponse<Void> hideReview(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.setReviewHidden(userId, id, true, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "숨긴 리뷰 다시 보이기")
    @PostMapping("/reviews/{id}/show")
    public ApiResponse<Void> showReview(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.setReviewHidden(userId, id, false, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "숨긴 리뷰 지우기", description = "되돌릴 수 없어요")
    @PostMapping("/reviews/{id}/delete")
    public ApiResponse<Void> deleteReview(@PathVariable long id, @RequestBody ReasonForm form, @LoginUser Long userId) {
        service.deleteReview(userId, id, form.reason());
        return ApiResponse.ok();
    }

    @Operation(summary = "출금 내역", description = "계좌번호는 뒤 4자리만")
    @GetMapping("/withdrawals")
    public ApiResponse<Paged<WithdrawalRow>> withdrawals(@RequestParam(defaultValue = "1") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.withdrawals(userId, page));
    }

    @Operation(summary = "관리자 처리 기록")
    @GetMapping("/actions")
    public ApiResponse<Paged<ActionRow>> actions(@RequestParam(defaultValue = "1") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.actions(userId, page));
    }
}

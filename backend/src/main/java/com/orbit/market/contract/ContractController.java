package com.orbit.market.contract;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.contract.ContractDtos.ContractListItem;
import com.orbit.market.contract.ContractDtos.ContractView;
import com.orbit.market.contract.ContractDtos.DepositRequest;
import com.orbit.market.contract.ContractDtos.NoteRequest;
import com.orbit.market.contract.ContractDtos.PaymentInfo;
import com.orbit.market.contract.ContractDtos.ReplyRequest;
import com.orbit.market.contract.ContractDtos.ReviewRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 외주 진행 API (마켓 C).
 * 계약 "만들기" 는 API 가 아니라 A·B 서비스가 {@link ContractService#start} 를 직접 불러요.
 */
@Tag(name = "외주 진행", description = "외주 계약·단계·계약금과 잔금 송금 기록 (의뢰인과 작업자만). 돈은 의뢰인이 작업자에게 직접 보내요")
@RestController
@RequestMapping("/api/market")
public class ContractController {

    private final ContractService service;
    private final ContractProgressService progress;

    public ContractController(ContractService service, ContractProgressService progress) {
        this.service = service;
        this.progress = progress;
    }

    @Operation(summary = "내 외주 목록", description = "내가 맡긴 외주(의뢰인)와 맡은 외주(작업자·팀원). waitingForMe = 내가 할 차례")
    @GetMapping("/contracts")
    public ApiResponse<List<ContractListItem>> mine(@LoginUser Long userId) {
        return ApiResponse.ok(service.mine(userId));
    }

    @Operation(summary = "외주 프로젝트 보기",
            description = "계약·단계·납품 기록·정산·후기. role 이 CLIENT 면 팀 내부 정보(수수료)는 빠져요")
    @GetMapping("/contracts/{contractId}")
    public ApiResponse<ContractView> get(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.get(contractId, userId));
    }

    @Operation(summary = "작업 현황 (읽기 전용)",
            description = "외주 팀 공간의 할 일 보드를 의뢰인도 볼 수 있게: 칸별 카드(제목·담당자·마감·체크리스트), 진행률, 최근 움직임. "
                    + "카드 설명·댓글·채팅·파일은 빠져요. 팀 공간이 없으면 available=false")
    @GetMapping("/contracts/{contractId}/progress")
    public ApiResponse<ContractProgressService.Progress> progress(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(progress.get(contractId, userId));
    }

    // ── 계약금 ──────────────────────────────────────────────

    @Operation(summary = "계약금 보내기 화면 정보", description = "계약금·송금 안내·단계별 잔금. 의뢰인만")
    @GetMapping("/payments/{orderId}")
    public ApiResponse<PaymentInfo> payment(@PathVariable String orderId, @LoginUser Long userId) {
        return ApiResponse.ok(service.paymentInfo(orderId, userId));
    }

    @Operation(summary = "계약금 보냈어요 (의뢰인)", description = "작업자에게 확인해 달라고 알려요. 두 번 눌러도 한 번만 처리돼요")
    @PostMapping("/payments/{orderId}/sent")
    public ApiResponse<ContractView> depositSent(@PathVariable String orderId, @LoginUser Long userId) {
        return ApiResponse.ok(service.markDepositSent(orderId, userId));
    }

    @Operation(summary = "결제하기 (의뢰인, 안전결제)", description = "총액을 결제하면 Orbit 이 보관하고 작업이 시작돼요. 지금은 모의 결제예요. body: {method: CARD|TRANSFER}")
    @PostMapping("/payments/{orderId}/pay")
    public ApiResponse<ContractView> pay(@PathVariable String orderId, @RequestBody(required = false) java.util.Map<String, String> body,
                                         @LoginUser Long userId) {
        return ApiResponse.ok(service.payEscrow(orderId, userId, body == null ? null : body.get("method")));
    }

    @Operation(summary = "계약금 받았어요 (작업자)", description = "외주가 시작돼요. 의뢰인이 '보냈어요' 를 누르지 않았어도 돼요")
    @PostMapping("/contracts/{contractId}/deposit/received")
    public ApiResponse<ContractView> depositReceived(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.confirmDeposit(contractId, userId));
    }

    @Operation(summary = "외주 팀 공간 만들기 (작업자)",
            description = "계약금 확인 때 저절로 만들어져요. 그 전에 시작한 외주용. 이미 있으면 그대로")
    @PostMapping("/contracts/{contractId}/workspace")
    public ApiResponse<ContractView> workspace(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.openWorkspace(contractId, userId));
    }

    @Operation(summary = "AI 로 외주 할 일 뽑기 (작업자)",
            description = "팀 공간에 단계별 화면·API·디자인 할 일 카드를 AI 가 쪼개 넣어요. 몇 초 걸려요. {added: 넣은 개수}")
    @PostMapping("/contracts/{contractId}/workspace/plan")
    public ApiResponse<java.util.Map<String, Integer>> planWorkspace(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.planWorkspace(contractId, userId));
    }

    @Operation(summary = "계약금 비율·송금 안내 바꾸기 (작업자)",
            description = "depositPct 10~50 은 의뢰인이 보내기 전에만. transferGuide 는 받는 곳 안내 (빈 글이면 지워요)")
    @PutMapping("/contracts/{contractId}/deposit")
    public ApiResponse<ContractView> deposit(@PathVariable Long contractId, @RequestBody DepositRequest body,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(service.updateDeposit(contractId, userId, body.depositPct(), body.transferGuide()));
    }

    @Operation(summary = "취소된 외주 목록에서 지우기", description = "나에게서만 숨겨요. 상대의 기록은 그대로예요")
    @PostMapping("/contracts/{contractId}/hide")
    public ApiResponse<Void> hide(@PathVariable Long contractId, @LoginUser Long userId) {
        service.hide(contractId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "취소", description = "결제·계약금 전에는 작업자는 언제든, 의뢰인은 '보냈어요' 전에만. 안전결제는 결제 뒤라도 납품이 없으면 둘 다 바로 취소(전액 환불)")
    @PostMapping("/contracts/{contractId}/cancel")
    public ApiResponse<ContractView> cancel(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.cancel(contractId, userId));
    }

    @Operation(summary = "취소 요청 (결제 뒤, 납품이 있을 때)", description = "의뢰인·작업자 모두. 보관 중인 돈 전액이 환불돼요. 상대가 수락하거나 24시간 답이 없으면 취소가 끝나요 (이미 승인된 단계는 그대로)")
    @PostMapping("/contracts/{contractId}/cancel-request")
    public ApiResponse<ContractView> requestCancel(@PathVariable Long contractId, @RequestBody CancelRequestForm form,
                                                   @LoginUser Long userId) {
        return ApiResponse.ok(service.requestCancel(contractId, userId, form.reason()));
    }

    @Operation(summary = "취소 요청 수락 (요청받은 쪽)", description = "보관금이 환불되고 외주가 취소돼요")
    @PostMapping("/contracts/{contractId}/cancel-request/accept")
    public ApiResponse<ContractView> acceptCancel(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.respondCancel(contractId, userId, true));
    }

    @Operation(summary = "취소 요청 거절 (요청받은 쪽)")
    @PostMapping("/contracts/{contractId}/cancel-request/decline")
    public ApiResponse<ContractView> declineCancel(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.respondCancel(contractId, userId, false));
    }

    @Operation(summary = "취소 요청 거두기 (요청한 쪽)")
    @PostMapping("/contracts/{contractId}/cancel-request/withdraw")
    public ApiResponse<ContractView> withdrawCancel(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.withdrawCancel(contractId, userId));
    }

    public record CancelRequestForm(String reason) {
    }

    // ── 납품 · 승인 · 수정 요청 ─────────────────────────────────

    @Operation(summary = "납품 (작업자)", description = "단계는 순서대로. note 에 결과물 설명·링크")
    @PostMapping("/contracts/{contractId}/milestones/{milestoneId}/submit")
    public ApiResponse<ContractView> submit(@PathVariable Long contractId, @PathVariable Long milestoneId,
                                            @RequestBody(required = false) NoteRequest body, @LoginUser Long userId) {
        return ApiResponse.ok(service.submit(contractId, milestoneId, userId, body == null ? null : body.note()));
    }

    @Operation(summary = "승인 (의뢰인)", description = "그 단계 잔금을 보낼 차례가 돼요. 모든 단계 승인 + 잔금을 다 받으면 외주 완료")
    @PostMapping("/contracts/{contractId}/milestones/{milestoneId}/approve")
    public ApiResponse<ContractView> approve(@PathVariable Long contractId, @PathVariable Long milestoneId,
                                             @RequestBody(required = false) NoteRequest body, @LoginUser Long userId) {
        return ApiResponse.ok(service.approve(contractId, milestoneId, userId, body == null ? null : body.note()));
    }

    @Operation(summary = "수정 요청 (의뢰인)", description = "note 필수. 무료 수정 횟수를 다 썼으면 409 (메시지로 합의)")
    @PostMapping("/contracts/{contractId}/milestones/{milestoneId}/revision")
    public ApiResponse<ContractView> revision(@PathVariable Long contractId, @PathVariable Long milestoneId,
                                                @RequestBody NoteRequest body, @LoginUser Long userId) {
        return ApiResponse.ok(service.requestRevision(contractId, milestoneId, userId, body.note()));
    }

    @Operation(summary = "무료 수정 1회 늘리기 (작업자)", description = "무료 수정을 다 썼을 때만 (남아 있으면 409). 팀 외주는 팀장·관리자만")
    @PostMapping("/contracts/{contractId}/revisions/add")
    public ApiResponse<ContractView> addRevision(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.addRevision(contractId, userId));
    }

    @Operation(summary = "잔금 보냈어요 (의뢰인)", description = "승인한 단계의 잔금. 작업자에게 확인해 달라고 알려요")
    @PostMapping("/contracts/{contractId}/milestones/{milestoneId}/sent")
    public ApiResponse<ContractView> balanceSent(@PathVariable Long contractId, @PathVariable Long milestoneId,
                                                 @LoginUser Long userId) {
        return ApiResponse.ok(service.markBalanceSent(contractId, milestoneId, userId));
    }

    @Operation(summary = "잔금 받았어요 (작업자)", description = "팀이면 팀장이 받아요. 다 받으면 외주 완료")
    @PostMapping("/contracts/{contractId}/milestones/{milestoneId}/received")
    public ApiResponse<ContractView> balanceReceived(@PathVariable Long contractId, @PathVariable Long milestoneId,
                                                     @LoginUser Long userId) {
        return ApiResponse.ok(service.confirmBalance(contractId, milestoneId, userId));
    }

    // ── 팀 · 후기 · 분쟁 ─────────────────────────────────────

    @Operation(summary = "후기 쓰기 (의뢰인)", description = "외주가 끝난 뒤, 외주당 하나 (도중에 취소됐으면 승인한 단계가 있을 때만)")
    @PostMapping("/contracts/{contractId}/review")
    public ApiResponse<ContractView> review(@PathVariable Long contractId, @RequestBody ReviewRequest body,
                                            @LoginUser Long userId) {
        return ApiResponse.ok(service.review(contractId, userId, body.rating(), body.content()));
    }

    @Operation(summary = "후기 고치기 (쓴 의뢰인)")
    @PutMapping("/contracts/{contractId}/review")
    public ApiResponse<ContractView> updateReview(@PathVariable Long contractId, @RequestBody ReviewRequest body,
                                                  @LoginUser Long userId) {
        return ApiResponse.ok(service.updateReview(contractId, userId, body.rating(), body.content()));
    }

    @Operation(summary = "후기 지우기 (쓴 의뢰인)", description = "전문가 답글도 같이 지워져요. 다시 쓸 수 있어요")
    @DeleteMapping("/contracts/{contractId}/review")
    public ApiResponse<ContractView> deleteReview(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.deleteReview(contractId, userId));
    }

    @Operation(summary = "후기 답글 지우기 (작업자)")
    @DeleteMapping("/contracts/{contractId}/review/reply")
    public ApiResponse<ContractView> deleteReply(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.deleteReply(contractId, userId));
    }

    @Operation(summary = "후기 답글 (작업자)", description = "다시 보내면 고쳐요")
    @PostMapping("/contracts/{contractId}/review/reply")
    public ApiResponse<ContractView> reply(@PathVariable Long contractId, @RequestBody ReplyRequest body,
                                           @LoginUser Long userId) {
        return ApiResponse.ok(service.reply(contractId, userId, body.reply()));
    }

    @Operation(summary = "해결됐어요 (도움을 청한 쪽)", description = "멈췄던 자동 확정이 다시 돌아요. 도움 청하기는 /contracts/{id}/inquiries")
    @PostMapping("/contracts/{contractId}/disputes/close")
    public ApiResponse<ContractView> closeDispute(@PathVariable Long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.closeDispute(contractId, userId));
    }
}

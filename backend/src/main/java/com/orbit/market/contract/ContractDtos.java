package com.orbit.market.contract;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 외주 진행(계약) 주고받는 모양.
 *
 * <p>A(서비스 구매)와 B(이 팀으로 결정, 견적 수락)는 {@link ContractDraft} 를 만들어
 * {@link ContractService#start(ContractDraft)} 를 불러요. 이 모양을 바꿀 때는 A·B 에게 먼저 알려 주세요.
 */
public final class ContractDtos {

    private ContractDtos() {
    }

    // ── 계약 만들기 (A·B 가 불러요) ─────────────────────────────

    /** 시작 경로 (contracts.source). 1차는 이 세 가지만 */
    public enum Source { PACKAGE, REQUEST, QUOTE }

    /** 단계 하나. 비율(%)은 모든 단계를 더하면 100 */
    public record MilestoneDraft(String title, int ratioPct, LocalDate dueDate) {
    }

    /**
     * 계약 만들기 요청.
     *
     * @param source        시작 경로
     * @param clientId      의뢰인 users.id
     * @param profileId     작업자 market_profiles.id (팀이면 팀 프로필)
     * @param title         외주 이름 (예: 서비스 제목, 의뢰 제목)
     * @param totalAmount   총액 (원)
     * @param revisions     무료 수정 횟수
     * @param milestones    단계 목록 (비율 합 100)
     * @param packageId     source = PACKAGE 일 때
     * @param requestId     source = REQUEST 일 때
     * @param applicationId source = REQUEST 일 때 (고른 지원)
     * @param quoteId       source = QUOTE 일 때
     * @param options       서비스 구매에서 고른 추가 옵션 [{optionId, title, price}] (없으면 빈 목록)
     */
    public record ContractDraft(
            Source source,
            long clientId,
            long profileId,
            String title,
            int totalAmount,
            int revisions,
            List<MilestoneDraft> milestones,
            Long packageId,
            Long requestId,
            Long applicationId,
            Long quoteId,
            List<Map<String, Object>> options) {
    }

    /** 계약을 만들고 돌려주는 값. orderId 로 계약금 보내기 화면(/market/pay/{orderId})을 열어요 */
    public record ContractStarted(long contractId, String orderId) {
    }

    // ── 화면이 보내는 것 ────────────────────────────────────

    public record NoteRequest(String note) {
    }

    public record ReviewRequest(int rating, String content) {
    }

    public record ReplyRequest(String reply) {
    }

    /**
     * 계약금·송금 안내 바꾸기 (작업자). 보내지 않을 값은 null.
     *
     * @param depositPct    계약금 비율 10~50 (의뢰인이 보내기 전에만)
     * @param transferGuide 송금 안내 (받는 곳). 빈 글이면 지워요
     */
    public record DepositRequest(Integer depositPct, String transferGuide) {
    }

    /** 외주 화면에서 도움을 청한 사람의 역할, 하고 있던 단계, 자동 확정을 멈췄으면 그 기록 번호 */
    public record HelpContext(Role role, String step, Long holdId) {
    }

    // ── 화면에 보여 주는 것 ──────────────────────────────────

    /** 보는 사람: 의뢰인(CLIENT) 또는 작업자(WORKER, 팀이면 팀원 모두) */
    public enum Role { CLIENT, WORKER }

    public record Person(long id, String name) {
    }

    /** 작업자: 팀 프로필이면 팀 이름, 개인이면 사람 이름 */
    public record Worker(long profileId, String name, Long teamId) {
    }

    /**
     * 계약금. status: READY(보내기 전) → SENT(의뢰인이 보냈다고 표시) → PAID(작업자가 받았다고 확인).
     * dueAt = READY 일 때 이때까지 안 보내면 자동 취소 (아니면 null)
     */
    public record PaymentView(String orderId, int amount, String status, String provider, OffsetDateTime sentAt,
                              OffsetDateTime paidAt, OffsetDateTime dueAt) {
    }

    public record SubmissionView(long id, String note, String submittedBy, OffsetDateTime submittedAt,
                                 String response, String responseNote, OffsetDateTime respondedAt) {
    }

    /**
     * 단계 잔금 (승인하면 생겨요). status: PENDING(보내기 전) → SENT(의뢰인이 보냈다고 표시) → PAID(작업자가 받았다고 확인).
     * fee·amount 는 작업자에게만 (의뢰인에게는 null)
     */
    public record SettlementView(int gross, Integer fee, Integer amount, String status, OffsetDateTime sentAt,
                                 OffsetDateTime paidAt) {
    }

    public record MilestoneView(long id, int sortOrder, String title, int ratioPct, int gross, LocalDate dueDate,
                                String status, int revisionCount, OffsetDateTime submittedAt,
                                OffsetDateTime approvedAt, OffsetDateTime autoApproveAt,
                                List<SubmissionView> submissions, SettlementView settlement) {
    }

    public record ReviewView(int rating, String content, OffsetDateTime createdAt, String reply,
                             OffsetDateTime repliedAt) {
    }

    /** 자동 확정을 멈춘 기록 (화면에는 문의로 보여요) */
    public record DisputeView(long id, String reason, String detail, String status, String openedBy,
                              OffsetDateTime createdAt, String openedRole, String resolution) {

        /** 상대에게는 멈췄다는 것과 관리자 안내만 보여요. 왜 도움을 청했는지는 숨겨요 */
        DisputeView seenBy(Role role) {
            return role.name().equals(openedRole) ? this
                    : new DisputeView(id, null, null, status, openedBy, createdAt, openedRole, resolution);
        }
    }

    /**
     * 외주 진행 화면 한 장.
     * 의뢰인(CLIENT)에게는 팀 내부 정보(수수료·받을 돈)를 빼고 보내요.
     *
     * <p>돈: 계약금(depositAmount = 총액 × depositPct%) + 잔금(balanceAmount, 단계 비율대로 나눠요).
     * receivedTotal = 작업자가 받았다고 확인한 금액 합계.
     */
    public record ContractView(
            long id,
            String title,
            String source,
            String status,
            Role role,
            String payMode, // DIRECT | ESCROW
            int totalAmount,
            int revisions,
            int revisionsUsed,
            int feePct,
            int autoApproveDays,
            int depositPct,
            int depositAmount,
            int balanceAmount,
            int receivedTotal,
            String transferGuide,
            Person client,
            Worker worker,
            OffsetDateTime createdAt,
            OffsetDateTime startedAt,
            OffsetDateTime completedAt,
            PaymentView payment,
            List<MilestoneView> milestones,
            ReviewView review,
            List<DisputeView> disputes,
            Long workspaceTeamId, // 이 외주의 팀 공간 (작업자에게만)
            int heldAmount, // 안전결제로 보관 중인 돈 (진행 중일 때만)
            int refundedAmount, // 환불된 돈
            boolean workStarted, // 납품이 한 번이라도 있었는지 (없으면 바로 취소·전액 환불)
            CancelRequestView cancelRequest, // 가장 최근 취소 제안
            boolean awaitingAcceptance, // 서비스 주문: 결제는 됐고 작업자 수락을 기다리는 중 (V62)
            Long threadId) { // 이 외주의 대화방 (결제 전이면 문의하던 방, 없으면 null)
    }

    /**
     * 결제 뒤 취소 제안. refundAmount = 의뢰인에게 돌려줄 돈, payoutAmount = 남아서 작업자에게 갈 돈(수수료 전).
     * requestedBy: 제안한 쪽 (CLIENT | WORKER)
     */
    public record CancelRequestView(long id, Role requestedBy, String reason, int refundAmount, OffsetDateTime expiresAt,
                                    String status, OffsetDateTime createdAt) {
    }

    /** 내 외주 목록 한 줄 */
    /**
     * 외주 목록 한 줄.
     * progressPct = 실제 진행률 (0~100): 승인한 단계 + 납품한 단계(확인 대기) + 외주 팀 공간 할 일 완료를 함께 봐요.
     * 완료된 외주만 100, 그 전에는 99 까지. awaitingAcceptance = 서비스 주문을 작업자가 아직 수락하지 않음
     * undecided = 결제 대기·수락 대기인 서비스 주문. 수락하기 전이라 작업자의 의뢰함에 보이고, 수락하면 판매 관리로 옮겨 가요
     * overdueDays = 차례가 온 단계의 마감이 지나고 납품이 없는 날 수 (안 늦었으면 0), overdueStep = 그 단계 이름 (12/17)
     */
    public record ContractListItem(long id, String title, String status, Role role, String counterpart,
                                   int totalAmount, int approvedCount, int milestoneCount,
                                   boolean waitingForMe, OffsetDateTime createdAt,
                                   int submittedCount, int doneTasks, int totalTasks, int progressPct,
                                   boolean awaitingAcceptance, int overdueDays, String overdueStep,
                                   int unreadLogs, // 의뢰인이 아직 안 읽은 작업일지 수 (작업자는 늘 0)
                                   Long threadId, // 이 외주의 대화방 (결제 전이면 문의하던 방, 없으면 null)
                                   long profileId, // 맡은 작업자 프로필
                                   boolean undecided) {
    }

    /** 계약금 보내기 화면 (amount = 계약금) */
    public record PaymentInfo(String orderId, long contractId, String title, String workerName, int totalAmount,
                              String payMode, int feePct, int depositPct, int amount, String status, String transferGuide,
                              OffsetDateTime sentAt, OffsetDateTime dueAt, int autoApproveDays,
                              List<MilestoneView> milestones) {
    }

}

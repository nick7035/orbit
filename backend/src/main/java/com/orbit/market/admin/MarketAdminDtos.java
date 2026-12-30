package com.orbit.market.admin;

import java.time.OffsetDateTime;
import java.util.List;

/** 마켓 관리자 페이지가 주고받는 모양 */
public final class MarketAdminDtos {

    private MarketAdminDtos() {
    }

    /** canAct 가 false 면 기록할 표가 없는 DB 라 보기만 돼요 */
    public record Me(boolean admin, boolean canAct) {
    }

    public record Paged<T>(List<T> items, long total, int page, int size) {
    }

    /** 처리할 때 적는 이유 */
    public record ReasonForm(String reason) {
    }

    /** 대시보드. 앞의 셋은 관리자가 처리할 일. heldInquiries 는 openInquiries 중 자동 확정을 멈춘 것, 뒤는 마켓 전체 숫자 */
    public record Summary(long openInquiries, long openReports, long heldInquiries,
                          long members, long newMembers7, long services, long openRequests, long activeContracts) {
    }

    /** canAct 와 상관없이 볼 수 있어요. client·worker 는 외주 수 */
    public record MemberRow(long id, String name, String email, OffsetDateTime joinedAt, Long profileId, boolean profilePublic,
                            int teams, int requests, int clientContracts, int workerContracts, long paid) {
    }

    /** reports 신고된 횟수 ('문제 없음'으로 끝난 것은 빼요) · reportReasons 그 사유, 많은 것부터 (의뢰·리뷰도 같아요) */
    public record ServiceRow(long id, String title, String category, String status, boolean stopped, long profileId,
                             String profileName, String ownerType, Integer minPrice, int orders, long views,
                             OffsetDateTime createdAt, int reports, List<String> reportReasons) {
    }

    public record RequestRow(long id, String title, String category, String status, String contractStatus, boolean stopped,
                             String clientName, String scope, String budgetType, Integer budgetMin, Integer budgetMax, int quotes,
                             OffsetDateTime createdAt, int reports, List<String> reportReasons) {
    }

    public record ContractRow(long id, String title, String status, String source, boolean waitingAccept, boolean disputed,
                              String clientName, String workerName, int amount, int approved, int steps, boolean late,
                              OffsetDateTime createdAt) {
    }

    public record ReviewRow(long id, long contractId, String contractTitle, String clientName, String workerName, int rating,
                            String content, String reply, boolean hidden, OffsetDateTime createdAt, int reports,
                            List<String> reportReasons) {
    }

    /** 계좌번호는 뒤 4자리만 */
    public record WithdrawalRow(long id, String name, int amount, String bank, String accountNo, String status,
                                OffsetDateTime requestedAt) {
    }
}

package com.orbit.market.inquiry;

import java.time.OffsetDateTime;
import java.util.List;

/** 마켓 문의 사항이 주고받는 모양 */
public final class MarketInquiryDtos {

    private MarketInquiryDtos() {
    }

    /** 결제·환불 / 외주 진행 / 서비스·의뢰 / 번 돈·출금 / 계정·프로필 / 오류 / 제안 / 기타 */
    public enum Category { PAYMENT, CONTRACT, SERVICE, WITHDRAWAL, ACCOUNT, BUG, SUGGEST, OTHER }

    /** 어느 화면에서 물었는지. 답변 알림을 누르면 그 화면으로 가요 */
    public enum Role { CLIENT, WORKER }

    public record InquiryForm(String role, String category, String title, String body, List<String> images) {
    }

    /** 외주 화면의 "도움이 필요해요" 에서 고르는 이유. label 이 문의 제목이 돼요. 화면의 HELP_REASONS(helpText.js)와 이름이 같아야 해요 */
    public enum HelpReason {
        QUALITY("작업물이 약속과 달라요"),
        NO_RESPONSE("연락이 되지 않아요"),
        NO_APPROVAL("작업물을 보냈는데 확정해 주지 않아요"),
        REVISION_LIMIT("정한 횟수를 넘겨 계속 고쳐 달라고 해요"),
        NO_PAYMENT("결제나 송금을 하지 않아요"),
        QUESTION("궁금한 게 있어요"),
        OTHER("다른 문제가 있어요");

        final String label;

        HelpReason(String label) {
            this.label = label;
        }
    }

    public record HelpForm(String reason, String body, List<String> images) {
    }

    /** held 면 답이 날 때까지 자동 확정을 멈췄어요 */
    public record HelpSent(long id, boolean held) {
    }

    /** 외주 화면에서 보낸 문의에만 있어요. held 는 자동 확정이 멈춰 있는지, solved 는 멈췄다가 풀렸는지 */
    public record FromContract(long contractId, String title, String step, Long disputeId, boolean held, boolean solved) {
    }

    public record AnswerForm(String answer) {
    }

    public record UnreadCount(long count) {
    }

    /** 내 문의. unread 면 아직 안 읽은 답변이 있어요 */
    public record MyInquiry(long id, String category, String title, String body, List<String> images, String answer,
                            OffsetDateTime answeredAt, boolean unread, OffsetDateTime createdAt, FromContract contract) {
    }

    /** 관리자가 보는 문의 */
    public record InquiryRow(long id, String userName, String email, String role, String category, String title, String body,
                             List<String> images, String answer, String answeredBy, OffsetDateTime answeredAt, OffsetDateTime createdAt,
                             FromContract contract) {
    }
}

package com.orbit.market.report;

import java.time.OffsetDateTime;
import java.util.List;

/** 마켓 신고가 주고받는 모양 */
public final class MarketReportDtos {

    private MarketReportDtos() {
    }

    public enum Target { SERVICE, REQUEST, PROFILE, REVIEW, MESSAGE, THREAD }

    public enum Reason { ABUSE, FRAUD, OUTSIDE, SPAM, SEXUAL, COPYRIGHT, PRIVACY, FAKE_ID, ILLEGAL, OTHER }

    /** STOP 서비스·의뢰 멈추기 / HIDE 리뷰 숨기기 / WARN 경고 보내기 / DISMISS 문제 없음 */
    public enum Result { STOP, HIDE, WARN, DISMISS }

    public record ReportForm(String targetType, Long targetId, String reason, String detail) {
    }

    /** 관리자의 처리. note 는 조치하면 신고당한 쪽에, 문제 없음이면 신고한 쪽에 가요 */
    public record HandleForm(String result, String note) {
    }

    /** 신고한 순간의 내용 한 줄 (글이면 제목·본문, 대화면 메시지 하나씩) */
    public record Evidence(String who, String text, OffsetDateTime at, Long messageId, String fileKind, String fileName) {
    }

    /** 관리자에게 보여 주는 증거. fileUrl 은 잠깐(10분)만 열리는 사진·영상 주소 */
    public record EvidenceView(String who, String text, OffsetDateTime at, String fileKind, String fileName, String fileUrl) {
    }

    /** 내가 한 신고 */
    public record MyReport(long id, String targetType, String targetLabel, String reason, String detail, String status,
                           OffsetDateTime createdAt, OffsetDateTime handledAt) {
    }

    /** 신고 하나 (관리자용) */
    public record ReportItem(long id, String reporterName, String reason, String detail, OffsetDateTime createdAt,
                             List<EvidenceView> evidence) {
    }

    /**
     * 같은 것에 대한 신고 묶음 (관리자용). id 는 묶음의 마지막 신고
     *
     * @param count    신고한 사람 수
     * @param strikes  신고당한 쪽이 지금까지 조치받은 횟수
     * @param aboutMe  보는 관리자가 신고당한 쪽인지 (직접 처리할 수 없어요)
     * @param reports  최근 신고 10개까지
     */
    public record ReportGroup(long id, String targetType, long targetId, String targetLabel, String accusedName, Long accusedProfileId,
                              int count, int strikes, String status, String result, OffsetDateTime lastAt, OffsetDateTime handledAt,
                              boolean aboutMe, List<ReportItem> reports) {

        /** 보는 관리자가 신고당한 쪽이면 누가 신고했는지 가려요. 대화방 내용에는 신고한 사람의 이름과 말이 있어서 같이 빼요 */
        ReportGroup hideReporters() {
            return new ReportGroup(id, targetType, targetId, targetLabel, accusedName, accusedProfileId, count, strikes, status, result,
                    lastAt, handledAt, true, reports.stream().map(r -> new ReportItem(r.id(), "비공개", r.reason(), null, r.createdAt(),
                            "THREAD".equals(targetType) ? List.of() : r.evidence())).toList());
        }
    }
}

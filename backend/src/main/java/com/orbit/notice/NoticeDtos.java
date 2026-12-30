package com.orbit.notice;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.orbit.common.TeamLookup.UserBrief;

/** 팀 공지 API 의 요청·응답 */
public final class NoticeDtos {

    private NoticeDtos() {
    }

    @Schema(description = "공지 하나. readCount/memberCount 는 팀원 중 확인한 사람 수/전체 팀원 수")
    public record NoticeItem(long id, String title, String body, boolean mustRead, boolean pinned, UserBrief author,
                             OffsetDateTime createdAt, OffsetDateTime updatedAt, boolean readByMe,
                             int readCount, int memberCount, Long sourceMessageId) {
    }

    @Schema(description = "공지 목록 (고정된 것 먼저, 최근 것 먼저). available: 서버 DB 에 공지 표가 있는지, canWrite: 내가 팀장·관리자인지")
    public record NoticeList(boolean available, boolean canWrite, List<NoticeItem> notices) {
    }

    public record NoticeRequest(
            @NotBlank(message = "공지 제목을 적어 주세요")
            @Size(max = 100, message = "공지 제목은 100자까지 쓸 수 있어요")
            String title,
            @Size(max = 5000, message = "공지 내용은 5000자까지 쓸 수 있어요")
            String body,
            @Schema(description = "필독: 팀원이 확인했어요를 누르고, 누가 확인했는지 볼 수 있어요") boolean mustRead,
            @Schema(description = "고정: 팀 대화·할 일 보드 위 띠에 보여요. 비우면 쓸 때는 true, 고칠 때는 그대로") Boolean pinned,
            @Schema(description = "채팅 메시지를 공지로 올렸으면 그 메시지 id") Long sourceMessageId,
            @Schema(description = "고칠 때: 고치기 시작한 공지의 updatedAt. 그사이 다른 사람이 고쳤으면 409") OffsetDateTime baseUpdatedAt) {
    }

    public record PinRequest(boolean pinned) {
    }

    public record Reader(UserBrief user, OffsetDateTime readAt) {
    }

    @Schema(description = "확인 현황 (팀장·관리자만): 확인한 팀원과 아직 안 한 팀원")
    public record NoticeReads(List<Reader> read, List<UserBrief> unread) {
    }

    @Schema(description = "웹소켓 /topic/teams/{teamId}/notices 로 오는 알림. NOTICE_CHANGED 를 받으면 목록을 다시 불러요")
    public record NoticeEvent(String event, long teamId, Long noticeId) {
    }
}

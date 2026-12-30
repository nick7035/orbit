package com.orbit.meeting.minutes;

import java.time.OffsetDateTime;
import java.util.List;

/** AI 회의록 API 및 AI 서버 통신 모양 */
public final class MinutesDtos {

    private MinutesDtos() {
    }

    public record Agenda(String title, List<String> points) {
    }

    public record ActionItem(String title, String assignee, String dueDate, String reason) {
    }

    /** DB meeting_minutes.summary(jsonb) 및 화면에 내려주는 회의록 본문 */
    public record MinutesContent(String overview, List<Agenda> agendas, List<String> decided, List<String> discussing,
                                 List<ActionItem> actionItems) {
    }

    /**
     * 화면에 내려주는 회의록 상태.
     * status: NONE(아직 안 만듦), PENDING(대기), RUNNING(작성 중), DONE(완료), FAILED(실패)
     * planLimitMinutes: 현재 팀 플랜 기준 정리 최대 시간(분). 0 이하면 제한 없음
     * waitingParts: 아직 글로 바뀌지 않은 녹음 조각 수. 0 이 아닌데 canGenerate 면, 지금 만들면 그 말은 빠져요
     */
    public record MinutesView(boolean available, String status, MinutesContent content, boolean truncated,
                              Integer limitMinutes, int planLimitMinutes, String model, String error,
                              OffsetDateTime updatedAt, boolean canGenerate, String blockReason, int waitingParts) {
    }

    // ── AI 서버(POST /meetings/minutes) 요청·응답 ──

    public record TranscriptEntry(String speaker, String at, String text) {
    }

    public record ChatEntry(String sender, String at, String content) {
    }

    public record AiMinutesRequest(String title, String date, List<String> attendees,
                                   List<TranscriptEntry> transcript, List<ChatEntry> chats,
                                   boolean truncatedByTime, Integer limitMinutes) {
    }

    public record AiMinutesResponse(String overview, List<Agenda> agendas, List<String> decided,
                                    List<String> discussing, List<ActionItem> actionItems,
                                    boolean truncated, int chunks, String model) {
    }
}

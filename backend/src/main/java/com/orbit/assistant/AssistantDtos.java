package com.orbit.assistant;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** AI 비서 대화 요청·응답과 AI 서버(POST /assistant)와 주고받는 모양 */
public final class AssistantDtos {

    private AssistantDtos() {
    }

    @Schema(description = "대화 한 줄. role 은 user 또는 assistant")
    public record Message(String role, String text) {
    }

    @Schema(description = "화면이 들고 있는 최근 대화. 마지막은 user. 서버는 아무것도 저장하지 않아요")
    public record ChatRequest(List<Message> messages) {
    }

    @Schema(description = "AI 가 제안한 일. 화면이 확인 카드로 보여 주고, [만들기] 를 누르면 기존 API 로 만들어요")
    public record Action(
            @Schema(description = "카드를 구분하는 임시 번호 (저장되지 않아요)") String id,
            @Schema(description = "CREATE_EVENT(캘린더 일정 만들기) · CREATE_MEETING(회의 예약) · DELETE_EVENT(일정 지우기) · CANCEL_MEETING(예약 회의 취소)") String kind,
            String title,
            @Schema(description = "종일 일정은 시작일 00:00+09:00") OffsetDateTime startsAt,
            @Schema(description = "종일 일정은 끝날 23:59+09:00 (끝날 포함). 회의는 null") OffsetDateTime endsAt,
            boolean allDay,
            String location,
            String description,
            @Schema(description = "지난 시각이면 \"지난 시각이에요\". 막지는 않아요") String warning,
            @Schema(description = "DELETE_EVENT 는 일정 id, CANCEL_MEETING 은 회의 id. 만들기 제안은 null") Long targetId,
            @Schema(description = "DELETE_EVENT 만: 이 카드를 만들 때의 일정 지문. 지울 때 같이 보내면 그 사이 바뀐 일정은 지우지 않아요") String version) {
    }

    @Schema(description = "AI 비서 답")
    public record ChatResponse(String reply, List<Action> actions, @Schema(description = "정보가 모자라 되물었는지") boolean needInfo) {
    }

    // ── AI 서버 (ai-server/app/assistant_schemas.py 와 맞춰요) ─────────────────

    public record AiMessage(String role, String text) {
    }

    /** 일정 묶음 (오늘 · 이번 주 남은 날 · 이번 주 지난 날 · 다음 주 · 그 뒤 · 지난주 이전). 여러 날 일정은 걸치는 묶음마다 들어가요 */
    public record EventGroup(String label, List<String> lines) {
    }

    public record AiRequest(
            String now,
            String teamName,
            String asker,
            List<String> members,
            List<EventGroup> groups,
            String eventsNote,
            List<String> tasks,
            String tasksNote,
            String teamInfo,
            boolean canEvent,
            boolean canMeeting,
            boolean hasTasks,
            List<AiMessage> conversation) {
    }

    public record AiAction(String kind, String title, String start, String end, Boolean allDay, String location, String description,
                           Long targetId) {

        public AiAction(String kind, String title, String start, String end, Boolean allDay, String location, String description) {
            this(kind, title, start, end, allDay, location, description, null);
        }
    }

    public record AiResult(String reply, List<AiAction> actions, Boolean needInfo) {
    }
}

package com.orbit.ai;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** AI 요약·할 일 제안에서 쓰는 모양들 */
public final class AiDtos {

    private AiDtos() {
    }

    // ── AI 서버(FastAPI)와 주고받는 모양. 이름을 ai-server/app/schemas.py 와 맞춰야 해요 ──

    /** AI 서버로 보내는 요청 */
    public record AiRequest(String roomName, List<AiMessage> messages, List<AiMember> members,
                            List<String> existingTasks, String today) {
    }

    public record AiMessage(long id, String sender, String content, String sentAt) {
    }

    public record AiMember(long userId, String name) {
    }

    /** AI 서버가 돌려주는 결과 */
    public record AiResult(List<String> decided, List<String> discussing, List<RequestItem> requests,
                           List<AiTask> tasks, String model) {
    }

    public record AiTask(String title, Long assigneeUserId, String assigneeName, String dueDate,
                         Long sourceMessageId, String reason) {
    }

    /** 자료 요약 결과 (POST /files/summarize). status 는 DONE 또는 SKIPPED */
    public record AiFileResult(String status, List<String> lines, List<String> tags, String reason,
                               boolean truncated, String model) {
    }

    // ── DB 의 jsonb 칸에 넣는 모양 ──

    /** ai_summaries.content */
    public record SummaryContent(List<String> decided, List<String> discussing, List<RequestItem> requests,
                                 int messageCount) {
    }

    /** ai_task_suggestions.payload. roomId 는 제안이 나온 방 (예전 행에는 없어서 null) */
    public record SuggestionPayload(String title, Long assigneeId, String assigneeName, LocalDate dueDate,
                                    String reason, Long roomId) {
    }

    // ── 화면과 주고받는 모양 ──

    @Schema(description = "누가 누구에게 무엇을 부탁했는지")
    public record RequestItem(
            @Schema(description = "부탁받은 사람 이름. 특정한 사람이 없으면 '팀 전체'", example = "지은") String to,
            @Schema(description = "부탁한 사람 이름", example = "민수") String by,
            @Schema(example = "PPT 초안을 목요일까지 만들어 달라") String content) {
    }

    @Schema(description = "채팅 요약 한 번의 결과")
    public record SummaryView(
            Long id,
            Long roomId,
            @Schema(description = "요약한 첫 메시지 id") Long fromMessageId,
            @Schema(description = "요약한 마지막 메시지 id. 다음 요약은 이 다음부터예요") Long toMessageId,
            int messageCount,
            @Schema(description = "결정된 것") List<String> decided,
            @Schema(description = "아직 논의 중인 것") List<String> discussing,
            @Schema(description = "요청된 것") List<RequestItem> requests,
            @Schema(description = "이번 요약에서 나온 할 일 제안") List<SuggestionView> suggestions,
            String model,
            OffsetDateTime createdAt) {
    }

    @Schema(description = "AI 가 채팅에서 찾은 할 일 제안. 수락하면 보드에 카드가 생겨요")
    public record SuggestionView(
            Long id,
            @Schema(example = "PPT 초안 만들기") String title,
            Long assigneeId,
            String assigneeName,
            LocalDate dueDate,
            @Schema(description = "제안이 나온 채팅 메시지 id") Long sourceMessageId,
            @Schema(description = "왜 할 일로 봤는지") String reason,
            @Schema(description = "PENDING(대기) / ACCEPTED(수락) / REJECTED(거절)") String status,
            @Schema(description = "수락해서 만든 카드 id") Long taskId) {
    }

    @Schema(description = "팀의 AI 설정")
    public record AiSettings(
            @Schema(description = "자료 자동 요약: 파일을 올리면 AI 가 세 줄 요약과 태그를 만들어요") boolean fileSummary,
            @Schema(description = "내가 바꿀 수 있는지 (팀장만)") boolean canEdit) {
    }

    @Schema(description = "팀의 AI 설정 바꾸기 (팀장만)")
    public record AiSettingsRequest(boolean fileSummary) {
    }

    @Schema(description = "웹소켓 /topic/teams/{teamId}/cloud 로 오는 알림. 파일의 AI 요약 상태가 바뀌었어요")
    public record FileAiEvent(String type, long fileId, com.orbit.cloud.dto.CloudDtos.FileAi ai) {
    }

    @Schema(description = "제안 수락. 보내지 않으면 AI 가 제안한 그대로 카드를 만들어요. 보내면 이 값으로 만들어요")
    public record AcceptRequest(
            @NotBlank(message = "카드 제목을 입력해 주세요")
            @Size(max = 200, message = "카드 제목은 200자까지 쓸 수 있어요")
            String title,
            @Schema(description = "담당자 회원 id (비우면 담당자 없음)") Long assigneeId,
            @Schema(description = "마감일 (비우면 마감 없음)") LocalDate dueDate) {
    }
}

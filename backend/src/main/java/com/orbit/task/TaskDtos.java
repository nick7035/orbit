package com.orbit.task;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 할 일 보드 요청·응답 */
public final class TaskDtos {

    private TaskDtos() {
    }

    /**
     * 카드 만들기 (할 일 칸에 들어가요).
     * 담당자는 팀장·관리자만 정할 수 있어요. 팀원은 담당자 없이 "제안"으로 올려요
     */
    public record CreateRequest(
            @Schema(example = "로그인 화면 만들기")
            @NotBlank(message = "카드 제목을 입력해 주세요")
            @Size(max = 200, message = "카드 제목은 200자까지 쓸 수 있어요")
            String title,

            @Schema(example = "이메일·비밀번호 입력, 오류 문구 표시")
            @Size(max = 5000, message = "설명은 5000자까지 쓸 수 있어요")
            String description,

            @Schema(description = "담당자 회원 id (선택). 이 팀의 팀원만 고를 수 있어요", example = "3")
            Long assigneeId,

            @Schema(description = "마감일 (선택). 그날 밤 23:59 (한국 시간)까지", example = "2026-12-05")
            LocalDate dueDate,

            @Schema(description = "시작일 (선택). 타임라인 막대가 여기서 시작해요. 마감일보다 늦을 수 없어요", example = "2026-12-01")
            LocalDate startDate) {

        /** 시작일 없이 만들 때 (AI 제안 수락 등) */
        public CreateRequest(String title, String description, Long assigneeId, LocalDate dueDate) {
            this(title, description, assigneeId, dueDate, null);
        }
    }

    /**
     * 카드 수정: 제목·설명·담당자·마감일. 네 값을 모두 보내요 (비우거나 null 이면 지워져요).
     * base 를 같이 보내면 고친 칸만 바꿔요. 담당자는 그대로 두고 (담당자는 /assignee 로), 그 사이 다른 사람이 같은 칸을 고쳤으면 409 예요.
     * 팀장·관리자만. 팀원은 내가 제안한 카드(아직 담당자 없음, 할 일 칸)만 고칠 수 있어요
     */
    public record UpdateRequest(
            @Schema(example = "로그인 화면 만들기 (디자인 반영)")
            @NotBlank(message = "카드 제목을 입력해 주세요")
            @Size(max = 200, message = "카드 제목은 200자까지 쓸 수 있어요")
            String title,

            @Schema(example = "이메일·비밀번호 입력, 오류 문구 표시, 로딩 표시")
            @Size(max = 5000, message = "설명은 5000자까지 쓸 수 있어요")
            String description,

            @Schema(description = "담당자 회원 id (선택). 이 팀의 팀원만 고를 수 있어요", example = "3")
            Long assigneeId,

            @Schema(description = "마감일 (선택). 그날 밤 23:59 (한국 시간)까지", example = "2026-12-05")
            LocalDate dueDate,

            @Schema(description = "고치기 창을 열었을 때의 값 (선택)")
            UpdateBase base) {

        public UpdateRequest(String title, String description, Long assigneeId, LocalDate dueDate) {
            this(title, description, assigneeId, dueDate, null);
        }
    }

    /** 고치기 창을 열었을 때의 값. 이 값과 다른 칸만 고친 것으로 봐요 */
    public record UpdateBase(String title, String description, LocalDate dueDate) {
    }

    /**
     * 카드 속성: 우선순위·라벨·시작일·마감일. 네 값을 모두 보내요 (null 이면 지워져요, 우선순위 null 은 없음).
     * 팀장·관리자만 (내가 제안한 카드는 배정 전까지 나도)
     */
    public record PropertiesRequest(
            @Schema(description = "URGENT·HIGH·MEDIUM·LOW·NONE", example = "HIGH")
            TaskPriority priority,

            @Schema(description = "라벨 5개까지, 하나에 30자까지", example = "[\"자료조사\", \"발표\"]")
            @Size(max = 5, message = "라벨은 5개까지 붙일 수 있어요")
            List<@Size(max = 30, message = "라벨은 30자까지 쓸 수 있어요") String> labels,

            @Schema(description = "시작일 (선택)", example = "2026-12-01")
            LocalDate startDate,

            @Schema(description = "마감일 (선택). 그날 밤 23:59 (한국 시간)까지", example = "2026-12-05")
            LocalDate dueDate) {
    }

    /** 체크리스트 항목 만들기 */
    public record ChecklistCreateRequest(
            @Schema(example = "가격대 정리")
            @NotBlank(message = "항목 내용을 입력해 주세요")
            @Size(max = 200, message = "항목은 200자까지 쓸 수 있어요")
            String title) {
    }

    /** 체크리스트 항목 고치기: 바꿀 값만 보내요 */
    public record ChecklistUpdateRequest(
            @Size(max = 200, message = "항목은 200자까지 쓸 수 있어요")
            String title,
            Boolean done) {
    }

    public record ChecklistItem(Long id, String title, boolean done, int position, String doneByName,
                                OffsetDateTime doneAt) {
    }

    /** 댓글 쓰기·고치기. mentionUserIds: @로 부른 팀원 (알림이 가요) */
    public record CommentRequest(
            @Schema(example = "@김서연 3쪽 그래프 출처 확인 부탁해요")
            @NotBlank(message = "댓글 내용을 입력해 주세요")
            @Size(max = 5000, message = "댓글은 5000자까지 쓸 수 있어요")
            String body,
            @Size(max = 20, message = "한 번에 20명까지 부를 수 있어요")
            List<Long> mentionUserIds) {
    }

    /** 이모지 반응 누르기 (한 번 더 누르면 취소) */
    public record ReactionRequest(
            @Schema(example = "👍")
            @NotBlank(message = "이모지를 골라 주세요")
            @Size(max = 16, message = "이모지가 너무 길어요")
            String emoji) {
    }

    public record Reaction(String emoji, int count, boolean mine, List<String> names) {
    }

    public record Comment(Long id, Long authorId, String authorName, String body, OffsetDateTime createdAt,
                          OffsetDateTime updatedAt, boolean deleted, List<Member> mentions, List<Reaction> reactions) {
    }

    /** 담당자 정하기·바꾸기·빼기 (팀장·관리자). null 이면 담당자를 빼요 */
    public record AssignRequest(
            @Schema(description = "담당자 회원 id. null 이면 담당자 없음", example = "3")
            Long assigneeId) {
    }

    /** 제출: 검토할 사람이 볼 메모와 링크 (팀 클라우드 파일, GitHub PR 등) */
    public record SubmitRequest(
            @Schema(description = "한 일 설명 (필수)", example = "경쟁 서비스 5곳을 조사해서 엑셀로 정리했어요")
            @NotBlank(message = "무엇을 했는지 적어 주세요")
            @Size(max = 2000, message = "한 일 설명은 2000자까지 쓸 수 있어요")
            String note,

            @Schema(description = "첨부 파일 (팀 클라우드 파일 id, 10개까지). 화면이 먼저 클라우드에 올리고 id 를 보내요",
                    example = "[12, 13]")
            @Size(max = 10, message = "파일은 10개까지 붙일 수 있어요")
            List<Long> fileIds,

            @Schema(description = "GitHub 에 올렸다면 브랜치 (선택)", example = "feature/login")
            @Size(max = 200, message = "브랜치 이름은 200자까지 쓸 수 있어요")
            String branch,

            @Schema(description = "링크 5개까지. http(s):// 주소나 / 로 시작하는 Orbit 주소",
                    example = "[\"https://github.com/team/repo/pull/12\"]")
            @Size(max = 5, message = "링크는 5개까지 붙일 수 있어요")
            List<@Size(max = 500, message = "링크는 500자까지 쓸 수 있어요") String> links) {
    }

    /** 승인·다시 열기 한마디 (선택) */
    public record ReviewRequest(
            @Schema(example = "깔끔해요!")
            @Size(max = 2000, message = "2000자까지 쓸 수 있어요")
            String message,

            @Schema(description = "보고 있던 제출 (Task.submissionId). 그 사이 다시 제출했으면 409 예요 (다시 열기에서는 안 써요)")
            Long submissionId) {

        public ReviewRequest(String message) {
            this(message, null);
        }
    }

    /** 반려: 무엇을 고쳐야 하는지 (꼭 써야 해요) */
    public record RejectRequest(
            @Schema(example = "비밀번호 오류 문구가 시안과 달라요. 한 번 더 확인해 주세요")
            @NotBlank(message = "무엇을 고쳐야 하는지 피드백을 써 주세요")
            @Size(max = 2000, message = "피드백은 2000자까지 쓸 수 있어요")
            String message,

            @Schema(description = "보고 있던 제출 (Task.submissionId). 그 사이 다시 제출했으면 409 예요")
            Long submissionId) {

        public RejectRequest(String message) {
            this(message, null);
        }
    }

    /** 보드 칸. 단계마다 하나씩, 이름은 템플릿마다 달라요 */
    public record Column(Long id, String name, int position, boolean done, TaskStage stage) {
    }

    /** 보드 칸 이름 바꾸기 (팀장·관리자). 칸의 단계(할 일·진행 중·검토 중·완료)는 그대로예요 */
    public record RenameColumnRequest(
            @NotBlank(message = "칸 이름을 적어 주세요")
            @Size(max = 50, message = "칸 이름은 50자까지 쓸 수 있어요")
            String name) {
    }

    public record Task(
            Long id,
            @Schema(description = "팀 안 카드 번호 (#1, #2 ...)") int number,
            String title,
            String description,
            Long columnId,
            int position,
            @Schema(description = "담당자 회원 id (없으면 null)") Long assigneeId,
            @Schema(description = "담당자 이름 (별명이 있으면 별명)") String assigneeName,
            @Schema(description = "마감일 (없으면 null)") LocalDate dueDate,
            @Schema(description = "마감일이 지났는데 아직 완료 안 됐으면 true (검토 중이면 제출 시각으로 따져요)") boolean overdue,
            Long createdBy,
            OffsetDateTime createdAt,
            @Schema(description = "완료로 인정된 시각 = 승인된 제출의 제출 시각 (null 이면 미완료)") OffsetDateTime completedAt,
            @Schema(description = "단계") TaskStage stage,
            @Schema(description = "마지막으로 제출한 시각 (검토 중·완료일 때)") OffsetDateTime submittedAt,
            @Schema(description = "승인한 시각") OffsetDateTime approvedAt,
            @Schema(description = "반려된 횟수") int rejectCount,
            TaskPriority priority,
            @Schema(description = "시작일 (없으면 null)") LocalDate startDate,
            List<String> labels,
            @Schema(description = "체크리스트 끝낸 수") int checklistDone,
            @Schema(description = "체크리스트 전체 수") int checklistTotal,
            @Schema(description = "댓글 수") int commentCount,
            @Schema(description = "제출에 붙은 파일 수") int fileCount,
            @Schema(description = "지금 단계(칸)에 들어온 시각") OffsetDateTime stageChangedAt,
            @Schema(description = "팀원이 제안했고 한 번도 배정·시작하지 않은 카드면 true (제안한 사람이 고치고 지울 수 있어요)") boolean proposal,
            @Schema(description = "검토 중이면 지금 검토할 제출 기록의 id. 승인·반려할 때 같이 보내요") Long submissionId) {
    }

    /** 제출에 붙은 파일 (팀 클라우드). deleted: 휴지통에 있으면 true. versionId: 제출한 때의 버전 (모르면 null) */
    public record EventFile(Long id, String name, boolean deleted, Long versionId) {
    }

    /** 카드 기록 한 줄 (오래된 것부터) */
    public record Event(
            Long id,
            @Schema(description = "CREATED·ASSIGNED·UNASSIGNED·STARTED·SUBMITTED·CANCELED·APPROVED·REJECTED·REOPENED·RELEASED")
            String kind,
            Long actorId,
            @Schema(description = "한 사람 이름 (자동 기록이면 null)") String actorName,
            @Schema(description = "배정받은 사람·팀을 나간 사람 이름") String targetName,
            @Schema(description = "한 일 설명·반려 피드백 등") String message,
            List<String> links,
            @Schema(description = "제출할 때 적은 GitHub 브랜치") String branch,
            @Schema(description = "제출에 붙은 파일") List<EventFile> files,
            OffsetDateTime createdAt) {
    }

    /**
     * 보드 한 번에 그리기: 팀 이름 + 칸 목록(칸 순서대로), 칸마다 그 칸의 카드(위에서 아래 순서대로).
     * 화면은 columns 를 그대로 돌면서 그리면 돼요.
     */
    public record Board(
            TeamInfo team,
            List<BoardColumn> columns,
            @Schema(description = "팀원 목록 (담당자 고를 때 써요)") List<Member> members,
            @Schema(description = "나는 무엇을 할 수 있나요") Me me,
            @Schema(description = "팀에서 쓰고 있는 라벨 (고르기·필터용)") List<String> labels) {
    }

    /**
     * canManage: 할 일 만들고 배정하기·검토하기 (팀장·관리자).
     * canSelfReview: 내가 맡은 일도 스스로 승인할 수 있는지 (팀장·관리자가 나 혼자일 때만)
     */
    public record Me(Long userId, boolean canManage, boolean canSelfReview, boolean personal) {
    }

    /** 담당자로 고를 수 있는 팀원 */
    public record Member(Long userId, String name) {
    }

    public record TeamInfo(Long id, String name) {
    }

    /** 보드의 칸 하나와 그 칸의 카드들 */
    public record BoardColumn(
            Long id,
            String name,
            int position,
            @Schema(description = "완료 칸이면 true") boolean done,
            TaskStage stage,
            List<Task> tasks) {
    }
}

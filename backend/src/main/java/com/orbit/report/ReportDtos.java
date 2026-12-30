package com.orbit.report;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 주간 리포트 응답. 설계: docs/주간리포트.md
 * {@link Content} 는 나중에 weekly_reports.content(jsonb)에 그대로 저장할 모양이에요.
 * 화면의 가짜 데이터(frontend/src/pages/report/mockReports.js)와 같은 모양이에요.
 */
public final class ReportDtos {

    private ReportDtos() {
    }

    /** content 모양이 바뀌면 올려요. 화면이 예전 리포트를 구분할 수 있게 */
    public static final int CONTENT_VERSION = 1;

    public record Report(
            @Schema(description = "리포트 id. 미리 보기면 null") Long id,
            @Schema(description = "그 주 월요일") LocalDate weekStart,
            @Schema(description = "만든 시각. 미리 보기면 null") OffsetDateTime createdAt,
            @Schema(description = "이번 주 지금까지 (저장 안 됨)이면 true") boolean preview,
            Content content) {
    }

    public record Content(
            int version,
            Period period,
            Summary summary,
            @Schema(description = "목표: 그 주에 마감인 카드") Goal goal,
            @Schema(description = "그 주에 완료한 카드 (목표가 아니었던 카드도). 완료한 순") List<CompletedTask> completed,
            @Schema(description = "다음 주에 할 일: 넘어온 일 + 다음 주에 마감인 카드") NextWeek nextWeek,
            @Schema(description = "팀원별. 이름 순") List<MemberStat> members,
            @Schema(description = "AI 한마디. 저장된 리포트에만 있어요 (AI 서버가 꺼져 있으면 null)") String aiComment,
            @Schema(description = "AI 가 짚은 위험·제안·회의 안건. 예전 리포트나 짚을 것이 없으면 빈 목록") List<Insight> insights) {

        /** 예전에 저장한 리포트에는 insights 가 없어요 */
        public Content {
            insights = insights == null ? List.of() : insights;
        }

        Content with(Summary newSummary, String newAiComment) {
            return new Content(version, period, newSummary, goal, completed, nextWeek, members, newAiComment, insights);
        }

        Content withAi(AiNote note) {
            return new Content(version, period, summary, goal, completed, nextWeek, members, note.comment(), note.insights());
        }
    }

    public enum InsightKind {
        /** 위험: 그대로 두면 생길 문제 */
        RISK,
        /** 제안: 이렇게 하면 좋아요 */
        SUGGEST,
        /** 회의 안건: 함께 정해야 할 것 */
        AGENDA
    }

    /** AI 가 짚은 것 하나. 근거(카드나 회의)는 서버가 찾은 신호에서 와요 */
    public record Insight(InsightKind kind, String text,
                          @Schema(description = "근거 카드") List<CardRef> cards,
                          @Schema(description = "근거 회의. 없으면 null") Long meetingId, String meetingTitle,
                          @Schema(description = "바로 할 수 있는 일. ASSIGN = 근거 카드의 담당자 정하기·바꾸기. 없으면 null") String action) {
    }

    public record CardRef(Long taskId, int number, String title) {
    }

    /** 리포트에 붙일 AI 글 (한마디 + 짚은 것) */
    public record AiNote(String comment, List<Insight> insights) {
    }

    /** 월요일 ~ 일요일 (end 는 일요일, 그날 포함) */
    public record Period(LocalDate start, LocalDate end) {
    }

    public record Summary(
            @Schema(description = "그 주에 완료한 카드 수") int done,
            @Schema(description = "그 주에 새로 생긴 카드 수") int created,
            @Schema(description = "밀린 카드 수 (다음 주로 넘어가는 카드)") int overdue,
            @Schema(description = "팀 전체 진행률 (지금 기준)") Progress progress,
            @Schema(description = "지난 리포트 대비 진행률 변화 (%p). 지난 리포트가 없으면 null") Integer progressDelta) {

        Summary withProgressDelta(Integer delta) {
            return new Summary(done, created, overdue, progress, delta);
        }
    }

    public record Progress(int total, int done, int percent) {

        public static Progress of(int total, int done) {
            return new Progress(total, done, total == 0 ? 0 : (int) Math.round(done * 100.0 / total));
        }
    }

    public record Goal(
            int total,
            @Schema(description = "달성한 수") int done,
            @Schema(description = "아직 마감 전인 수 (미리 보기에서만 0보다 커요)") int pending,
            @Schema(description = "달성 비율 0~100. 목표가 없으면 null") Integer percent,
            @Schema(description = "마감 빠른 순") List<GoalItem> items) {
    }

    /** 목표 카드 상태 */
    public enum GoalStatus {
        /** 그 주가 끝나기 전에 완료 */
        DONE,
        /** 마감이 지났는데 그 주 안에 완료 못 함 */
        MISSED,
        /** 아직 마감 전 */
        PENDING
    }

    public record GoalItem(Long taskId, int number, String title, Long assigneeId, String assigneeName,
                           LocalDate dueDate, GoalStatus status,
                           @Schema(description = "완료한 시각 (DONE 일 때만)") OffsetDateTime completedAt) {
    }

    public record CompletedTask(Long taskId, int number, String title, Long assigneeId, String assigneeName,
                                OffsetDateTime completedAt) {
    }

    public record NextWeek(Period period, @Schema(description = "넘어온 일 먼저, 그다음 마감 빠른 순") List<NextTask> items) {
    }

    public record NextTask(Long taskId, int number, String title, Long assigneeId, String assigneeName,
                           LocalDate dueDate,
                           @Schema(description = "마감이 지나서 넘어온 카드면 true") boolean carriedOver,
                           @Schema(description = "며칠 지났는지 (넘어온 카드만)") Integer daysOverdue) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MemberStat(Long userId, String name,
                             @Schema(description = "그 주에 완료한 카드 수 (담당자 기준)") int done,
                             @Schema(description = "그 주에 올린 파일 수") int uploads) {
    }

    /** 리포트 목록 한 줄: 요약 숫자만 */
    public record ReportListItem(Long id, LocalDate weekStart, OffsetDateTime createdAt, Period period,
                                 Summary summary, GoalBrief goal) {
    }

    public record GoalBrief(int total, int done, int pending, Integer percent) {

        static GoalBrief of(Goal g) {
            return new GoalBrief(g.total(), g.done(), g.pending(), g.percent());
        }
    }

    /** weekly_reports 한 줄 (content 는 JSON 문자열 그대로) */
    public record StoredReport(Long id, LocalDate weekStart, OffsetDateTime createdAt, String contentJson) {
    }

    /** AI 서버(POST /report-comment)에 보내는 모양. ai-server/app/schemas.py 의 ReportCommentRequest 와 같아요 */
    public record AiCommentRequest(String teamName, LocalDate weekStart, LocalDate weekEnd,
                                   int goalTotal, int goalDone, Integer goalPercent,
                                   int progressPercent, Integer progressDelta,
                                   List<AiTask> goals, List<AiTask> completed, List<AiTask> carriedOver,
                                   List<AiTask> nextWeek, List<AiMember> members, List<AiSignal> signals) {
    }

    /** 서버가 찾은 신호. AI 는 이 번호(id)를 대며 설명해요 */
    public record AiSignal(String id, String text) {
    }

    /** AI 서버 응답. kind 는 RISK·SUGGEST·AGENDA, signals 는 근거로 댄 신호 번호 */
    public record AiCommentResult(String comment, List<AiInsight> insights) {
    }

    public record AiInsight(String kind, String text, List<String> signals) {
    }

    public record AiTask(String title, String assignee, String status, LocalDate dueDate, Integer daysOverdue) {
    }

    public record AiMember(String name, int done, int uploads) {
    }

    /** 저장소가 주는 카드 한 장 (계산 전) */
    public record TaskRow(Long id, int number, String title, Long assigneeId, String assigneeName,
                          LocalDate dueDate, boolean done, OffsetDateTime completedAt) {
    }
}

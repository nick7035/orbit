package com.orbit.contribution;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** 기여도 응답. 팀원마다 실제로 무엇을 해냈는지 + 주별 흐름 */
public final class ContributionDtos {

    private ContributionDtos() {
    }

    public record Contribution(
            TeamInfo team,
            @Schema(description = "집계 기간 (days 가 0 이면 전체 기간)") Period period,
            @Schema(description = "점수 계산 방법: 항목마다 1건당 점수") Weights weights,
            @Schema(description = "파일 검토 표가 DB 에 있는지. 없으면 파일 기여는 0 이에요 (마이그레이션 전)") boolean fileReviewReady,
            @Schema(description = "바로 앞 같은 길이 기간의 팀 점수 (비교용). 전체 기간이면 null") PreviousPeriod previous,
            @Schema(description = "팀원별 기여도. 점수 높은 순") List<MemberContribution> members,
            @Schema(description = "최근 주별 점수 (오래된 주부터). 기간과 상관없이 늘 최근 8주") List<WeekPoint> weeks) {
    }

    public record TeamInfo(Long id, String name) {
    }

    public record Period(@Schema(description = "최근 며칠 (0 = 전체)") int days,
                         @Schema(description = "시작 날짜 (전체면 null)") LocalDate from) {
    }

    /** 바로 앞 기간 (예: 최근 7일이면 그 전 7일). 증감 표시에 써요 */
    public record PreviousPeriod(
            @Schema(description = "시작 날짜") LocalDate from,
            @Schema(description = "끝 날짜 (이번 기간 시작 전날)") LocalDate to,
            @Schema(description = "항목별 팀 점수") Parts points,
            @Schema(description = "팀 점수") int total) {
    }

    /**
     * 1건당 점수. 업무 생성은 한 사람이 하루(한국 날짜)에 taskCreatedDailyCap 점까지만,
     * 코드 커밋은 하루에 codeDailyCap 점까지만
     */
    public record Weights(int taskDone, int taskCreated, int file, int review, int meeting, int code,
                          int taskCreatedDailyCap, int codeDailyCap) {
    }

    /** 항목별 숫자 (건수나 점수) */
    public record Parts(
            @Schema(description = "업무 완료") int taskDone,
            @Schema(description = "업무 생성") int taskCreated,
            @Schema(description = "파일 기여") int file,
            @Schema(description = "업무 검증") int review,
            @Schema(description = "회의 참석") int meeting,
            @Schema(description = "코드 커밋") int code) {

        public int sum() {
            return taskDone + taskCreated + file + review + meeting + code;
        }
    }

    public record MemberContribution(
            Long userId,
            String name,
            @Schema(description = "나면 true") boolean me,
            @Schema(description = "승인되어 완료한 카드 (담당자 기준)") int tasksDone,
            @Schema(description = "만든 카드 (하루 제한을 넘은 것도 건수에는 들어가요)") int tasksCreated,
            @Schema(description = "업무와 함께 승인된 첨부 파일 (파일 하나에 1건)") int files,
            @Schema(description = "승인한 다른 사람 카드 (본인 카드 승인은 0점이지만 건수에는 들어가요)") int reviews,
            @Schema(description = "10분 넘게 참석한 끝난 회의") int meetings,
            @Schema(description = "직접 했거나 함께 고친 커밋 (하루 제한을 넘은 것도 건수에는 들어가요)") int commits,
            @Schema(description = "항목별 점수") Parts points,
            @Schema(description = "점수 = 항목별 점수의 합") int score,
            @Schema(description = "팀 전체 점수 중 내 몫 (0~100)") int share,
            @Schema(description = "바로 앞 같은 길이 기간의 내 점수. 전체 기간이면 null") Integer prevScore,
            @Schema(description = "완료한 카드 중 기한이 있던 카드") int dueDone,
            @Schema(description = "그중 기한 안에 제출한 카드") int onTime) {
    }

    public record WeekPoint(
            @Schema(description = "그 주 월요일 (한국 날짜)") LocalDate weekStart,
            @Schema(description = "팀원 id → 그 주 점수") Map<Long, Integer> scores) {
    }

    /** 한 팀원의 상세: 항목별 건수·점수와 활동 목록 */
    public record MemberDetail(
            Long userId,
            String name,
            boolean me,
            Period period,
            Weights weights,
            boolean fileReviewReady,
            @Schema(description = "항목별 건수") Parts counts,
            @Schema(description = "항목별 점수") Parts points,
            int score,
            @Schema(description = "완료한 카드 중 기한이 있던 카드") int dueDone,
            @Schema(description = "그중 기한 안에 제출한 카드") int onTime,
            @Schema(description = "팀 전체 점수 중 내 몫 (0~100)") int share,
            @Schema(description = "활동 목록 (최근 것부터, 200개까지)") List<ActivityItem> activities,
            @Schema(description = "기간 안 활동이 200개보다 많으면 true") boolean truncated) {
    }

    public record ActivityItem(
            @Schema(description = "TASK_DONE·TASK_CREATED·FILE·REVIEW·MEETING·CODE") String kind,
            @Schema(description = "활동 시각 (완료·검증=승인 시각, 생성=만든 시각, 파일=승인 시각)") OffsetDateTime at,
            int points,
            @Schema(description = "0점인 까닭 (본인 카드 승인, 하루 제한). 점수가 있으면 null") String note,
            Long taskId,
            Integer taskNumber,
            String taskTitle,
            Long fileId,
            String fileName,
            @Schema(description = "검증이면 카드 담당자 이름") String counterpartName,
            @Schema(description = "회의면 회의 id, 커밋이면 커밋 id") Long refId,
            @Schema(description = "회의면 회의 제목, 커밋이면 커밋 메시지 첫 줄") String refTitle,
            @Schema(description = "업무 완료일 때: 기한 안에 제출했으면 true, 넘겼으면 false, 기한이 없었으면 null") Boolean onTime) {
    }

    // ── 내가 한 일 글로 정리 ─────────────────────────────

    /** 글 종류: 과제 제출용 / 포트폴리오용 */
    public enum WriteStyle { SUBMIT, PORTFOLIO }

    public record WriteRequest(@Schema(description = "최근 며칠 (0 = 전체)") int days,
                               @NotNull(message = "글 종류를 골라 주세요") WriteStyle style) {
    }

    public record Written(
            @Schema(description = "비슷한 일끼리 묶은 글") List<WrittenSection> sections,
            @Schema(description = "글에 쓴 활동 수") int used,
            @Schema(description = "활동이 많아서 최근 것만 썼으면 true") boolean truncated) {
    }

    public record WrittenSection(String title, String body,
                                 @Schema(description = "근거가 된 내 활동") List<ActivityItem> sources) {
    }

    /** AI 서버(POST /contribution/write)와 주고받는 모양 */
    public record AiWriteRequest(String teamName, String period, WriteStyle style, List<AiWorkItem> items) {
    }

    public record AiWorkItem(int no, String kind, String title, LocalDate date) {
    }

    public record AiWritten(List<AiSection> sections) {
    }

    public record AiSection(String title, String body, List<Integer> items) {
    }

    // ── 저장소 ↔ 서비스 ─────────────────────────────

    /** 지금 팀원 */
    public record Member(Long userId, String name) {
    }

    public enum Kind { TASK_DONE, TASK_CREATED, FILE, REVIEW, MEETING, CODE }

    /**
     * 실제 데이터에서 읽은 활동 한 건 (점수 매기기 전).
     * counterpartId: 검증이면 카드 담당자 (본인 승인인지 보려고)
     * onTime: 업무 완료일 때 기한 안에 제출했는지 (기한이 없으면 null). 점수에는 쓰지 않고 보여 주기만 해요
     * refId·refTitle: 회의(회의 id·제목)나 커밋(커밋 id·메시지 첫 줄)
     */
    public record Activity(Kind kind, Long userId, OffsetDateTime at, Long taskId, Integer taskNumber,
                           String taskTitle, Long fileId, String fileName, Long counterpartId, Boolean onTime,
                           Long refId, String refTitle) {
    }

    /** 점수를 매긴 활동 */
    public record Scored(Activity activity, int points, String note) {
    }
}

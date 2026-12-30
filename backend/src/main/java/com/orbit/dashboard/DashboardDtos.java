package com.orbit.dashboard;

import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 대시보드 응답. 팀 현황을 API 한 번에 모아서 줘요.
 * 나중에 최근 파일·다가오는 일정이 합쳐지면 Dashboard 에 필드를 하나씩 더하면 돼요.
 */
public final class DashboardDtos {

    private DashboardDtos() {
    }

    public record Dashboard(
            TeamInfo team,
            @Schema(description = "진행률 (보드에서 완료 칸에 있는 카드 비율)") Progress progress,
            @Schema(description = "마감 임박 할 일: 마감이 지났거나 " + DashboardService.DUE_SOON_DAYS
                    + "일 안에 마감인 미완료 카드. 마감 빠른 순") List<TaskItem> dueSoon,
            @Schema(description = "내 할 일: 나에게 맡겨진 미완료 카드. 마감 빠른 순 (마감 없는 카드는 뒤)") List<TaskItem> myTasks) {
    }

    public record TeamInfo(Long id, String name) {
    }

    /** 팀 전체·나·팀원별 진행률 */
    public record Progress(
            @Schema(description = "팀 전체 (담당자 없는 카드도 포함)") Rate team,
            @Schema(description = "나에게 맡겨진 카드") Rate mine,
            @Schema(description = "팀원별 (맡은 카드 기준). 이름 순") List<MemberRate> members) {
    }

    public record Rate(
            @Schema(description = "카드 수") int total,
            @Schema(description = "완료된 카드 수") int done,
            @Schema(description = "완료 비율 0~100 (카드가 없으면 0)") int percent) {

        public static Rate of(int total, int done) {
            return new Rate(total, done, total == 0 ? 0 : (int) Math.round(done * 100.0 / total));
        }
    }

    public record MemberRate(Long userId, String name, @Schema(description = "나면 true") boolean me,
                             int total, int done, int percent) {
    }

    /** 대시보드에 보여 줄 카드 한 장 */
    public record TaskItem(
            Long id,
            @Schema(description = "팀 안 카드 번호 (#1, #2 ...)") int number,
            String title,
            @Schema(description = "지금 있는 칸 이름") String columnName,
            Long assigneeId,
            String assigneeName,
            @Schema(description = "마감일 (없으면 null)") LocalDate dueDate,
            @Schema(description = "마감까지 남은 날 (한국 날짜 기준). 0 = 오늘, 음수 = 지남, 마감 없으면 null") Integer daysLeft,
            @Schema(description = "마감이 지났으면 true (검토 중이면 제출 시각으로 따져요. 할 일 보드와 같은 기준)") boolean overdue) {

        public TaskItem(Long id, int number, String title, String columnName, Long assigneeId, String assigneeName,
                        LocalDate dueDate, Integer daysLeft) {
            this(id, number, title, columnName, assigneeId, assigneeName, dueDate, daysLeft,
                    daysLeft != null && daysLeft < 0);
        }
    }

    /** 저장소가 주는 팀원별 카드 수 */
    public record MemberCount(Long userId, String name, int total, int done) {
    }
}

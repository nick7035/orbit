package com.orbit.task;

import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 할 일 타임라인(간트 차트): 마일스톤과 선행 작업. 할 일 막대 자체는 보드(/board) 의 시작일·마감일로 그려요 */
public final class TimelineDtos {

    private TimelineDtos() {
    }

    @Schema(description = "타임라인 묶음·화살표 정보")
    public record Timeline(
            @Schema(description = "마일스톤 (시작일 순)") List<Milestone> milestones,
            @Schema(description = "할 일 → 마일스톤") List<TaskMilestone> taskMilestones,
            @Schema(description = "선행 작업 (dependsOnId 가 끝나야 taskId 를 시작)") List<Link> links,
            @Schema(description = "팀장·관리자면 true (마일스톤·선행 작업을 바꿀 수 있어요)") boolean canManage) {
    }

    public record Milestone(Long id, String title, LocalDate startDate, LocalDate endDate, int position) {
    }

    public record TaskMilestone(Long taskId, Long milestoneId) {
    }

    public record Link(Long taskId, Long dependsOnId) {
    }

    @Schema(description = "마일스톤 만들기·고치기")
    public record MilestoneRequest(
            @NotBlank(message = "마일스톤 이름을 적어 주세요") @Size(max = 100, message = "이름은 100자까지예요") String title,
            @NotNull(message = "시작일을 정해 주세요") LocalDate startDate,
            @NotNull(message = "끝나는 날을 정해 주세요") LocalDate endDate) {
    }

    @Schema(description = "할 일을 마일스톤에 넣기 (null 이면 빼기)")
    public record TaskMilestoneRequest(Long milestoneId) {
    }

    @Schema(description = "선행 작업 추가")
    public record LinkRequest(@NotNull(message = "먼저 끝나야 할 일을 골라 주세요") Long dependsOnId) {
    }
}

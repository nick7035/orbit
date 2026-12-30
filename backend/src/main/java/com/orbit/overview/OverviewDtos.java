package com.orbit.overview;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.orbit.dashboard.DashboardDtos;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 팀 현황 한 번에 (B 담당).
 * 진행률·마감 임박·내 할 일은 팀원이 만든 대시보드(DashboardDtos)를 그대로 쓰고,
 * 최근 파일·다가오는 일정·최종 마감·내 일 메모를 더해요.
 */
public final class OverviewDtos {

    private OverviewDtos() {
    }

    public record Overview(
            TeamSummary team,
            @Schema(description = "진행률 (팀 전체·나·팀원별) — 대시보드와 같음") DashboardDtos.Progress progress,
            @Schema(description = "마감 임박 할 일 — 대시보드와 같음") List<DashboardDtos.TaskItem> dueSoon,
            @Schema(description = "내 할 일 — 대시보드와 같음") List<DashboardDtos.TaskItem> myTasks,
            @Schema(description = "내가 맡은 일을 짧게 정리한 메모") Memo memo,
            @Schema(description = "최근 올라온 파일 (휴지통 제외, 최근 순)") List<RecentFile> recentFiles,
            @Schema(description = "다가오는 일정 (일정·회의·최종 마감, 가까운 순)") List<UpcomingEvent> upcoming) {
    }

    public record TeamSummary(
            Long id,
            String name,
            String projectName,
            String templateName,
            @Schema(description = "내 역할: LEADER, MANAGER, MEMBER") String myRole,
            @Schema(description = "팀 최종 마감일 (없으면 null)") LocalDate finalDeadline,
            @Schema(description = "최종 마감까지 남은 날 (한국 날짜). 0 = 오늘, 음수 = 지남, 없으면 null") Integer daysLeft,
            @Schema(description = "팀을 만든 날 (한국 날짜). 마감까지 기간이 얼마나 지났는지 그릴 때 써요") LocalDate startDate) {
    }

    /** 내 일 메모: 한 줄 요약 + 몇 줄의 설명 */
    public record Memo(String headline, List<String> lines) {
    }

    public record RecentFile(
            Long id,
            String name,
            @Schema(description = "들어 있는 폴더 이름 (맨 위면 null)") String folderName,
            @Schema(description = "몇 번째 버전인지") Integer versionNo,
            Long sizeBytes,
            String mimeType,
            @Schema(description = "마지막으로 올린 사람") String uploadedByName,
            @Schema(description = "마지막으로 올린 시각") OffsetDateTime updatedAt) {
    }

    public record UpcomingEvent(
            @Schema(description = "EVENT(캘린더 일정), MEETING(회의), FINAL_DEADLINE(팀 최종 마감)") String kind,
            @Schema(description = "캘린더 일정이면 MEETING·DEADLINE·GROUP_PLAN·ETC, 아니면 null") String type,
            String title,
            OffsetDateTime startsAt,
            boolean allDay,
            String location,
            @Schema(description = "시작까지 남은 날 (한국 날짜). 0 = 오늘") int daysLeft) {
    }
}

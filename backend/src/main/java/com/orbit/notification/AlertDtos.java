package com.orbit.notification;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** 알림 보내는 시점(배정·마감)과 알림 설정(켜기·끄기, 방해 금지)의 요청·응답 */
public final class AlertDtos {

    private AlertDtos() {
    }

    // ── 알림 설정 ──────────────────────────────────────

    public record TypeSetting(
            @NotNull NotificationType type,
            @Schema(description = "화면에 보여 줄 이름", accessMode = Schema.AccessMode.READ_ONLY) String label,
            @Schema(description = "사이트 알림 받기") boolean site) {
    }

    public record QuietHoursSetting(
            @Schema(description = "방해 금지 쓰기") boolean enabled,
            @Schema(type = "string", example = "23:00") LocalTime start,
            @Schema(type = "string", example = "07:00") LocalTime end,
            @Schema(description = "방해 금지 요일 (MONDAY ... SUNDAY)") Set<@NotNull DayOfWeek> days,
            @Schema(description = "방해 금지 중에도 나를 부른 알림(멘션)은 띄우기") boolean allowMention) {
    }

    public record Settings(
            @NotNull List<@NotNull @Valid TypeSetting> types,
            @NotNull @Valid QuietHoursSetting quietHours) {
    }

    // ── 할 일·마감 알림 ──────────────────────────────────

    /** 할 일 카드 정보 (알림 문구용) */
    public record TaskSummary(Long taskId, Long teamId, String teamName, int number, String title, LocalDate dueDate) {
    }

    /** 이번 검사에서 보내기로 한(보낸 기록을 남긴) 마감 알림 한 건 */
    public record DueAlert(Long taskId, Long userId, String kind, Long teamId, String teamName, int number,
                           String title, LocalDate dueDate) {
    }

    public record DeadlineCheckResult(
            @Schema(description = "검사한 시각 (한국 시간)") OffsetDateTime checkedAt,
            @Schema(description = "보낸 마감 알림 수 (끈 사람은 기록만 남아요)") int sent,
            @Schema(description = "보내지 않고 넘어간 이유 (있을 때만)") String skipped) {
    }
}

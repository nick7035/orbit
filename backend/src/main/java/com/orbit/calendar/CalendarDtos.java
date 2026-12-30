package com.orbit.calendar;

import java.time.OffsetDateTime;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 팀 캘린더 일정 (calendar_events) + 예약 회의(meetings) */
public final class CalendarDtos {

    private CalendarDtos() {
    }

    @Schema(description = "캘린더에 그릴 일정 하나. 일정(EVENT)은 calendar_events, 회의(MEETING)는 예약 회의예요")
    public record Item(
            @Schema(description = "EVENT(일정) 또는 MEETING(예약 회의)") String source,
            Long id,
            @Schema(description = "ETC(일정) · MEETING(회의) · DEADLINE(마감) · GROUP_PLAN(모임·여행)") String type,
            String title,
            OffsetDateTime startsAt,
            OffsetDateTime endsAt,
            @Schema(description = "종일 일정이면 true (시간표가 아니라 맨 위 '종일' 줄에 보여요)") boolean allDay,
            String location,
            String description,
            Long createdBy,
            String createdByName,
            @Schema(description = "내가 고치거나 지울 수 있는지 (만든 사람 · 팀장 · 관리자)") boolean editable,
            @Schema(description = "일정 내용의 지문. 고치거나 지울 때 같이 보내면, 그 사이 바뀐 일정은 409 예요 (회의는 null)") String version) {
    }

    @Schema(description = "일정 만들기·고치기")
    public record EventRequest(
            @NotBlank(message = "일정 제목을 적어 주세요") @Size(max = 200, message = "제목은 200자까지예요") String title,
            @Pattern(regexp = "ETC|MEETING|DEADLINE|GROUP_PLAN", message = "일정 종류를 다시 골라 주세요") String type,
            @NotNull(message = "시작 시각을 정해 주세요") OffsetDateTime startsAt,
            @NotNull(message = "끝 시각을 정해 주세요") OffsetDateTime endsAt,
            @Schema(description = "종일이면 true (없으면 false)") Boolean allDay,
            @Size(max = 200, message = "장소는 200자까지예요") String location,
            @Size(max = 2000, message = "메모는 2000자까지예요") String description,
            @Schema(description = "고치기 창을 연 때의 version (선택. 만들 때는 안 써요)") String version) {

        public EventRequest(String title, String type, OffsetDateTime startsAt, OffsetDateTime endsAt, Boolean allDay,
                            String location, String description) {
            this(title, type, startsAt, endsAt, allDay, location, description, null);
        }

        public boolean isAllDay() {
            return Boolean.TRUE.equals(allDay);
        }
    }
}

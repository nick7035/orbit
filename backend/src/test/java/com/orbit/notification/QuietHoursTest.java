package com.orbit.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** 방해 금지 시간 계산 (DB 없이 돌아가요) */
class QuietHoursTest {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final Set<DayOfWeek> EVERY_DAY = EnumSet.allOf(DayOfWeek.class);

    /** 2026-11-27 은 금요일 */
    static ZonedDateTime at(int day, int hour, int minute) {
        return ZonedDateTime.of(LocalDateTime.of(2026, 11, day, hour, minute), SEOUL);
    }

    static QuietHours quiet(String start, String end, Set<DayOfWeek> days, boolean allowMention) {
        return new QuietHours(LocalTime.parse(start), LocalTime.parse(end), days, allowMention);
    }

    @Test
    void 낮_구간은_시작은_포함하고_끝은_포함하지_않는다() {
        QuietHours q = quiet("13:00", "14:00", EVERY_DAY, false);
        assertThat(q.isQuietAt(at(27, 12, 59))).isFalse();
        assertThat(q.isQuietAt(at(27, 13, 0))).isTrue();
        assertThat(q.isQuietAt(at(27, 13, 59))).isTrue();
        assertThat(q.isQuietAt(at(27, 14, 0))).isFalse();
    }

    @Test
    void 밤을_넘기는_구간() {
        QuietHours q = quiet("23:00", "07:00", EVERY_DAY, false);
        assertThat(q.isQuietAt(at(27, 22, 59))).isFalse();
        assertThat(q.isQuietAt(at(27, 23, 30))).isTrue();
        assertThat(q.isQuietAt(at(28, 3, 0))).isTrue();
        assertThat(q.isQuietAt(at(28, 7, 0))).isFalse();
        assertThat(q.isQuietAt(at(28, 12, 0))).isFalse();
    }

    @Test
    void 밤을_넘기면_요일은_시작하는_날_기준() {
        QuietHours fridayNight = quiet("23:00", "07:00", EnumSet.of(DayOfWeek.FRIDAY), false);
        assertThat(fridayNight.isQuietAt(at(27, 23, 30))).as("금 23:30").isTrue();
        assertThat(fridayNight.isQuietAt(at(28, 6, 0))).as("토 06:00 (금요일 밤에 시작)").isTrue();
        assertThat(fridayNight.isQuietAt(at(27, 6, 0))).as("금 06:00 (목요일 밤은 아님)").isFalse();
        assertThat(fridayNight.isQuietAt(at(28, 23, 30))).as("토 23:30").isFalse();
    }

    @Test
    void 고른_요일에만_적용된다() {
        QuietHours weekend = quiet("10:00", "18:00", EnumSet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), false);
        assertThat(weekend.isQuietAt(at(27, 12, 0))).as("금").isFalse();
        assertThat(weekend.isQuietAt(at(28, 12, 0))).as("토").isTrue();
        assertThat(weekend.isQuietAt(at(29, 12, 0))).as("일").isTrue();
    }

    @Test
    void 멘션_허용이면_방해_금지_중에도_멘션은_조용히_하지_않는다() {
        ZonedDateTime night = at(27, 23, 30);
        QuietHours allow = quiet("23:00", "07:00", EVERY_DAY, true);
        QuietHours deny = quiet("23:00", "07:00", EVERY_DAY, false);

        assertThat(allow.silences(NotificationType.MENTION, night)).isFalse();
        assertThat(allow.silences(NotificationType.TASK, night)).isTrue();
        assertThat(deny.silences(NotificationType.MENTION, night)).isTrue();
    }

    @Test
    void 요일은_숫자로_저장했다가_되돌릴_수_있다() {
        assertThat(QuietHours.toMask(EVERY_DAY)).isEqualTo(127);
        assertThat(QuietHours.toMask(EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.SUNDAY))).isEqualTo(1 + 64);
        assertThat(QuietHours.fromMask(1 + 4 + 16))
                .containsExactlyInAnyOrder(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY);
    }
}

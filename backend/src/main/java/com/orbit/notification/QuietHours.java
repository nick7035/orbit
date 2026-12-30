package com.orbit.notification;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.Set;

/**
 * 방해 금지 시간 (사람마다 하나). users.dnd_start / dnd_end / dnd_days / dnd_allow_mention.
 *
 * - 시작 ≤ 지금 < 끝 이면 방해 금지예요. 끝 시각은 포함하지 않아요 (07:00 에 끝나면 07:00 부터는 알림이 떠요).
 * - 23:00 ~ 07:00 처럼 밤을 넘기면 요일은 시작하는 날 기준이에요.
 *   예) 금요일만 23:00 ~ 07:00 → 금 23:00 ~ 토 07:00 이 방해 금지
 */
public record QuietHours(LocalTime start, LocalTime end, Set<DayOfWeek> days, boolean allowMention) {

    public QuietHours {
        days = days.isEmpty() ? EnumSet.noneOf(DayOfWeek.class) : EnumSet.copyOf(days);
    }

    /** 지금이 방해 금지 시간인가 */
    public boolean isQuietAt(ZonedDateTime at) {
        LocalTime time = at.toLocalTime();
        DayOfWeek today = at.getDayOfWeek();
        if (start.isBefore(end)) {
            return days.contains(today) && !time.isBefore(start) && time.isBefore(end);
        }
        // 밤을 넘기는 경우: 오늘 시작한 구간(시작 이후) 또는 어제 시작한 구간(끝 이전)
        if (!time.isBefore(start)) {
            return days.contains(today);
        }
        return time.isBefore(end) && days.contains(today.minus(1));
    }

    /** 이 종류의 알림을 지금 조용히(목록에만) 보내야 하나. 멘션 허용이면 멘션은 그대로 띄워요 */
    public boolean silences(NotificationType type, ZonedDateTime at) {
        if (type == NotificationType.MENTION && allowMention) {
            return false;
        }
        return isQuietAt(at);
    }

    /** 요일 → 숫자 (월=1, 화=2, 수=4 ... 일=64 의 합) */
    public static int toMask(Set<DayOfWeek> days) {
        int mask = 0;
        for (DayOfWeek day : days) {
            mask |= 1 << (day.getValue() - 1);
        }
        return mask;
    }

    public static Set<DayOfWeek> fromMask(int mask) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            if ((mask & (1 << (day.getValue() - 1))) != 0) {
                days.add(day);
            }
        }
        return days;
    }
}

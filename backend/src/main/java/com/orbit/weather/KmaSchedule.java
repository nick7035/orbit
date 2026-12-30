package com.orbit.weather;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

/**
 * 기상청 발표 시각 고르기 (모두 한국 시간).
 * <ul>
 *   <li>단기예보: 02·05·08·11·14·17·20·23시 발표, 10분쯤 뒤부터 받을 수 있어요</li>
 *   <li>중기예보: 06·18시 발표</li>
 * </ul>
 * 발표 직후라 자료가 아직 없으면 바로 앞 발표로 다시 불러요 ({@link #previousShort}, {@link #previousMid}).
 */
final class KmaSchedule {

    /** 발표하고 이만큼 지나야 받아요 */
    static final int SHORT_DELAY_MINUTES = 10;
    static final int MID_DELAY_MINUTES = 20;

    private KmaSchedule() {
    }

    /** 지금 받을 수 있는 가장 최근 단기예보 발표 시각 */
    static LocalDateTime shortBase(LocalDateTime now) {
        LocalDateTime t = now.minusMinutes(SHORT_DELAY_MINUTES).truncatedTo(ChronoUnit.HOURS);
        // 02시부터 3시간 간격: (시 - 2) 가 3의 배수가 될 때까지 앞으로
        while (Math.floorMod(t.getHour() - 2, 3) != 0) {
            t = t.minusHours(1);
        }
        return t;
    }

    static LocalDateTime previousShort(LocalDateTime base) {
        return base.minusHours(3);
    }

    /** 지금 받을 수 있는 가장 최근 중기예보 발표 시각 (06시 또는 18시) */
    static LocalDateTime midBase(LocalDateTime now) {
        LocalDateTime t = now.minusMinutes(MID_DELAY_MINUTES);
        LocalTime time = t.toLocalTime();
        if (time.getHour() >= 18) {
            return t.toLocalDate().atTime(18, 0);
        }
        if (time.getHour() >= 6) {
            return t.toLocalDate().atTime(6, 0);
        }
        return t.toLocalDate().minusDays(1).atTime(18, 0);
    }

    static LocalDateTime previousMid(LocalDateTime base) {
        return base.minusHours(12);
    }
}

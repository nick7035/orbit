package com.orbit.weather;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

class KmaScheduleTest {

    private static LocalDateTime at(int day, int hour, int minute) {
        return LocalDateTime.of(2026, 12, day, hour, minute);
    }

    @Test
    void 단기예보는_발표_10분_뒤부터() {
        assertThat(KmaSchedule.shortBase(at(1, 11, 9))).isEqualTo(at(1, 8, 0));
        assertThat(KmaSchedule.shortBase(at(1, 11, 10))).isEqualTo(at(1, 11, 0));
        assertThat(KmaSchedule.shortBase(at(1, 13, 59))).isEqualTo(at(1, 11, 0));
        assertThat(KmaSchedule.shortBase(at(1, 23, 30))).isEqualTo(at(1, 23, 0));
    }

    @Test
    void 새벽_2시_10분_전에는_어제_23시() {
        assertThat(KmaSchedule.shortBase(at(2, 0, 30))).isEqualTo(at(1, 23, 0));
        assertThat(KmaSchedule.shortBase(at(2, 2, 5))).isEqualTo(at(1, 23, 0));
        assertThat(KmaSchedule.shortBase(at(2, 2, 10))).isEqualTo(at(2, 2, 0));
        assertThat(KmaSchedule.previousShort(at(2, 2, 0))).isEqualTo(at(1, 23, 0));
    }

    @Test
    void 중기예보는_6시와_18시() {
        assertThat(KmaSchedule.midBase(at(2, 5, 0))).isEqualTo(at(1, 18, 0));
        assertThat(KmaSchedule.midBase(at(2, 6, 10))).isEqualTo(at(1, 18, 0));
        assertThat(KmaSchedule.midBase(at(2, 6, 20))).isEqualTo(at(2, 6, 0));
        assertThat(KmaSchedule.midBase(at(2, 17, 0))).isEqualTo(at(2, 6, 0));
        assertThat(KmaSchedule.midBase(at(2, 18, 30))).isEqualTo(at(2, 18, 0));
        assertThat(KmaSchedule.previousMid(at(2, 6, 0))).isEqualTo(at(1, 18, 0));
    }
}

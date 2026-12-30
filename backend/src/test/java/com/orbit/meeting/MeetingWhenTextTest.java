package com.orbit.meeting;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;

import org.junit.jupiter.api.Test;

/** 예약 알림의 시각은 한국 시간이에요 */
class MeetingWhenTextTest {

    @Test
    void UTC_로_와도_한국_시간으로_적어요() {
        assertThat(MeetingService.whenText(OffsetDateTime.parse("2026-11-27T15:30:00Z")))
                .isEqualTo("11월 28일 오전 12:30");
    }
}

package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** 걸린 시간 → 마일스톤 날 수 (설계 2-3 · 6-7). DB 없이 돌아요 */
class FollowPeriodTest {

    @Test
    void 설계_문서의_예() {
        assertThat(FollowPeriod.days("주말 이틀")).isEqualTo(2);
        assertThat(FollowPeriod.days("3일")).isEqualTo(3);
        assertThat(FollowPeriod.days("약 2주 (12/1 ~ 12/14)")).isEqualTo(14);
        assertThat(FollowPeriod.days("2시간")).isEqualTo(1);
        assertThat(FollowPeriod.days("1.5주")).isEqualTo(11);
        assertThat(FollowPeriod.days("한 달")).isEqualTo(30);
        assertThat(FollowPeriod.days("한달")).isEqualTo(30);
        assertThat(FollowPeriod.days("3개월")).isEqualTo(30);
        assertThat(FollowPeriod.days("보름")).isEqualTo(15);
        assertThat(FollowPeriod.days("주말")).isEqualTo(2);
        assertThat(FollowPeriod.days("")).isEqualTo(7);
        assertThat(FollowPeriod.days(null)).isEqualTo(7);
        assertThat(FollowPeriod.days("빨리")).isEqualTo(7);
    }

    @Test
    void 글에서_가장_먼저_나오는_것() {
        assertThat(FollowPeriod.days("2일 3시간")).isEqualTo(2);
        assertThat(FollowPeriod.days("일주일 (하루 2시간씩)")).isEqualTo(7);
        assertThat(FollowPeriod.days("3 일")).isEqualTo(3);
        assertThat(FollowPeriod.days("1주일")).isEqualTo(7);
        assertThat(FollowPeriod.days("30분")).isEqualTo(1);
        assertThat(FollowPeriod.days("2달")).isEqualTo(30);
        assertThat(FollowPeriod.days("0일")).isEqualTo(1);
    }

    @Test
    void 숫자가_너무_길면_못_읽어요() {
        assertThat(FollowPeriod.days("9999999일")).isEqualTo(7);
        assertThat(FollowPeriod.days("999999일")).isEqualTo(30);
    }

    @Test
    void 기간은_오늘부터() {
        FollowPeriod.Period p = FollowPeriod.of("3일", LocalDate.of(2026, 12, 17));
        assertThat(p.from()).isEqualTo(LocalDate.of(2026, 12, 17));
        assertThat(p.to()).isEqualTo(LocalDate.of(2026, 12, 19));
        assertThat(p.days()).isEqualTo(3);
    }
}

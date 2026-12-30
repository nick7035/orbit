package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.orbit.community.FollowDtos.Cards;
import com.orbit.community.FollowDtos.Existing;
import com.orbit.community.FollowDtos.Files;
import com.orbit.community.FollowRepository.History;

class FollowExistingTest {

    private static final Instant TIME = Instant.parse("2026-12-20T15:00:00Z");
    private static final LocalDate DATE = LocalDate.of(2026, 12, 21);

    @Test
    void 최근_번호부터_남은_쪽을_각각_찾아요() {
        var rows = List.of(new History(4, 10, 1, 40L, null, TIME),
                new History(3, 10, 2, 30L, 31L, TIME.minusSeconds(1)),
                new History(2, 10, 1, 20L, 21L, TIME),
                new History(1, 10, 1, 10L, null, TIME));
        assertThat(FollowExisting.merge(1, rows, Map.of(20L, 10L, 10L, 10L), Map.of(31L, 10L, 21L, 10L), Map.of(20L, 99L)))
                .containsExactly(new Existing(10, 3, new Cards(20, 99L, DATE, true), new Files(31, DATE.minusDays(1), false)));
        assertThat(FollowExisting.merge(1, rows, Map.of(), Map.of(), Map.of())).isEmpty();
    }

    @Test
    void 다른_팀의_마일스톤과_폴더는_빼요() {
        var rows = List.of(new History(2, 10, 1, 20L, 21L, TIME), new History(1, 11, 2, 10L, 11L, TIME));
        assertThat(FollowExisting.merge(1, rows, Map.of(20L, 10L, 10L, 10L), Map.of(21L, 11L, 11L, 11L), Map.of()))
                .containsExactly(new Existing(10, 2, new Cards(20, null, DATE, true), null),
                        new Existing(11, 1, null, new Files(11, DATE, false)));
    }

    @Test
    void 카드가_없거나_여러_장이면_마일스톤만_열어요() {
        var rows = List.of(new History(3, 10, 1, 30L, null, TIME),
                new History(2, 11, 1, 20L, null, TIME), new History(1, 12, 1, 10L, null, TIME));
        var teams = Map.of(30L, 10L, 20L, 11L, 10L, 12L);
        assertThat(FollowExisting.merge(1, rows, teams, Map.of(), Map.of(20L, 42L)))
                .extracting(e -> e.cards().taskId()).containsExactly(null, 42L, null);
    }

    @Test
    void 고른_쪽만_겹쳐요() {
        var cards = new Existing(1, 1, new Cards(2, null, DATE, true), null);
        var files = new Existing(1, 2, null, new Files(3, DATE, false));
        assertThat(FollowExisting.overlaps(cards, true, false)).isTrue();
        assertThat(FollowExisting.overlaps(cards, false, true)).isFalse();
        assertThat(FollowExisting.overlaps(files, true, false)).isFalse();
        assertThat(FollowExisting.overlaps(files, false, true)).isTrue();
        assertThat(FollowExisting.overlaps(files, true, true)).isTrue();
        assertThat(FollowExisting.overlaps(cards, false, false)).isFalse();
    }

    @Test
    void 번호까지_백_글자로_맞춰요() {
        assertThat(FollowExisting.milestoneTitle("제목", List.of("제목", "제목 (3)"))).isEqualTo("제목 (2)");
        assertThat(FollowExisting.milestoneTitle("제목", List.of("제목", "제목 (2)"))).isEqualTo("제목 (3)");
        String title = "🚀".repeat(101);
        assertThat(FollowExisting.milestoneTitle(title, List.of())).isEqualTo("🚀".repeat(100));
        assertThat(FollowExisting.milestoneTitle(title, List.of("🚀".repeat(100)))).isEqualTo("🚀".repeat(96) + " (2)");
        String spaced = "가".repeat(95) + " 끝이에요";
        assertThat(FollowExisting.milestoneTitle(spaced, List.of(spaced))).isEqualTo("가".repeat(95) + " (2)");
    }
}

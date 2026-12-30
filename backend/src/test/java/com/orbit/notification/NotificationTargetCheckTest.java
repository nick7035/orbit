package com.orbit.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class NotificationTargetCheckTest {

    private static final long ME = 7;
    private static final long TEAM = 10;

    private JdbcTemplate jdbc;
    private NotificationTargetCheck check;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        check = new NotificationTargetCheck(jdbc);
        member(true);
    }

    private void member(boolean yes) {
        when(jdbc.queryForObject(startsWith("select exists(select 1 from team_members"), eq(Boolean.class), eq(TEAM), eq(ME)))
                .thenReturn(yes);
    }

    @SuppressWarnings("unchecked")
    private void rows(String sqlStart, long id, OffsetDateTime... values) {
        when(jdbc.query(startsWith(sqlStart), any(RowMapper.class), eq(id), eq(TEAM)))
                .thenReturn(Arrays.asList(values));
    }

    @Test
    void 링크가_없거나_팀_밖이면_그대로_연다() {
        assertThat(check.check(ME, null).ok()).isTrue();
        assertThat(check.check(ME, "/contracts/3").ok()).isTrue();
    }

    @Test
    void 팀원이_아니면_막는다() {
        member(false);

        assertThat(check.check(ME, "/teams/10/board?task=1").message()).contains("팀원이 아니");
    }

    @Test
    void 끝난_회의는_막는다() {
        rows("select ended_at from meetings", 5, OffsetDateTime.now());

        NotificationTargetCheck.Result r = check.check(ME, "/teams/10/meeting?meeting=5");

        assertThat(r.ok()).isFalse();
        assertThat(r.message()).isEqualTo("이미 종료된 회의예요.");
    }

    @Test
    void 진행_중인_회의는_연다() {
        rows("select ended_at from meetings", 5, (OffsetDateTime) null);

        assertThat(check.check(ME, "/teams/10/meeting?meeting=5").ok()).isTrue();
    }

    @Test
    void 취소된_회의는_막는다() {
        rows("select ended_at from meetings", 5);

        assertThat(check.check(ME, "/teams/10/meeting?meeting=5").message()).contains("취소");
    }

    @Test
    void 휴지통의_파일은_막는다() {
        rows("select deleted_at from files", 9, OffsetDateTime.now());

        assertThat(check.check(ME, "/teams/10/cloud?file=9").message()).contains("휴지통");
    }

    @Test
    void 주소_뒤_값을_읽는다() {
        assertThat(NotificationTargetCheck.query("/teams/1/chat?room=2&message=3#x"))
                .containsEntry("room", "2").containsEntry("message", "3");
        assertThat(NotificationTargetCheck.query("/teams/1/board")).isEmpty();
    }

    @Test
    void 없는_폴더는_막고_있으면_연다() {
        when(jdbc.queryForObject(startsWith("select exists(select 1 from folders"), eq(Boolean.class), eq(3L), eq(TEAM)))
                .thenReturn(false);
        assertThat(check.check(ME, "/teams/10/cloud?folder=3").message()).isEqualTo("지워진 폴더예요.");

        when(jdbc.queryForObject(startsWith("select exists(select 1 from folders"), eq(Boolean.class), eq(3L), eq(TEAM)))
                .thenReturn(true);
        assertThat(check.check(ME, "/teams/10/cloud?folder=3").ok()).isTrue();
    }
}

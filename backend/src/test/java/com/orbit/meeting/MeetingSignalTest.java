package com.orbit.meeting;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.NotificationService;

/** 연결 정보 전달 거절 조건 (DB 없이 돌아가요) */
class MeetingSignalTest {

    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final TeamLookup teams = mock(TeamLookup.class);
    final RealtimeRelay relay = mock(RealtimeRelay.class);
    final MeetingService service = new MeetingService(jdbc, mock(NamedParameterJdbcTemplate.class), teams, relay,
            mock(NotificationService.class));

    @SuppressWarnings("unchecked")
    private void meeting(OffsetDateTime endedAt) {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(5L))).thenAnswer(call -> {
            ResultSet rs = mock(ResultSet.class);
            when(rs.getLong("id")).thenReturn(5L);
            when(rs.getLong("team_id")).thenReturn(1L);
            when(rs.getObject("ended_at", OffsetDateTime.class)).thenReturn(endedAt);
            return List.of(((RowMapper<Object>) call.getArgument(1)).mapRow(rs, 0));
        });
    }

    @Test
    void 끝난_회의에는_보낼_수_없어요() {
        meeting(OffsetDateTime.now());
        when(teams.isMember(anyLong(), anyLong())).thenReturn(true);

        assertThatThrownBy(() -> service.signal(5L, 10L, 11L, "state", null)).isInstanceOf(ApiException.class);
        verifyNoInteractions(relay);
    }

    @Test
    void 팀에서_빠진_사람과는_주고받을_수_없어요() {
        meeting(null);
        when(teams.isMember(1L, 10L)).thenReturn(true);
        when(teams.isMember(1L, 11L)).thenReturn(false);

        assertThatThrownBy(() -> service.signal(5L, 10L, 11L, "state", null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.signal(5L, 11L, 10L, "state", null)).isInstanceOf(ApiException.class);
        verifyNoInteractions(relay);
    }
}

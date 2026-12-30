package com.orbit.meeting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.NotificationService;

/** 끝난 회의 내역 삭제 (DB 없이): 권한, 끝나지 않은 회의 거절, 행·채팅방 삭제와 녹음 파일 키 */
class MeetingDeleteHistoryTest {

    static final long TEAM = 1L;
    static final long OWNER = 10L;
    static final long LEADER = 11L;
    static final long OTHER = 12L;
    static final String DELETE_MEETING = "delete from meetings where id = ?";
    static final String DELETE_ROOM = "delete from chat_rooms where id = ? and team_id = ? and type = 'MEETING'";
    static final OffsetDateTime STARTED = OffsetDateTime.parse("2026-12-04T09:00:00+09:00");
    static final OffsetDateTime ENDED = OffsetDateTime.parse("2026-12-04T10:00:00+09:00");

    JdbcTemplate jdbc;
    TeamLookup teams;
    RealtimeRelay relay;
    MeetingService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        teams = mock(TeamLookup.class);
        relay = mock(RealtimeRelay.class);
        service = new MeetingService(jdbc, mock(NamedParameterJdbcTemplate.class), teams, relay, mock(NotificationService.class));
        when(teams.isLeader(TEAM, LEADER)).thenReturn(true);
        when(teams.members(TEAM)).thenReturn(List.of(
                new TeamLookup.UserBrief(OWNER, "만든이", null), new TeamLookup.UserBrief(LEADER, "팀장", null), new TeamLookup.UserBrief(OTHER, "다른이", null)));
        when(jdbc.queryForList(anyString(), eq(String.class), eq(5L))).thenReturn(List.of("rec/a.webm"));
    }

    @SuppressWarnings("unchecked")
    private void meeting(OffsetDateTime endedAt, Long roomId) {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(5L))).thenAnswer(call -> {
            ResultSet rs = mock(ResultSet.class);
            when(rs.getLong("id")).thenReturn(5L);
            when(rs.getLong("team_id")).thenReturn(TEAM);
            when(rs.getObject("room_id")).thenReturn(roomId);
            when(rs.getString("title")).thenReturn("스프린트 회의");
            when(rs.getObject("started_at", OffsetDateTime.class)).thenReturn(STARTED);
            when(rs.getObject("ended_at", OffsetDateTime.class)).thenReturn(endedAt);
            when(rs.getObject("created_by")).thenReturn(OWNER);
            return List.of(((RowMapper<Object>) call.getArgument(1)).mapRow(rs, 0));
        });
    }

    private void assertStatus(Runnable call, HttpStatus status) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(status));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(relay, never()).toUser(anyLong(), anyString(), any());
    }

    @Test
    void 만든_사람이_지우면_회의와_채팅방을_지우고_녹음_파일_키를_돌려줘요() {
        meeting(ENDED, 7L);

        List<String> audio = service.deleteHistory(5L, OWNER);

        assertThat(audio).containsExactly("rec/a.webm");
        verify(jdbc).update(DELETE_MEETING, 5L);
        verify(jdbc).update(DELETE_ROOM, 7L, TEAM);
        verify(relay, times(3)).toUser(anyLong(), anyString(), any());
    }

    @Test
    void 팀장은_남이_만든_회의도_지울_수_있어요() {
        meeting(ENDED, null);

        service.deleteHistory(5L, LEADER);

        verify(jdbc).update(DELETE_MEETING, 5L);
        verify(jdbc, never()).update(eq(DELETE_ROOM), any(Object[].class));
    }

    @Test
    void 만든_사람도_팀장도_아니면_403() {
        meeting(ENDED, 7L);

        assertStatus(() -> service.deleteHistory(5L, OTHER), HttpStatus.FORBIDDEN);
    }

    @Test
    void 끝나지_않은_회의는_409() {
        meeting(null, 7L);

        assertStatus(() -> service.deleteHistory(5L, OWNER), HttpStatus.CONFLICT);
    }
}

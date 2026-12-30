package com.orbit.meeting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;

/** 예약 회의 취소 (DB 없이): 권한, 시작한 회의 거절, 없는 회의, 행 삭제와 알림 */
class MeetingCancelTest {

    static final long TEAM = 1L;
    static final long OWNER = 10L;
    static final long LEADER = 11L;
    static final long OTHER = 12L;
    static final String DELETE_MEETING = "delete from meetings where id = ? and started_at is null and ended_at is null";
    static final String DELETE_ROOM = "delete from chat_rooms where id = ? and team_id = ? and type = 'MEETING'";

    JdbcTemplate jdbc;
    TeamLookup teams;
    RealtimeRelay relay;
    NotificationService notifications;
    MeetingService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        teams = mock(TeamLookup.class);
        relay = mock(RealtimeRelay.class);
        notifications = mock(NotificationService.class);
        service = new MeetingService(jdbc, mock(NamedParameterJdbcTemplate.class), teams, relay, notifications);
        when(teams.isLeader(TEAM, LEADER)).thenReturn(true);
        when(teams.members(TEAM)).thenReturn(List.of(
                new TeamLookup.UserBrief(OWNER, "만든이", null), new TeamLookup.UserBrief(LEADER, "팀장", null), new TeamLookup.UserBrief(OTHER, "다른이", null)));
    }

    @SuppressWarnings("unchecked")
    private void meeting(OffsetDateTime scheduledAt, OffsetDateTime startedAt, OffsetDateTime endedAt) {
        meeting(scheduledAt, startedAt, endedAt, 7L, OWNER);
    }

    /** roomId / createdBy 가 null 인 (방이 없거나 만든 사람이 탈퇴한) 회의도 만들 수 있어요 */
    @SuppressWarnings("unchecked")
    private void meeting(OffsetDateTime scheduledAt, OffsetDateTime startedAt, OffsetDateTime endedAt, Long roomId, Long createdBy) {
        when(jdbc.update(eq(DELETE_MEETING), eq(5L))).thenReturn(1);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(5L))).thenAnswer(call -> {
            ResultSet rs = mock(ResultSet.class);
            when(rs.getLong("id")).thenReturn(5L);
            when(rs.getLong("team_id")).thenReturn(TEAM);
            when(rs.getObject("room_id")).thenReturn(roomId);
            when(rs.getString("title")).thenReturn("스프린트 회의");
            when(rs.getObject("scheduled_at", OffsetDateTime.class)).thenReturn(scheduledAt);
            when(rs.getObject("started_at", OffsetDateTime.class)).thenReturn(startedAt);
            when(rs.getObject("ended_at", OffsetDateTime.class)).thenReturn(endedAt);
            when(rs.getObject("created_by")).thenReturn(createdBy);
            return List.of(((RowMapper<Object>) call.getArgument(1)).mapRow(rs, 0));
        });
    }

    private static OffsetDateTime soon() {
        return OffsetDateTime.parse("2026-12-04T09:00:00+09:00");
    }

    private void assertStatus(Runnable call, HttpStatus status) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(status));
        verifyNothingRemoved();
    }

    /** 거절된 취소는 아무것도 지우지 않고, 알리지도 않아요 */
    private void verifyNothingRemoved() {
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(notifications, never()).send(any(Notice.class), org.mockito.ArgumentMatchers.<java.util.Collection<Long>>any());
        verify(relay, never()).toUser(org.mockito.ArgumentMatchers.anyLong(), anyString(), any());
    }

    @Test
    void 만든_사람이_취소하면_회의와_채팅방을_지우고_팀원에게_알려요() {
        meeting(soon(), null, null);

        service.cancel(5L, OWNER);

        verify(jdbc).update(DELETE_MEETING, 5L);
        verify(jdbc).update(DELETE_ROOM, 7L, TEAM);
        ArgumentCaptor<Notice> notice = ArgumentCaptor.forClass(Notice.class);
        verify(notifications).send(notice.capture(), eq((java.util.Collection<Long>) List.of(OWNER, LEADER, OTHER)));
        assertThat(notice.getValue().title()).isEqualTo("'스프린트 회의' 회의 예약이 취소됐어요");
        assertThat(notice.getValue().body()).contains("12월 4일");
        assertThat(notice.getValue().actorId()).isEqualTo(OWNER);
        assertThat(notice.getValue().link()).isNull();
        verify(relay, org.mockito.Mockito.times(3)).toUser(org.mockito.ArgumentMatchers.anyLong(), anyString(), any());
    }

    @Test
    void 팀장은_남이_만든_예약도_취소할_수_있어요() {
        meeting(soon(), null, null);

        service.cancel(5L, LEADER);

        verify(jdbc).update(DELETE_MEETING, 5L);
    }

    @Test
    void 만든_사람도_팀장도_아니면_403() {
        meeting(soon(), null, null);

        assertStatus(() -> service.cancel(5L, OTHER), HttpStatus.FORBIDDEN);
    }

    @Test
    void 팀원이_아니면_거절() {
        meeting(soon(), null, null);
        org.mockito.Mockito.doThrow(ApiException.forbidden("팀원이 아니에요")).when(teams).requireMember(TEAM, 99L);

        assertStatus(() -> service.cancel(5L, 99L), HttpStatus.FORBIDDEN);
    }

    @Test
    void 채팅방이_없는_회의도_취소돼요() {
        meeting(soon(), null, null, null, OWNER);

        service.cancel(5L, OWNER);

        verify(jdbc).update(DELETE_MEETING, 5L);
        verify(jdbc, never()).update(eq(DELETE_ROOM), any(Object[].class));
    }

    @Test
    void 만든_사람이_없는_회의는_팀원이_403_팀장은_취소해요() {
        meeting(soon(), null, null, 7L, null);
        assertStatus(() -> service.cancel(5L, OTHER), HttpStatus.FORBIDDEN);

        service.cancel(5L, LEADER);

        verify(jdbc).update(DELETE_MEETING, 5L);
    }

    @Test
    void 읽은_뒤_회의가_시작돼_지운_행이_없으면_409이고_방도_알림도_없어요() {
        meeting(soon(), null, null);
        when(jdbc.update(eq(DELETE_MEETING), eq(5L))).thenReturn(0); // 그 사이 시작함

        assertThatThrownBy(() -> service.cancel(5L, OWNER)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getMessage()).isEqualTo("이미 시작한 회의는 취소할 수 없어요.");
        });

        verify(jdbc, never()).update(eq(DELETE_ROOM), any(Object[].class));
        verify(notifications, never()).send(any(Notice.class), org.mockito.ArgumentMatchers.<java.util.Collection<Long>>any());
        verify(relay, never()).toUser(org.mockito.ArgumentMatchers.anyLong(), anyString(), any());
    }

    @Test
    void 시작했거나_끝난_회의는_409() {
        meeting(soon(), OffsetDateTime.parse("2026-12-04T09:01:00+09:00"), null);
        assertStatus(() -> service.cancel(5L, OWNER), HttpStatus.CONFLICT);

        meeting(soon(), OffsetDateTime.parse("2026-12-04T09:01:00+09:00"), OffsetDateTime.parse("2026-12-04T10:00:00+09:00"));
        assertStatus(() -> service.cancel(5L, OWNER), HttpStatus.CONFLICT);
    }

    @Test
    void 시간_없이_만들고_아무도_안_들어간_회의도_지워요_알림은_없어요() {
        meeting(null, null, null);

        service.cancel(5L, OWNER);

        verify(notifications, never()).send(any(), org.mockito.ArgumentMatchers.<java.util.Collection<Long>>any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void 없는_회의는_404() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(6L))).thenReturn(List.of());

        assertThatThrownBy(() -> service.cancel(6L, OWNER)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}

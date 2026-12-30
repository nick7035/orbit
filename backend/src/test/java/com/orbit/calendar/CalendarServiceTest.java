package com.orbit.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;

class CalendarServiceTest {

    static final long TEAM = 1L;
    static final long LEADER = 10L;
    static final long MEMBER = 20L;
    static final long OTHER = 30L;
    static final LocalDate FROM = LocalDate.of(2026, 11, 1);
    static final LocalDate TO = LocalDate.of(2026, 12, 12);
    static final OffsetDateTime TEN = OffsetDateTime.parse("2026-11-27T10:00:00+09:00");

    CalendarRepository repo;
    CalendarService service;

    @BeforeEach
    void setUp() {
        repo = mock(CalendarRepository.class);
        TeamAccess access = mock(TeamAccess.class);
        TeamMember leader = member(LEADER, TeamMember.LEADER);
        TeamMember member = member(MEMBER, TeamMember.MEMBER);
        TeamMember other = member(OTHER, TeamMember.MEMBER);
        when(access.requireMember(TEAM, LEADER)).thenReturn(leader);
        when(access.requireMember(TEAM, MEMBER)).thenReturn(member);
        when(access.requireMember(TEAM, OTHER)).thenReturn(other);
        service = new CalendarService(repo, access);
    }

    static TeamMember member(long userId, String role) {
        TeamMember m = TeamMember.newMember(TEAM, userId);
        m.changeRole(role);
        return m;
    }

    static CalendarDtos.EventRequest request(OffsetDateTime start, OffsetDateTime end) {
        return new CalendarDtos.EventRequest("제주 여행 1일차", "GROUP_PLAN", start, end, false, "제주공항", null);
    }

    static CalendarDtos.Item item(String source, long createdBy) {
        return new CalendarDtos.Item(source, 5L, "ETC", "일정", TEN, TEN.plusHours(1), false, null, null,
                createdBy, "김서연", false, null);
    }

    @Test
    void 만든_사람과_팀장만_고칠_수_있다고_표시해요_회의는_여기서_못_고쳐요() {
        when(repo.findBetween(TEAM, FROM, TO)).thenReturn(List.of(item("EVENT", MEMBER), item("MEETING", MEMBER)));

        assertThat(service.items(TEAM, MEMBER, FROM, TO)).extracting(CalendarDtos.Item::editable).containsExactly(true, false);
        assertThat(service.items(TEAM, LEADER, FROM, TO)).extracting(CalendarDtos.Item::editable).containsExactly(true, false);
        assertThat(service.items(TEAM, OTHER, FROM, TO)).extracting(CalendarDtos.Item::editable).containsExactly(false, false);
    }

    @Test
    void 기간이_거꾸로거나_100일을_넘으면_막아요() {
        assertThatThrownBy(() -> service.items(TEAM, MEMBER, TO, FROM))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.CALENDAR_BAD_RANGE);
        assertThatThrownBy(() -> service.items(TEAM, MEMBER, FROM, FROM.plusDays(101)))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.CALENDAR_BAD_RANGE);
    }

    @Test
    void 팀원은_일정을_만들_수_있어요() {
        service.create(TEAM, MEMBER, request(TEN, TEN.plusHours(5)), FROM, TO);
        verify(repo).insert(eq(TEAM), eq(MEMBER), any(), eq("GROUP_PLAN"));
    }

    @Test
    void 끝이_시작보다_앞이거나_60일을_넘으면_막아요() {
        assertThatThrownBy(() -> service.create(TEAM, MEMBER, request(TEN, TEN.minusMinutes(1)), FROM, TO))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.CALENDAR_BAD_TIME);
        assertThatThrownBy(() -> service.create(TEAM, MEMBER, request(TEN, TEN.plusDays(61)), FROM, TO))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.CALENDAR_BAD_TIME);
        verify(repo, never()).insert(anyLong(), anyLong(), any(), any());
    }

    @Test
    void 남이_만든_일정은_팀원이_못_고치고_팀장은_고쳐요() {
        when(repo.findOwner(TEAM, 5L)).thenReturn(Optional.of(new CalendarRepository.EventOwner(MEMBER, "v1")));

        assertThatThrownBy(() -> service.delete(TEAM, OTHER, 5L, null, FROM, TO))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.CALENDAR_EVENT_FORBIDDEN);
        service.update(TEAM, LEADER, 5L, request(TEN, TEN.plusHours(1)), FROM, TO);
        verify(repo).update(eq(TEAM), eq(5L), any(), eq("GROUP_PLAN"));
    }

    @Test
    void 보던_일정이_그_사이_바뀌었으면_고치지도_지우지도_않아요() {
        when(repo.findOwner(TEAM, 5L)).thenReturn(Optional.of(new CalendarRepository.EventOwner(MEMBER, "v2")));
        var old = new CalendarDtos.EventRequest("제목", null, TEN, TEN.plusHours(1), false, null, null, "v1");

        assertThatThrownBy(() -> service.update(TEAM, MEMBER, 5L, old, FROM, TO))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.CALENDAR_EVENT_CHANGED);
        assertThatThrownBy(() -> service.delete(TEAM, MEMBER, 5L, "v1", FROM, TO))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.CALENDAR_EVENT_CHANGED);
        verify(repo, never()).update(anyLong(), anyLong(), any(), any());
        verify(repo, never()).delete(anyLong(), anyLong());

        service.delete(TEAM, MEMBER, 5L, "v2", FROM, TO);
        verify(repo).delete(TEAM, 5L);
    }

    @Test
    void 다른_팀_일정은_못_찾아요() {
        when(repo.findOwner(TEAM, 9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(TEAM, LEADER, 9L, null, FROM, TO))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.CALENDAR_EVENT_NOT_FOUND);
    }
}

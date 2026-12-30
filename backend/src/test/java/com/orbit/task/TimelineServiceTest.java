package com.orbit.task;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;

class TimelineServiceTest {

    static final long TEAM = 1L;
    static final long LEADER = 10L;
    static final long MEMBER = 20L;

    TimelineRepository repo;
    TimelineService service;

    @BeforeEach
    void setUp() {
        repo = mock(TimelineRepository.class);
        TeamAccess access = mock(TeamAccess.class);
        TeamMember leader = member(LEADER, TeamMember.LEADER);
        TeamMember member = member(MEMBER, TeamMember.MEMBER);
        when(access.requireMember(TEAM, LEADER)).thenReturn(leader);
        when(access.requireMember(TEAM, MEMBER)).thenReturn(member);
        when(repo.taskExists(anyLong(), anyLong())).thenReturn(true);
        service = new TimelineService(repo, access);
    }

    static TeamMember member(long userId, String role) {
        TeamMember m = TeamMember.newMember(TEAM, userId);
        m.changeRole(role);
        return m;
    }

    static TimelineDtos.MilestoneRequest milestone(String start, String end) {
        return new TimelineDtos.MilestoneRequest("자료조사", LocalDate.parse(start), LocalDate.parse(end));
    }

    @Test
    void 팀원은_마일스톤과_선행_작업을_못_바꿔요() {
        assertThatThrownBy(() -> service.createMilestone(TEAM, MEMBER, milestone("2026-12-01", "2026-12-07")))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.TASK_MANAGER_ONLY);
        assertThatThrownBy(() -> service.addLink(TEAM, MEMBER, 5L, 6L))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.TASK_MANAGER_ONLY);
        verify(repo, never()).insertMilestone(anyLong(), anyLong(), any());
    }

    @Test
    void 마일스톤_끝이_시작보다_앞이면_막아요() {
        assertThatThrownBy(() -> service.createMilestone(TEAM, LEADER, milestone("2026-12-07", "2026-12-01")))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.TASK_BAD_DATES);
        service.createMilestone(TEAM, LEADER, milestone("2026-12-01", "2026-12-01"));
        verify(repo).insertMilestone(TEAM, LEADER, milestone("2026-12-01", "2026-12-01"));
    }

    @Test
    void 선행_작업이_돌고_돌면_막아요() {
        // 6 이 이미 5 뒤에 있는데(6 ← 5), 5 ← 6 을 넣으려 하면 6 에서 출발해 5 에 닿아요
        when(repo.reaches(6L, 5L)).thenReturn(true);
        assertThatThrownBy(() -> service.addLink(TEAM, LEADER, 5L, 6L))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.TIMELINE_LINK_CYCLE);
        assertThatThrownBy(() -> service.addLink(TEAM, LEADER, 5L, 5L))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.TIMELINE_LINK_CYCLE);
        verify(repo, never()).insertLink(anyLong(), anyLong(), anyLong());
    }

    @Test
    void 선행_작업을_이어요() {
        service.addLink(TEAM, LEADER, 7L, 5L);
        verify(repo).lockLinks(TEAM);
        verify(repo).insertLink(7L, 5L, LEADER);
    }

    @Test
    void 다른_팀_마일스톤에는_못_넣어요() {
        when(repo.milestoneExists(TEAM, 99L)).thenReturn(false);
        assertThatThrownBy(() -> service.setTaskMilestone(TEAM, LEADER, 5L, 99L))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.TIMELINE_MILESTONE_NOT_FOUND);
    }
}

package com.orbit.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamAccess;

/** 대시보드 규칙 확인 (DB 없이 돌아가요) */
class DashboardServiceTest {

    static final long TEAM = 1L, ME = 10L, OTHER = 11L;

    DashboardRepository repo;
    TeamAccess teamAccess;
    DashboardService service;

    @BeforeEach
    void setUp() {
        repo = mock(DashboardRepository.class);
        teamAccess = mock(TeamAccess.class);
        service = new DashboardService(repo, teamAccess);
        when(repo.findTeam(TEAM)).thenReturn(Optional.of(new DashboardDtos.TeamInfo(TEAM, "오르빗")));
    }

    @Test
    void 진행률은_팀_전체_나_팀원별로_완료_비율을_준다() {
        when(repo.countTeam(TEAM)).thenReturn(new int[] {8, 3});
        when(repo.countByMember(TEAM)).thenReturn(List.of(
                new DashboardDtos.MemberCount(ME, "나", 3, 1),
                new DashboardDtos.MemberCount(OTHER, "동료", 0, 0)));

        DashboardDtos.Progress progress = service.dashboard(TEAM, ME).progress();

        assertThat(progress.team()).isEqualTo(new DashboardDtos.Rate(8, 3, 38));
        assertThat(progress.mine()).isEqualTo(new DashboardDtos.Rate(3, 1, 33));
        assertThat(progress.members()).containsExactly(
                new DashboardDtos.MemberRate(ME, "나", true, 3, 1, 33),
                new DashboardDtos.MemberRate(OTHER, "동료", false, 0, 0, 0));
    }

    @Test
    void 카드가_없으면_진행률은_0() {
        when(repo.countTeam(TEAM)).thenReturn(new int[] {0, 0});
        when(repo.countByMember(TEAM)).thenReturn(List.of());

        DashboardDtos.Progress progress = service.dashboard(TEAM, ME).progress();

        assertThat(progress.team().percent()).isZero();
        assertThat(progress.mine()).isEqualTo(new DashboardDtos.Rate(0, 0, 0));
    }

    @Test
    void 마감_임박은_정해진_기간으로_찾고_내_할_일은_내_카드만_찾는다() {
        when(repo.countTeam(TEAM)).thenReturn(new int[] {0, 0});
        DashboardDtos.TaskItem late = new DashboardDtos.TaskItem(1L, 1, "늦음", "할 일", ME, "나",
                LocalDate.now().minusDays(2), -2);
        DashboardDtos.TaskItem noDue = new DashboardDtos.TaskItem(2L, 2, "언젠가", "할 일", ME, "나", null, null);
        when(repo.findDueSoon(TEAM, DashboardService.DUE_SOON_DAYS)).thenReturn(List.of(late));
        when(repo.findOpenAssignedTo(TEAM, ME)).thenReturn(List.of(late, noDue));

        DashboardDtos.Dashboard dashboard = service.dashboard(TEAM, ME);

        assertThat(dashboard.dueSoon()).containsExactly(late);
        assertThat(dashboard.myTasks()).containsExactly(late, noDue);
        assertThat(late.overdue()).isTrue();
        assertThat(noDue.overdue()).isFalse();
    }

    @Test
    void 팀원이_아니면_볼_수_없다() {
        doThrow(new BusinessException(ErrorCode.NOT_TEAM_MEMBER)).when(teamAccess).requireMember(TEAM, OTHER);

        assertThatThrownBy(() -> service.dashboard(TEAM, OTHER))
                .isInstanceOf(BusinessException.class);
        verify(repo, never()).countTeam(anyLong());
    }
}

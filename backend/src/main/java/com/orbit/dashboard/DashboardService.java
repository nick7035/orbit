package com.orbit.dashboard;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamAccess;

/** 대시보드: 진행률 + 마감 임박 할 일 + 내 할 일. 팀원만 볼 수 있어요 */
@Service
public class DashboardService {

    /** 오늘부터 며칠 안에 마감이면 "마감 임박"으로 보여 줄지 (마감 지난 카드는 항상 보여요) */
    public static final int DUE_SOON_DAYS = 7;

    private final DashboardRepository repository;
    private final TeamAccess teamAccess;

    public DashboardService(DashboardRepository repository, TeamAccess teamAccess) {
        this.repository = repository;
        this.teamAccess = teamAccess;
    }

    @Transactional(readOnly = true)
    public DashboardDtos.Dashboard dashboard(Long teamId, Long userId) {
        teamAccess.requireMember(teamId, userId);
        DashboardDtos.TeamInfo team = repository.findTeam(teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));

        int[] teamCount = repository.countTeam(teamId);
        List<DashboardDtos.MemberRate> members = repository.countByMember(teamId).stream()
                .map(m -> {
                    DashboardDtos.Rate rate = DashboardDtos.Rate.of(m.total(), m.done());
                    return new DashboardDtos.MemberRate(m.userId(), m.name(), m.userId().equals(userId),
                            rate.total(), rate.done(), rate.percent());
                })
                .toList();
        DashboardDtos.Rate mine = members.stream()
                .filter(DashboardDtos.MemberRate::me)
                .findFirst()
                .map(m -> DashboardDtos.Rate.of(m.total(), m.done()))
                .orElse(DashboardDtos.Rate.of(0, 0));

        DashboardDtos.Progress progress = new DashboardDtos.Progress(
                DashboardDtos.Rate.of(teamCount[0], teamCount[1]), mine, members);

        return new DashboardDtos.Dashboard(team, progress,
                repository.findDueSoon(teamId, DUE_SOON_DAYS),
                repository.findOpenAssignedTo(teamId, userId));
    }
}

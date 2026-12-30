package com.orbit.overview;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.dashboard.DashboardDtos;
import com.orbit.dashboard.DashboardService;

/**
 * 팀 현황 한 번에 (B 담당).
 * 진행률·마감 임박·내 할 일은 팀원이 만든 {@link DashboardService} 를 그대로 불러 쓰고 (팀원인지 확인도 거기서 해요),
 * 최근 파일·다가오는 일정·최종 마감·내 일 메모를 더해서 돌려줘요.
 */
@Service
public class OverviewService {

    /** 최근 파일 몇 개까지 */
    public static final int RECENT_FILE_LIMIT = 5;
    /** 오늘부터 며칠 안의 일정까지 */
    public static final int UPCOMING_DAYS = 30;
    /** 다가오는 일정 몇 개까지 */
    public static final int UPCOMING_LIMIT = 5;

    private final DashboardService dashboardService;
    private final OverviewRepository repository;

    public OverviewService(DashboardService dashboardService, OverviewRepository repository) {
        this.dashboardService = dashboardService;
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public OverviewDtos.Overview overview(Long teamId, Long userId) {
        // 팀원이 아니면 여기서 NOT_TEAM_MEMBER 예외가 나요
        DashboardDtos.Dashboard dashboard = dashboardService.dashboard(teamId, userId);

        OverviewDtos.TeamSummary team = repository.findTeam(teamId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));

        return new OverviewDtos.Overview(
                team,
                dashboard.progress(),
                dashboard.dueSoon(),
                dashboard.myTasks(),
                MyWorkMemo.of(myName(dashboard), dashboard.progress().mine(), dashboard.myTasks()),
                repository.findRecentFiles(teamId, RECENT_FILE_LIMIT),
                repository.findUpcoming(teamId, UPCOMING_DAYS, UPCOMING_LIMIT));
    }

    /** 팀원별 진행률 목록에서 "나"의 이름 */
    private static String myName(DashboardDtos.Dashboard dashboard) {
        return dashboard.progress().members().stream()
                .filter(DashboardDtos.MemberRate::me)
                .map(DashboardDtos.MemberRate::name)
                .findFirst()
                .orElse(null);
    }
}

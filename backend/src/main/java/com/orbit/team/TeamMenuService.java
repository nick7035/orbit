package com.orbit.team;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 팀 사이드바 메뉴: 순서·켜기는 팀장만(팀 전체에 적용), 숨기기는 각자 */
@Service
public class TeamMenuService {

    private final TeamMenuRepository menuRepository;
    private final TeamAccess teamAccess;

    public TeamMenuService(TeamMenuRepository menuRepository, TeamAccess teamAccess) {
        this.menuRepository = menuRepository;
        this.teamAccess = teamAccess;
    }

    @Transactional(readOnly = true)
    public TeamMenuDtos.Menus get(Long teamId, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        return view(teamId, userId, me.isLeader());
    }

    @Transactional
    public TeamMenuDtos.Menus update(Long teamId, Long userId, TeamMenuDtos.UpdateRequest req) {
        teamAccess.lockLeader(teamId, userId);
        String kind = menuRepository.findMenuKind(teamId);
        TeamMenus.validateKeys(req.menus().stream().map(m -> m == null ? null : m.key()).toList(), kind);
        menuRepository.saveTeamMenus(teamId, TeamMenus.normalize(req.menus(), kind));
        return view(teamId, userId, true);
    }

    @Transactional
    public TeamMenuDtos.Menus updateHidden(Long teamId, Long userId, List<String> hidden) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        TeamMenus.validateKeys(hidden, menuRepository.findMenuKind(teamId));
        menuRepository.saveHidden(teamId, userId, hidden);
        return view(teamId, userId, me.isLeader());
    }

    private TeamMenuDtos.Menus view(Long teamId, Long userId, boolean canEdit) {
        return new TeamMenuDtos.Menus(
                menuRepository.findTeamMenus(teamId), menuRepository.findHidden(teamId, userId), canEdit);
    }
}

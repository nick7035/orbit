package com.orbit.team;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamRepository.TeamBrief;

/**
 * 개인 공간: 한 사람에 하나뿐인, 나만 쓰는 팀. 커뮤니티 발사(따라 만들기)와 Orbit 의 "개인 공간 만들기"가 같이 써요.
 * 개인 공간을 만드는 곳은 여기 {@link #getOrCreate} 하나예요. 설계: docs/커뮤니티-따라만들기-설계.md 3-2 · 6-3
 */
@Service
public class PersonalSpaces {

    static final String NAME = "개인 공간";
    static final String TEMPLATE = "DEV";
    /** 개인 공간 메뉴 전부 ({@link TeamMenus#PERSONAL}: 팀 대화 · 회의 · 리포트 · 기여도는 없어요) */
    static final List<String> MENUS = TeamMenus.PERSONAL;

    private final TeamRepository teams;
    private final TeamService teamService;

    public PersonalSpaces(TeamRepository teams, TeamService teamService) {
        this.teams = teams;
        this.teamService = teamService;
    }

    /** 만든 개인 공간과, 이번에 새로 만들었는지 */
    public record Space(long teamId, String name, boolean created) {
    }

    /** 내 개인 공간 (없으면 빈 값). 읽기만 해요 */
    public Optional<TeamBrief> find(Long userId) {
        return teams.findPersonal(userId);
    }

    /**
     * 있으면 그대로, 없으면 만들어요. 같은 사람이 동시에 불러도 사람 잠금에서 한 줄로 서서 하나만 생겨요.
     * 잠금은 트랜잭션 맨 처음에 잡아야 해요 (발사는 이걸 부르기 전에 같은 잠금을 먼저 잡아요. 같은 트랜잭션이라 다시 잡아도 돼요)
     */
    @Transactional
    public Space getOrCreate(Long userId) {
        if (!teams.personalReady()) {
            throw new BusinessException(ErrorCode.COMMUNITY_NOT_READY, "개인 공간은 아직 준비 중이에요");
        }
        teams.lockPerson(userId);
        Optional<TeamBrief> mine = teams.findPersonal(userId);
        if (mine.isPresent()) {
            return new Space(mine.get().id(), mine.get().name(), false);
        }
        Long teamId = teamService.createPersonal(
                new TeamDto.CreateRequest(NAME, null, TEMPLATE, null, null, MENUS, null), userId);
        return new Space(teamId, NAME, true);
    }

    /** POST /api/teams/personal: 개인 공간 직접 만들기. 이미 있으면 그 팀이에요 */
    @Transactional
    public TeamDto.Detail getOrCreateDetail(Long userId) {
        return teamService.detail(getOrCreate(userId).teamId(), userId);
    }
}

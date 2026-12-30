package com.orbit.team;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** "이 사람이 이 팀에서 이걸 해도 되나?" 확인. 안 되면 예외를 던져요. */
@Component
@Transactional(readOnly = true)
public class TeamAccess {

    private final TeamJpaRepository teamRepository;
    private final TeamMemberRepository memberRepository;

    public TeamAccess(TeamJpaRepository teamRepository, TeamMemberRepository memberRepository) {
        this.teamRepository = teamRepository;
        this.memberRepository = memberRepository;
    }

    /** 팀원이어야 해요 */
    public TeamMember requireMember(Long teamId, Long userId) {
        requireTeam(teamId);
        return memberRepository.findByTeamIdAndUserId(teamId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_TEAM_MEMBER));
    }

    /** 팀원이어야 하고, 그 행을 잠가요. 쓰기 트랜잭션 안에서만 부르세요 */
    @Transactional
    public TeamMember lockMember(Long teamId, Long userId) {
        requireTeam(teamId);
        return memberRepository.findForUpdate(teamId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_TEAM_MEMBER));
    }

    /** 팀장 또는 관리자여야 해요 */
    public TeamMember requireManager(Long teamId, Long userId) {
        TeamMember me = requireMember(teamId, userId);
        if (!me.canManage()) {
            throw new BusinessException(ErrorCode.MANAGER_ONLY);
        }
        return me;
    }

    /** 팀장이어야 해요 */
    public TeamMember requireLeader(Long teamId, Long userId) {
        TeamMember me = requireMember(teamId, userId);
        if (!me.isLeader()) {
            throw new BusinessException(ErrorCode.LEADER_ONLY);
        }
        return me;
    }

    /**
     * 팀장이어야 하고, 내 팀원 행을 잠가요. 팀 설정을 바꾸는 쓰기 트랜잭션에서 맨 먼저 부르세요.
     * 팀장 넘기기도 팀원 행을 잠가서, 넘긴 뒤에는 옛 팀장의 늦은 요청이 통과하지 못해요
     */
    @Transactional
    public TeamMember lockLeader(Long teamId, Long userId) {
        TeamMember me = lockMember(teamId, userId);
        if (!me.isLeader()) {
            throw new BusinessException(ErrorCode.LEADER_ONLY);
        }
        return me;
    }

    /** 팀이 있어야 해요 */
    public void requireTeam(Long teamId) {
        if (!teamRepository.existsById(teamId)) {
            throw new BusinessException(ErrorCode.TEAM_NOT_FOUND);
        }
    }
}

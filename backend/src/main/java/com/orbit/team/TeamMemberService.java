package com.orbit.team;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamMemberDtos.MemberLogResponse;
import com.orbit.team.TeamMemberDtos.MemberResponse;
import com.orbit.team.TeamMemberDtos.MyTeamResponse;
import com.orbit.team.TeamMemberDtos.RemovedResponse;
import com.orbit.team.TeamMemberLog.Action;
import com.orbit.user.User;
import com.orbit.user.UserRepository;

@Service
@Transactional(readOnly = true)
public class TeamMemberService {

    private static final int LOG_LIMIT = 100;

    private final TeamAccess teamAccess;
    private final TeamJpaRepository teamRepository;
    private final TeamMemberRepository memberRepository;
    private final TeamMemberLogRepository logRepository;
    private final TeamTaskReleaser taskReleaser;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher events;
    private final TeamLookup teamLookup;
    /** 개인 공간 표시용 (없으면 모두 보통 팀) */
    private final TeamRepository teamRows;

    public TeamMemberService(TeamAccess teamAccess, TeamJpaRepository teamRepository,
                             TeamMemberRepository memberRepository, TeamMemberLogRepository logRepository,
                             TeamTaskReleaser taskReleaser, UserRepository userRepository,
                             ApplicationEventPublisher events, TeamLookup teamLookup) {
        this(teamAccess, teamRepository, memberRepository, logRepository, taskReleaser, userRepository, events,
                teamLookup, null);
    }

    @Autowired
    public TeamMemberService(TeamAccess teamAccess, TeamJpaRepository teamRepository,
                             TeamMemberRepository memberRepository, TeamMemberLogRepository logRepository,
                             TeamTaskReleaser taskReleaser, UserRepository userRepository,
                             ApplicationEventPublisher events, TeamLookup teamLookup, TeamRepository teamRows) {
        this.teamRows = teamRows;
        this.events = events;
        this.teamLookup = teamLookup;
        this.teamAccess = teamAccess;
        this.teamRepository = teamRepository;
        this.memberRepository = memberRepository;
        this.logRepository = logRepository;
        this.taskReleaser = taskReleaser;
        this.userRepository = userRepository;
    }

    // ── 보기 ──────────────────────────────────────────

    /** 내가 속한 팀 목록 + 각 팀에서 내 역할 */
    public List<MyTeamResponse> myTeams(Long userId) {
        List<TeamMember> memberships = memberRepository.findByUserIdOrderByJoinedAtAsc(userId);
        Map<Long, Team> teams = teamRepository.findAllById(memberships.stream().map(TeamMember::getTeamId).toList())
                .stream().collect(Collectors.toMap(Team::getId, Function.identity()));
        // 개인 공간은 내가 만든 팀 하나뿐이라 따로 한 번만 읽어요
        Long personalId = teamRows == null ? null
                : teamRows.findPersonal(userId).map(TeamRepository.TeamBrief::id).orElse(null);
        return memberships.stream()
                .filter(m -> teams.containsKey(m.getTeamId()))
                .map(m -> {
                    Team t = teams.get(m.getTeamId());
                    return new MyTeamResponse(t.getId(), t.getName(), t.getImageUrl(), m.getRole(), m.canManage(),
                            t.getSlug(), t.getId().equals(personalId));
                })
                .toList();
    }

    /** 팀원 목록 (팀원이면 누구나). 팀장 → 관리자 → 팀원, 같은 역할은 들어온 순 */
    public List<MemberResponse> members(Long teamId, Long userId) {
        teamAccess.requireMember(teamId, userId);
        List<TeamMember> members = memberRepository.findByTeamIdOrderByJoinedAtAsc(teamId);
        Map<Long, UserBrief> users = teamLookup.users(teamId, members.stream().map(TeamMember::getUserId).toList());
        return members.stream()
                .sorted((a, b) -> Integer.compare(rank(a.getRole()), rank(b.getRole())))
                .map(m -> {
                    UserBrief u = users.get(m.getUserId());
                    return new MemberResponse(m.getUserId(), nameOf(u), u == null ? null : u.avatarUrl(),
                            m.getRole(), m.getJoinedAt());
                })
                .toList();
    }

    /** 팀원 변동 기록 (최근 100개). 팀장·관리자만 */
    public List<MemberLogResponse> logs(Long teamId, Long userId) {
        teamAccess.requireManager(teamId, userId);
        List<TeamMemberLog> logs = logRepository.findByTeamIdOrderByCreatedAtDescIdDesc(teamId,
                PageRequest.of(0, LOG_LIMIT));
        // 나간 사람도 이 프로젝트에서 쓰던 이름으로 보여요
        Map<Long, UserBrief> users = teamLookup.users(teamId, logs.stream()
                .flatMap(l -> Stream.of(l.getTargetId(), l.getActorId()))
                .filter(Objects::nonNull).distinct().toList());
        return logs.stream()
                .map(l -> new MemberLogResponse(l.getId(), l.getAction(), nameOf(users.get(l.getTargetId())),
                        nameOf(users.get(l.getActorId())), l.getFromRole(), l.getToRole(), l.getCreatedAt()))
                .toList();
    }

    // ── 바꾸기 ────────────────────────────────────────

    /** 팀장이 팀원의 역할을 관리자 ↔ 팀원으로 바꿔요 */
    @Transactional
    public void changeRole(Long teamId, Long leaderId, Long targetUserId, String role) {
        if (!TeamMember.MANAGER.equals(role) && !TeamMember.MEMBER.equals(role)) {
            throw new BusinessException(ErrorCode.INVALID_ROLE);
        }
        if (leaderId.equals(targetUserId)) {
            throw new BusinessException(ErrorCode.CANNOT_CHANGE_OWN_ROLE);
        }
        TeamMember[] locked = lockInOrder(teamId, leaderId, targetUserId);
        TeamMember leader = locked[0];
        TeamMember target = locked[1];
        if (!leader.isLeader()) {
            throw new BusinessException(ErrorCode.LEADER_ONLY);
        }
        String before = target.getRole();
        if (before.equals(role)) {
            return;
        }
        target.changeRole(role);
        logRepository.save(TeamMemberLog.withRoles(teamId, Action.ROLE_CHANGED, targetUserId, leaderId, before, role));
    }

    /** 팀장 넘기기. 넘긴 사람은 관리자가 돼요. confirmName 이 넘겨받을 팀원 이름과 같아야 해요 */
    @Transactional
    public void transferLeader(Long teamId, Long leaderId, Long newLeaderId, String confirmName) {
        if (leaderId.equals(newLeaderId)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "이미 팀장이에요");
        }
        TeamMember[] locked = lockInOrder(teamId, leaderId, newLeaderId);
        TeamMember leader = locked[0];
        TeamMember next = locked[1];
        if (!leader.isLeader()) {
            throw new BusinessException(ErrorCode.LEADER_ONLY);
        }
        handOver(teamId, leader, next, confirmName);
        leader.changeRole(TeamMember.MANAGER);
    }

    /** 내보내기. 팀장은 팀장 외 누구나, 관리자는 일반 팀원만, 자기 자신은 안 돼요 */
    @Transactional
    public RemovedResponse kick(Long teamId, Long actorId, Long targetUserId) {
        if (actorId.equals(targetUserId)) {
            throw new BusinessException(ErrorCode.CANNOT_KICK, "자기 자신은 내보낼 수 없어요. 팀 나가기를 써 주세요");
        }
        TeamMember[] locked = lockInOrder(teamId, actorId, targetUserId);
        TeamMember actor = locked[0];
        TeamMember target = locked[1];
        if (!actor.canManage()) {
            throw new BusinessException(ErrorCode.MANAGER_ONLY);
        }
        if (!actor.canKick(target)) {
            throw new BusinessException(ErrorCode.CANNOT_KICK);
        }
        return remove(target, Action.KICKED, actorId);
    }

    /**
     * 스스로 나가기. 팀원·관리자는 바로 나가요.
     * 팀장은 관리자 중 한 명(newLeaderUserId)에게 팀장을 넘긴 뒤 나가요.
     */
    @Transactional
    public RemovedResponse leave(Long teamId, Long userId, Long newLeaderId, String confirmName) {
        // 넘겨받을 사람을 골랐으면 지금 내 역할과 상관없이 두 행을 다른 메서드와 같은 순서(user id 오름차순)로
        // 잠가요 (데드락 방지). 역할은 잠근 뒤에 확인해요 (그사이 팀장이 바뀌었을 수 있어요)
        TeamMember me;
        TeamMember next;
        if (newLeaderId != null && !newLeaderId.equals(userId)) {
            TeamMember[] locked = lockBoth(teamId, userId, newLeaderId);
            me = locked[0];
            next = locked[1];
            if (me == null) {
                throw new BusinessException(ErrorCode.NOT_TEAM_MEMBER);
            }
        } else {
            me = teamAccess.lockMember(teamId, userId);
            next = newLeaderId == null ? null : me;
        }
        if (me.isLeader()) {
            if (newLeaderId == null) {
                throw new BusinessException(memberRepository.existsByTeamIdAndRole(teamId, TeamMember.MANAGER)
                        ? ErrorCode.LEADER_CANNOT_LEAVE : ErrorCode.NO_MANAGER_TO_HAND_OVER);
            }
            if (next == null) {
                throw new BusinessException(ErrorCode.TEAM_MEMBER_NOT_FOUND);
            }
            if (!next.isManager()) {
                throw new BusinessException(ErrorCode.NEW_LEADER_MUST_BE_MANAGER);
            }
            handOver(teamId, me, next, confirmName);
        }
        return remove(me, Action.LEFT, userId);
    }

    /** 회원 탈퇴: 혼자 남은 팀에서 나가요. 넘겨받을 사람이 없어서 팀장이어도 그냥 나가요 */
    @Transactional
    public void leaveEmpty(Long teamId, Long userId) {
        TeamMember me = teamAccess.lockMember(teamId, userId);
        if (memberRepository.findByTeamIdOrderByJoinedAtAsc(teamId).size() > 1) {
            throw new BusinessException(ErrorCode.LEADER_CANNOT_LEAVE);
        }
        remove(me, Action.LEFT, userId);
    }

    // ── 내부 ──────────────────────────────────────────

    private void handOver(Long teamId, TeamMember leader, TeamMember next, String confirmName) {
        // 화면에 보이는 프로젝트 이름이나 계정 이름, 둘 중 하나와 같으면 돼요
        String projectName = nameOf(teamLookup.users(teamId, List.of(next.getUserId())).get(next.getUserId()));
        String accountName = userRepository.findById(next.getUserId()).map(User::displayName).orElse(null);
        String typed = confirmName == null ? null : confirmName.trim();
        if (typed == null || (!typed.equals(projectName) && !typed.equals(accountName))) {
            throw new BusinessException(ErrorCode.LEADER_CONFIRM_MISMATCH);
        }
        String before = next.getRole();
        next.changeRole(TeamMember.LEADER);
        logRepository.save(TeamMemberLog.withRoles(teamId, Action.LEADER_TRANSFERRED, next.getUserId(),
                leader.getUserId(), before, TeamMember.LEADER));
    }

    private RemovedResponse remove(TeamMember member, Action action, Long actorId) {
        Long teamId = member.getTeamId();
        Long userId = member.getUserId();
        memberRepository.delete(member);
        memberRepository.flush();
        int released = taskReleaser.release(teamId, userId);
        logRepository.save(TeamMemberLog.withRoles(teamId, action, userId, actorId, member.getRole(), null));
        events.publishEvent(new TeamMemberRemoved(teamId, userId));
        return new RemovedResponse(released);
    }

    /** 두 팀원 행을 user id 순서대로 잠가요 (서로 반대 순서로 잠가서 멈추는 일 방지). [첫째, 둘째] 순서로 돌려줘요 */
    private TeamMember[] lockInOrder(Long teamId, Long firstUserId, Long secondUserId) {
        TeamMember[] locked = lockBoth(teamId, firstUserId, secondUserId);
        if (locked[0] == null) {
            throw new BusinessException(ErrorCode.NOT_TEAM_MEMBER);
        }
        if (locked[1] == null) {
            throw new BusinessException(ErrorCode.TEAM_MEMBER_NOT_FOUND);
        }
        return locked;
    }

    /** 두 행을 user id 순으로 잠가요. 팀원이 아닌 쪽은 null */
    private TeamMember[] lockBoth(Long teamId, Long firstUserId, Long secondUserId) {
        teamAccess.requireTeam(teamId);
        boolean firstIsLower = firstUserId < secondUserId;
        Long lower = firstIsLower ? firstUserId : secondUserId;
        Long higher = firstIsLower ? secondUserId : firstUserId;
        TeamMember a = memberRepository.findForUpdate(teamId, lower).orElse(null);
        TeamMember b = memberRepository.findForUpdate(teamId, higher).orElse(null);
        TeamMember first = firstIsLower ? a : b;
        TeamMember second = firstIsLower ? b : a;
        return new TeamMember[] {first, second};
    }

    private static int rank(String role) {
        return switch (role) {
            case TeamMember.LEADER -> 0;
            case TeamMember.MANAGER -> 1;
            default -> 2;
        };
    }

    private static String nameOf(UserBrief user) {
        return user == null ? null : user.name();
    }
}

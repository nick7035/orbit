package com.orbit.invite;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.AfterCommit;
import com.orbit.common.auth.ActiveUsers;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.invite.InviteDtos.JoinPreviewResponse;
import com.orbit.invite.InviteDtos.JoinRequestCreatedResponse;
import com.orbit.invite.InviteDtos.Membership;
import com.orbit.invite.InviteDtos.JoinRequestResponse;
import com.orbit.team.Team;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;
import com.orbit.team.TeamMemberLog;
import com.orbit.user.avatar.UserAvatars;
import com.orbit.team.TeamMemberLogRepository;
import com.orbit.team.TeamMemberRepository;
import com.orbit.team.TeamRepository;
import com.orbit.team.TeamSlug;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;
import com.orbit.team.TeamJpaRepository;
import com.orbit.common.TeamLookup;
import com.orbit.user.User;
import com.orbit.user.UserRepository;

@Service
@Transactional(readOnly = true)
public class JoinRequestService {

    private static final Logger log = LoggerFactory.getLogger(JoinRequestService.class);

    private final TeamAccess teamAccess;
    private final TeamJpaRepository teamRepository;
    private final TeamMemberRepository memberRepository;
    private final TeamJoinRequestRepository joinRequestRepository;
    private final UserRepository userRepository;
    private final TeamMemberLogRepository logRepository;
    private final NotificationService notifications;
    private final TransactionTemplate newTransaction;
    private final TeamLookup teamLookup;
    /** 개인 공간인지 보는 데만 써요 (없으면 모두 보통 팀) */
    private final TeamRepository teamRows;
    /** 탈퇴와 겹치지 않게 회원 행을 잠가요 (없으면 보지 않아요) */
    private final ActiveUsers activeUsers;

    public JoinRequestService(TeamAccess teamAccess, TeamJpaRepository teamRepository,
                              TeamMemberRepository memberRepository, TeamJoinRequestRepository joinRequestRepository,
                              UserRepository userRepository, TeamMemberLogRepository logRepository,
                              NotificationService notifications, PlatformTransactionManager transactionManager,
                              TeamLookup teamLookup) {
        this(teamAccess, teamRepository, memberRepository, joinRequestRepository, userRepository, logRepository,
                notifications, transactionManager, teamLookup, null, null);
    }

    @Autowired
    public JoinRequestService(TeamAccess teamAccess, TeamJpaRepository teamRepository,
                              TeamMemberRepository memberRepository, TeamJoinRequestRepository joinRequestRepository,
                              UserRepository userRepository, TeamMemberLogRepository logRepository,
                              NotificationService notifications, PlatformTransactionManager transactionManager,
                              TeamLookup teamLookup, TeamRepository teamRows, ActiveUsers activeUsers) {
        this.activeUsers = activeUsers;
        this.teamRows = teamRows;
        this.teamLookup = teamLookup;
        this.teamAccess = teamAccess;
        this.teamRepository = teamRepository;
        this.memberRepository = memberRepository;
        this.joinRequestRepository = joinRequestRepository;
        this.userRepository = userRepository;
        this.logRepository = logRepository;
        this.notifications = notifications;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 가입 주소로 들어왔을 때 미리 보기 (로그인 안 해도 돼요). userId 는 로그인 안 했으면 null */
    public JoinPreviewResponse preview(String slug, Long userId) {
        Team team = findBySlug(slug);

        Membership membership = Membership.GUEST;
        if (userId != null) {
            if (memberRepository.existsByTeamIdAndUserId(team.getId(), userId)) {
                membership = Membership.MEMBER;
            } else if (joinRequestRepository.existsByTeamIdAndUserIdAndStatus(
                    team.getId(), userId, TeamJoinRequest.Status.PENDING)) {
                membership = Membership.PENDING;
            } else {
                membership = Membership.NONE;
            }
        }
        // 팀 id 는 이미 팀원인 사람에게만 알려줘요 ("팀으로 이동" 버튼용)
        Long teamId = membership == Membership.MEMBER ? team.getId() : null;
        return new JoinPreviewResponse(team.getName(), team.getImageUrl(), team.getIntro(),
                memberRepository.findByTeamIdOrderByJoinedAtAsc(team.getId()).size(), membership, teamId,
                teamRows != null && teamRows.isArchived(team.getId()));
    }

    /** 가입 신청. 팀장·관리자에게 알림이 가요 */
    @Transactional
    public JoinRequestCreatedResponse submit(String slug, Long userId) {
        Team team = findBySlug(slug);
        Long teamId = team.getId();
        // 회원 행 → 팀 행 순서 (QR 가입 · 탈퇴와 같게). 막 탈퇴한 사람의 신청이 남지 않아요
        if (activeUsers != null) {
            activeUsers.lock(userId);
        }
        if (teamRows != null && teamRows.lockArchived(teamId)) {
            throw new BusinessException(ErrorCode.TEAM_ARCHIVED_NO_JOIN);
        }

        User applicant = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        // 대기 중인 신청을 먼저, 팀원인지를 나중에 봐요. 승인은 "신청 수락"과 "팀원 추가"를 한 번에 커밋하니,
        // 이 순서면 승인이 어느 시점에 끝나도 둘 중 하나에 걸려요
        if (joinRequestRepository.existsByTeamIdAndUserIdAndStatus(teamId, userId, TeamJoinRequest.Status.PENDING)) {
            throw new BusinessException(ErrorCode.JOIN_REQUEST_ALREADY_PENDING);
        }
        if (memberRepository.existsByTeamIdAndUserId(teamId, userId)) {
            throw new BusinessException(ErrorCode.ALREADY_TEAM_MEMBER);
        }

        TeamJoinRequest request;
        try {
            request = joinRequestRepository.saveAndFlush(new TeamJoinRequest(teamId, userId, OffsetDateTime.now()));
        } catch (DataIntegrityViolationException e) {
            String state = e.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : null;
            if ("23505".equals(state)) {
                // 같은 사람이 동시에 두 번 누른 경우 (대기 중 신청은 한 사람당 하나)
                throw new BusinessException(ErrorCode.JOIN_REQUEST_ALREADY_PENDING);
            }
            if ("23503".equals(state)) {
                // 신청하는 사이 팀이 지워졌어요
                throw new BusinessException(ErrorCode.TEAM_NOT_FOUND);
            }
            throw e;
        }
        // 팀 가입 QR 로도 팀원이 돼요. 저장은 팀 행 잠금을 기다리므로, 기다리는 동안 QR 로 가입했으면 여기서 걸려요
        if (memberRepository.existsByTeamIdAndUserId(teamId, userId)) {
            throw new BusinessException(ErrorCode.ALREADY_TEAM_MEMBER);
        }

        List<Long> managers = memberRepository.findByTeamIdOrderByJoinedAtAsc(teamId).stream()
                .filter(TeamMember::canManage)
                .map(TeamMember::getUserId)
                .toList();
        notifyAfterCommit(Notice.of(NotificationType.TEAM, teamId, applicant.displayName() + "님이 가입을 신청했어요")
                .push("가입을 신청했어요")
                .body(team.getName())
                .link("/teams/" + teamId + "/settings?tab=requests")
                .from(userId), managers);
        return new JoinRequestCreatedResponse(request.getId(), team.getName());
    }

    /** 대기 중인 가입 신청 목록. 팀장·관리자만 */
    public List<JoinRequestResponse> pending(Long teamId, Long userId) {
        requireNotPersonal(teamId);
        teamAccess.requireManager(teamId, userId);
        List<TeamJoinRequest> requests = joinRequestRepository
                .findByTeamIdAndStatusOrderByCreatedAtAsc(teamId, TeamJoinRequest.Status.PENDING);
        Map<Long, User> users = userRepository.findAllById(requests.stream()
                        .map(TeamJoinRequest::getUserId).distinct().toList())
                .stream().collect(Collectors.toMap(User::getId, Function.identity()));
        // 신청자는 아직 팀원이 아니라 계정 이름, 초대한 사람은 이 프로젝트에서 보이는 이름이에요
        Map<Long, TeamLookup.UserBrief> inviters = teamLookup.users(teamId, requests.stream()
                .map(TeamJoinRequest::getInviterId).filter(Objects::nonNull).distinct().toList());
        return requests.stream().map(r -> {
            User u = users.get(r.getUserId());
            TeamLookup.UserBrief inviter = r.getInviterId() == null ? null : inviters.get(r.getInviterId());
            return new JoinRequestResponse(r.getId(), r.getUserId(),
                    u == null ? null : u.displayName(), u == null ? null : u.getEmail(),
                    u == null ? null : UserAvatars.shown(u.getAvatarUrl()),
                    inviter == null ? null : inviter.name(), r.getStatus(), r.getCreatedAt());
        }).toList();
    }

    /** 가입 신청 수락 → 팀원이 돼요. 팀장·관리자만 */
    @Transactional
    public void approve(Long teamId, Long requestId, Long reviewerId) {
        requireNotPersonal(teamId);
        // 회원 행(신청한 사람 · 나)부터 잠가요. 탈퇴가 신청을 지우는 중이면 끝난 뒤에 이어 가요
        Long applicant = joinRequestRepository.findApplicant(requestId, teamId).orElse(null);
        if (activeUsers != null && applicant != null) {
            activeUsers.lockRows(applicant, reviewerId);
        }
        lockReviewer(teamId, reviewerId);
        TeamJoinRequest request = find(teamId, requestId);
        if (activeUsers != null && activeUsers.withdrawn(request.getUserId())) {
            throw new BusinessException(ErrorCode.JOIN_REQUEST_NOT_FOUND, "탈퇴한 회원의 신청이라 수락할 수 없어요. 거절해 주세요");
        }
        request.approve(reviewerId, OffsetDateTime.now());
        // 팀 행을 먼저 잠그고 팀원인지 봐요. 같은 사람이 QR 로 막 들어오는 중이면 끝날 때까지 기다려요
        if (teamRows != null) {
            teamRows.lockTeam(teamId);
            if (teamRows.isArchived(teamId)) {
                throw new BusinessException(ErrorCode.TEAM_ARCHIVED_NO_JOIN);
            }
        }
        if (!memberRepository.existsByTeamIdAndUserId(teamId, request.getUserId())) {
            memberRepository.save(TeamMember.newMember(teamId, request.getUserId()));
            logRepository.save(TeamMemberLog.of(teamId, TeamMemberLog.Action.JOINED, request.getUserId(), reviewerId));
        }
        notifyAfterCommit(Notice.of(NotificationType.TEAM, teamId, "'" + teamName(teamId) + "' 팀 가입이 수락됐어요")
                .push("가입이 수락됐어요").hideSender()
                .link("/teams")
                .from(reviewerId), List.of(request.getUserId()));
    }

    /** 가입 신청 거절. 팀장·관리자만 */
    @Transactional
    public void reject(Long teamId, Long requestId, Long reviewerId) {
        requireNotPersonal(teamId);
        lockReviewer(teamId, reviewerId);
        TeamJoinRequest request = find(teamId, requestId);
        request.reject(reviewerId, OffsetDateTime.now());
        notifyAfterCommit(Notice.of(NotificationType.TEAM, teamId, "'" + teamName(teamId) + "' 팀 가입 신청이 거절됐어요")
                .push("가입 신청이 거절됐어요").hideSender()
                .from(reviewerId), List.of(request.getUserId()));
    }

    /** 검토자 행을 잠그고 권한을 확인해요 (처리하는 동안 강등·내보내기가 기다려요). 신청 행보다 먼저 잠가요 */
    private void lockReviewer(Long teamId, Long reviewerId) {
        if (!teamAccess.lockMember(teamId, reviewerId).canManage()) {
            throw new BusinessException(ErrorCode.MANAGER_ONLY);
        }
    }

    /** 가입 주소로 찾기. 개인 공간은 없는 팀과 같아요 (로그인 없이 열리는 주소라 400 이면 개인 공간이 있다는 게 드러나요) */
    private Team findBySlug(String slug) {
        Team team = teamRepository.findBySlug(TeamSlug.normalize(slug))
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));
        requireNotPersonal(team.getId());
        return team;
    }

    /** 개인 공간에는 참여 신청이 없어요 (없는 팀과 같은 404) */
    private void requireNotPersonal(Long teamId) {
        if (teamRows != null && teamRows.isPersonal(teamId)) {
            throw new BusinessException(ErrorCode.TEAM_NOT_FOUND);
        }
    }

    private String teamName(Long teamId) {
        return teamRepository.findById(teamId).map(Team::getName).orElse("");
    }

    /**
     * 신청·수락·거절이 저장된 뒤에 새 트랜잭션으로 알림을 보내요.
     * 알림이 실패해도 이미 저장한 일은 그대로 남아요.
     */
    private void notifyAfterCommit(Notice notice, List<Long> userIds) {
        AfterCommit.run(() -> {
            try {
                newTransaction.executeWithoutResult(status -> notifications.send(notice, userIds));
            } catch (RuntimeException e) {
                log.warn("가입 알림을 보내지 못했어요 (team {})", notice.teamId(), e);
            }
        });
    }

    private TeamJoinRequest find(Long teamId, Long requestId) {
        return joinRequestRepository.findForUpdate(requestId, teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.JOIN_REQUEST_NOT_FOUND));
    }
}

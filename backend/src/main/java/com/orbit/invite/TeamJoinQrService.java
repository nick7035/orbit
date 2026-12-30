package com.orbit.invite;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.AfterCommit;
import com.orbit.common.ClientAddress;
import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.invite.InviteDtos.Membership;
import com.orbit.invite.TeamJoinQrDtos.CreatedResponse;
import com.orbit.invite.TeamJoinQrDtos.JoinResponse;
import com.orbit.invite.TeamJoinQrDtos.JoinedMember;
import com.orbit.invite.TeamJoinQrDtos.PreviewResponse;
import com.orbit.invite.TeamJoinQrDtos.State;
import com.orbit.invite.TeamJoinQrRepository.Qr;
import com.orbit.invite.TeamJoinQrRepository.TeamState;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;
import com.orbit.user.avatar.UserAvatars;

/** 팀 가입 QR: 팀장 · 관리자가 10분짜리 QR 을 만들고, 찍은 사람은 수락 없이 바로 팀원이 돼요 */
@Service
public class TeamJoinQrService {

    static final Duration LIFETIME = Duration.ofMinutes(10);
    /** 끝난 지 이만큼 지나면 없는 QR 이에요 */
    private static final Duration KEEP = Duration.ofDays(1);
    private static final Duration JOINED_LOOKBACK = Duration.ofMinutes(30);
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final int CREATE_MAX = 20;
    private static final int JOIN_MAX = 20;
    private static final int ANON_PREVIEW_MAX = 60;

    private static final Logger log = LoggerFactory.getLogger(TeamJoinQrService.class);

    private final TeamJoinQrRepository repo;
    private final NotificationService notifications;
    private final TransactionTemplate newTransaction;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final SlidingWindow creates = new SlidingWindow(Duration.ofMinutes(10), 50_000);
    private final SlidingWindow joins = new SlidingWindow(Duration.ofMinutes(10), 50_000);
    private final SlidingWindow anonPreviews = new SlidingWindow(Duration.ofMinutes(1), 50_000);

    public TeamJoinQrService(TeamJoinQrRepository repo, NotificationService notifications,
                             PlatformTransactionManager transactionManager, Clock clock) {
        this.repo = repo;
        this.notifications = notifications;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    // ── 팀장 · 관리자 ────────────────────────────────

    @Transactional
    public CreatedResponse create(Long teamId, Long userId) {
        requireShared(teamId);
        // 회원 행 → 팀원 행 순서 (탈퇴와 서로 기다리다 멈추지 않게). 두 번 눌러도 팀원 행에서 차례대로 돼요
        lockMe(userId, userId);
        requireManage(repo.lockRole(teamId, userId));
        // last_log_id 를 읽기 전에 팀 행을 잠가요. 내보내기는 기록을 넣으며 팀 행 key share 를 커밋까지 쥐어서,
        // 아직 커밋 안 된 내보내기가 끝난 뒤에 마지막 번호를 읽어요 (안 그러면 QR 뒤에 커밋된 내보내기가 새요)
        TeamState team = repo.lockTeam(teamId).filter(t -> !t.personal())
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));
        if (team.archived()) {
            throw new BusinessException(ErrorCode.TEAM_ARCHIVED_NO_QR);
        }
        if (repo.isWorkspace(teamId)) {
            throw new BusinessException(ErrorCode.WORKSPACE_NO_QR);
        }
        limit(creates, String.valueOf(userId), CREATE_MAX);

        OffsetDateTime now = now();
        repo.deleteOld(teamId, userId, now.minus(KEEP));
        repo.revoke(teamId, userId, now);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repo.insert(teamId, userId, hash(token), repo.lastLogId(teamId), now, now.plus(LIFETIME));
        return new CreatedResponse(token, LIFETIME.toSeconds(), now);
    }

    @Transactional
    public void revoke(Long teamId, Long userId) {
        requireShared(teamId);
        requireManage(repo.role(teamId, userId));
        repo.revoke(teamId, userId, now());
    }

    @Transactional(readOnly = true)
    public List<JoinedMember> joined(Long teamId, Long userId, String since, String made) {
        requireShared(teamId);
        requireManage(repo.role(teamId, userId));
        OffsetDateTime from = parse(since);
        // 다른 기기나 탭에서 새로 만들면 앞의 QR 은 꺼져요. 띄워 둔 화면이 알 수 있게 알려 줘요
        if (made != null && !repo.madeAndOn(teamId, userId, parse(made))) {
            throw new BusinessException(ErrorCode.JOIN_QR_EXPIRED);
        }
        OffsetDateTime oldest = now().minus(JOINED_LOOKBACK);
        if (from.isBefore(oldest)) {
            from = oldest;
        }
        return repo.joinedSince(teamId, from).stream()
                .map(j -> new JoinedMember(j.userId(), j.name(), UserAvatars.shown(j.avatarUrl()), j.joinedAt()))
                .toList();
    }

    // ── 찍은 사람 ───────────────────────────────────

    /** 로그인 안 해도 돼요. userId 는 로그인 안 했으면 null */
    @Transactional(readOnly = true)
    public PreviewResponse preview(String token, Long userId, String address) {
        if (userId == null) {
            limit(anonPreviews, ClientAddress.key(address), ANON_PREVIEW_MAX);
        }
        Qr qr = find(token);
        TeamState team = repo.team(qr.teamId()).filter(t -> !t.personal())
                .orElseThrow(() -> new BusinessException(ErrorCode.JOIN_QR_NOT_FOUND));

        Membership membership = Membership.GUEST;
        boolean kicked = false;
        if (userId != null) {
            if (repo.role(qr.teamId(), userId) != null) {
                membership = Membership.MEMBER;
            } else {
                membership = repo.pendingRequest(qr.teamId(), userId) ? Membership.PENDING : Membership.NONE;
            }
            kicked = repo.kickedAfter(qr.teamId(), userId, qr.lastLogId());
        }
        boolean expired = !canInvite(repo.role(qr.teamId(), qr.createdBy())) || !alive(qr, now())
                || !open(team, repo.isWorkspace(qr.teamId())) || kicked;
        int count = repo.memberCount(qr.teamId());
        return new PreviewResponse(expired ? State.EXPIRED : State.ACTIVE,
                team.name(), team.imageUrl(), team.intro(), count,
                expired ? null : repo.memberName(qr.teamId(), qr.createdBy()),
                membership,
                membership == Membership.MEMBER ? qr.teamId() : null,
                expired && !team.archived() ? team.slug() : null);
    }

    /** QR 로 바로 가입. 잠금 순서: 회원 행 → 팀원 행 → QR 행 → 신청 행 → 팀 행. 바꾸지 마세요 */
    @Transactional
    public JoinResponse join(String token, Long userId) {
        limit(joins, String.valueOf(userId), JOIN_MAX);
        // 1. 회원 행부터 잠가요. 나중에 잠그면 탈퇴와 서로 기다리고, 안 보면 막 탈퇴한 사람이 팀원으로 남아요
        Qr found = find(token);
        lockMe(userId, found.createdBy());
        long teamId = found.teamId();
        // 2. 만든 사람의 지금 권한. 잠가 두면 가입하는 동안 강등 · 내보내기가 기다려요
        if (!canInvite(repo.lockRole(teamId, found.createdBy()))) {
            throw new BusinessException(ErrorCode.JOIN_QR_EXPIRED);
        }
        // 3. QR 행을 잠그고 다시 읽어요. "지금 끄기" 가 끝난 뒤에는 아무도 못 들어와요
        Qr qr = repo.lock(found.id()).filter(q -> alive(q, now()))
                .orElseThrow(() -> new BusinessException(ErrorCode.JOIN_QR_EXPIRED));
        // 4. 내 신청 행 (팀 행보다 먼저: 수락과 같은 순서)
        List<Long> requests = repo.lockPendingRequest(teamId, userId);
        // 5. 팀 행. 보관하기는 팀 행만 바꿔서 잠근 채로 봐야 해요
        TeamState team = repo.lockTeam(teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.JOIN_QR_EXPIRED));
        if (team.personal()) {
            throw new BusinessException(ErrorCode.TEAM_NOT_FOUND);
        }
        if (!open(team, repo.isWorkspace(teamId))) {
            throw new BusinessException(ErrorCode.JOIN_QR_EXPIRED);
        }
        OffsetDateTime now = now();
        // 6. 이미 팀원이면 신청만 정리해요. 내 팀원 행은 잠그지 않아요 (팀 행 뒤에 잠그면 내보내기와 서로 기다려요)
        if (repo.role(teamId, userId) != null) {
            requests.forEach(id -> repo.approveRequest(id, qr.createdBy(), now));
            return new JoinResponse(teamId, team.name(), true);
        }
        // 7. 내보내졌는지는 반드시 5 · 6 뒤에 봐요. 먼저 보면 그 직후에 내보내진 사람이 새어 들어와요
        if (repo.kickedAfter(teamId, userId, qr.lastLogId())) {
            throw new BusinessException(ErrorCode.JOIN_QR_EXPIRED);
        }
        // 8. 팀원과 기록
        repo.insertMember(teamId, userId);
        repo.insertJoinedLog(teamId, userId, qr.createdBy(), now);
        // 9. 4번 뒤에 새로 들어온 신청도 있을 수 있어서 다시 찾아요
        repo.lockPendingRequestSkipLocked(teamId, userId)
                .forEach(id -> repo.approveRequest(id, qr.createdBy(), now));
        // 10. 알림. 보낸 사람은 가입한 사람이에요 (만든 사람을 넣으면 QR 을 띄운 사람이 알림을 못 받아요)
        Notice notice = Notice.of(NotificationType.TEAM, teamId, repo.memberName(teamId, userId) + "님이 QR 로 들어왔어요")
                .push("QR 로 들어왔어요")
                .body(team.name())
                .link("/teams/" + teamId + "/settings?tab=members")
                .from(userId);
        notifyAfterCommit(notice, repo.managers(teamId));
        return new JoinResponse(teamId, team.name(), false);
    }

    // ── 판단: 미리 보기와 가입이 같이 써요 ───────────────

    /** 만든 사람이 지금도 팀장 · 관리자인지 (팀원이 아니면 role 이 null) */
    private static boolean canInvite(String role) {
        return "LEADER".equals(role) || "MANAGER".equals(role);
    }

    /** 끄지 않았고 시간이 남았는지. 정확히 10분이 되면 끝이에요 */
    private static boolean alive(Qr qr, OffsetDateTime now) {
        return qr.revokedAt() == null && now.isBefore(qr.expiresAt());
    }

    /** QR 로 들어올 수 있는 팀인지 (보관 · 외주 작업공간은 안 돼요) */
    private static boolean open(TeamState team, boolean workspace) {
        return !team.archived() && !workspace;
    }

    private static OffsetDateTime parse(String at) {
        try {
            return OffsetDateTime.parse(at);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    // ── 도우미 ──────────────────────────────────────

    private Qr find(String token) {
        if (token == null || !TOKEN.matcher(token).matches()) {
            throw new BusinessException(ErrorCode.JOIN_QR_NOT_FOUND);
        }
        return repo.find(hash(token), now().minus(KEEP))
                .orElseThrow(() -> new BusinessException(ErrorCode.JOIN_QR_NOT_FOUND));
    }

    private void lockMe(long userId, long other) {
        repo.lockUsers(userId, other);
        if (repo.withdrawn(userId)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }

    /** 개인 공간과 없는 팀은 같은 404 */
    private TeamState requireShared(long teamId) {
        return repo.team(teamId).filter(t -> !t.personal())
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));
    }

    private static void requireManage(String role) {
        if (role == null) {
            throw new BusinessException(ErrorCode.NOT_TEAM_MEMBER);
        }
        if (!canInvite(role)) {
            throw new BusinessException(ErrorCode.MANAGER_ONLY);
        }
    }

    private static void limit(SlidingWindow window, String key, int max) {
        if (!window.tryAcquire(key, max)) {
            throw new BusinessException(ErrorCode.JOIN_QR_RATE_LIMITED);
        }
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 저장이 끝난 뒤 새 트랜잭션으로 보내요. 알림이 실패해도 가입은 남아요 */
    private void notifyAfterCommit(Notice notice, List<Long> userIds) {
        AfterCommit.run(() -> {
            try {
                newTransaction.executeWithoutResult(status -> notifications.send(notice, userIds));
            } catch (RuntimeException e) {
                log.warn("QR 가입 알림을 보내지 못했어요 (team {})", notice.teamId(), e);
            }
        });
    }
}

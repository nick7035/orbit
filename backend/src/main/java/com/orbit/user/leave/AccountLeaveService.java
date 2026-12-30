package com.orbit.user.leave;

import java.text.NumberFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.SlidingWindow;
import com.orbit.common.StorableText;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.github.GitHubAccountRepository;
import com.orbit.github.GitHubAccountService;
import com.orbit.market.contract.WithdrawalRepository;
import com.orbit.market.contract.WithdrawalService;
import com.orbit.team.TeamMemberService;
import com.orbit.team.TeamService;
import com.orbit.user.User;
import com.orbit.user.UserRepository;
import com.orbit.user.UserService;
import com.orbit.user.avatar.UserAvatarRepository;
import com.orbit.user.leave.AccountLeaveDtos.BlockKind;
import com.orbit.user.leave.AccountLeaveDtos.Blocker;
import com.orbit.user.leave.AccountLeaveDtos.Check;
import com.orbit.user.leave.AccountLeaveDtos.Reason;
import com.orbit.user.leave.AccountLeaveDtos.Request;
import com.orbit.user.leave.AccountLeaveRepository.LiveContract;
import com.orbit.user.leave.AccountLeaveRepository.MyTeam;

/**
 * 회원 탈퇴 (내 정보).
 *
 * <p>외주 거래와 팀에 쓴 글이 회원을 가리켜서 회원 행은 지우지 않고, 바로 익명으로 바꿔요 (되돌릴 수 없어요).
 * 돈이 걸린 외주 · 출금하지 않은 수익금 · 다른 팀원이 있는 팀의 팀장 자리가 남아 있으면 탈퇴할 수 없어요.
 */
@Service
public class AccountLeaveService {

    private static final Logger log = LoggerFactory.getLogger(AccountLeaveService.class);

    public static final String CONFIRM = "탈퇴합니다";
    static final String LEFT_NAME = "탈퇴한 회원";
    private static final int MAX_TRIES = 5;

    private final AccountLeaveRepository repo;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final UserTokens tokens;
    private final WithdrawalService earnings;
    private final WithdrawalRepository withdrawals;
    private final TeamService teams;
    private final TeamMemberService members;
    private final GitHubAccountRepository oauthAccounts;
    private final GitHubAccountService github;
    private final UserAvatarRepository avatars;
    private final StorageService storage;
    private final TransactionTemplate tx;
    private final SlidingWindow tries = new SlidingWindow(Duration.ofMinutes(10));

    public AccountLeaveService(AccountLeaveRepository repo, UserRepository users, PasswordEncoder passwordEncoder,
                               UserTokens tokens, WithdrawalService earnings, WithdrawalRepository withdrawals,
                               TeamService teams, TeamMemberService members, GitHubAccountRepository oauthAccounts,
                               GitHubAccountService github, UserAvatarRepository avatars, StorageService storage,
                               TransactionTemplate tx) {
        this.repo = repo;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.earnings = earnings;
        this.withdrawals = withdrawals;
        this.teams = teams;
        this.members = members;
        this.oauthAccounts = oauthAccounts;
        this.github = github;
        this.avatars = avatars;
        this.storage = storage;
        this.tx = tx;
    }

    /** 탈퇴할 수 있는지, 막는 것이 있으면 무엇인지 */
    @Transactional(readOnly = true)
    public Check check(long userId) {
        requireReady();
        return check(findUser(userId), repo.teams(userId));
    }

    /**
     * 탈퇴. 비밀번호 확인(BCrypt)은 DB 연결을 잡지 않게 트랜잭션 밖에서 하고, 막는 것이 있는지는 회원 행을 잠근 뒤 다시 봐요.
     * 이미 열린 트랜잭션 안에서 부르지 마세요.
     */
    public void leave(long userId, Request request) {
        requireReady();
        String detail = request.detail() == null || request.detail().isBlank() ? null : request.detail().strip();
        if (request.reason() == Reason.OTHER && detail == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "기타를 고르면 사유를 적어 주세요");
        }
        if (detail != null && !StorableText.ok(detail)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "사유에 저장할 수 없는 글자가 있어요");
        }
        if (!tries.tryAcquire(Long.toString(userId), MAX_TRIES)) {
            throw new BusinessException(ErrorCode.ACCOUNT_LEAVE_RATE_LIMITED);
        }
        // 비밀번호를 읽기 전에 버전을 읽어요. 확인하는 사이 비밀번호가 바뀌면 탈퇴하지 않아요
        int before = tokens.currentVersion(userId);
        requireOwner(findUser(userId), request);

        tx.executeWithoutResult(status -> leaveLocked(userId, before, request.reason(), detail, request.deletedTeamIds()));
    }

    /** 탈퇴를 막는 것이 수익금뿐일 때 남은 금액을 등록한 계좌로 모두 출금해요. 최소 출금액보다 적어도 돼요 */
    @Transactional
    public Check withdrawAll(long userId) {
        requireReady();
        tokens.lockVersion(userId);
        User user = findUser(userId);
        List<MyTeam> mine = repo.teams(userId);
        if (check(user, mine).blockers().stream().noneMatch(Blocker::withdrawAll)) {
            throw new BusinessException(ErrorCode.WITHDRAW_INVALID, "지금은 여기서 출금할 수 없어요. 다시 확인해 주세요");
        }
        earnings.withdrawAllForLeave(userId);
        return check(user, mine);
    }

    private void leaveLocked(long userId, int before, Reason reason, String detail, List<Long> confirmed) {
        if (tokens.lockVersion(userId) != before) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        repo.lockProfiles(userId);
        withdrawals.lockUser(userId);
        User user = findUser(userId);
        List<MyTeam> mine = repo.teams(userId);
        Check check = check(user, mine);
        if (!check.blockers().isEmpty()) {
            throw new BusinessException(ErrorCode.ACCOUNT_LEAVE_BLOCKED, check.blockers().getFirst().message());
        }

        // 탈퇴 창을 열어 둔 사이 혼자인 팀이 늘었으면 (새로 만들었거나 다른 팀원이 나갔거나) 지우기 전에 다시 보여 줘요
        if (confirmed != null && !confirmed.containsAll(check.deletedTeamIds())) {
            throw new BusinessException(ErrorCode.ACCOUNT_LEAVE_BLOCKED,
                    "같이 지워지는 팀이 바뀌었어요. 다시 확인해 주세요");
        }

        // 이름을 지우기 전에 나가야 "○○님이 나갔어요" 알림에 이름이 제대로 나와요
        for (MyTeam team : mine) {
            leaveTeam(team, userId);
        }
        repo.closeMarket(userId);

        String githubToken = oauthAccounts.find(userId).map(GitHubAccountRepository.Account::tokenEnc).orElse(null);
        oauthAccounts.deleteAllLinks(userId);
        List<String> pictures = new ArrayList<>(avatars.deleteOf(userId));
        pictures.addAll(repo.deleteTeamProfiles(userId));
        repo.deletePersonal(userId, user.getEmail());
        repo.anonymize(userId, UserService.leftEmail(userId), LEFT_NAME);
        repo.insert(userId, reason, detail);
        OptionalInt version = tokens.bumpVersion(userId);

        AfterCommit.run(() -> {
            version.ifPresent(v -> tokens.notifyRevoked(userId, v)); // 모든 기기에서 로그아웃
            pictures.forEach(storage::deleteQuietly);
            if (githubToken != null) {
                Thread.ofVirtual().name("leave-github").start(() -> revokeGitHub(githubToken));
            }
        });
    }

    private void leaveTeam(MyTeam team, long userId) {
        if (!team.alone()) {
            members.leave(team.id(), userId, null, null);
        } else if (team.contracted()) {
            repo.closeTeam(team.id());
            members.leaveEmpty(team.id(), userId);
        } else {
            teams.deleteAlone(team.id(), userId);
        }
    }

    private void revokeGitHub(String tokenEnc) {
        try {
            github.revokeStored(tokenEnc);
        } catch (RuntimeException e) {
            log.warn("탈퇴한 회원의 GitHub 권한을 지우지 못했어요: {}", e.getMessage());
        }
    }

    // ── 확인 ──────────────────────────────────────────

    private Check check(User user, List<MyTeam> mine) {
        long userId = user.getId();
        List<Blocker> blockers = new ArrayList<>();
        for (LiveContract c : repo.liveContracts(userId)) {
            blockers.add(blocker(c));
        }
        for (MyTeam team : mine) {
            if (team.leader() && !team.alone()) {
                blockers.add(new Blocker(BlockKind.TEAM_LEADER, team.name(),
                        "'" + team.name() + "' 팀의 팀장이에요. 다른 팀원에게 팀장을 넘기거나 팀을 정리해 주세요",
                        "/teams/" + team.id() + "/settings?tab=members"));
            }
        }
        earningsBlocker(userId, blockers.isEmpty()).ifPresent(blockers::add);
        List<MyTeam> deleted = mine.stream().filter(MyTeam::alone).filter(t -> !t.contracted()).toList();
        return new Check(blockers, user.getPasswordHash() != null,
                deleted.stream().map(MyTeam::name).toList(), deleted.stream().map(MyTeam::id).toList());
    }

    /** @param last 다른 막는 것이 없는지. 남은 것이 수익금뿐일 때만 탈퇴 창에서 최소 출금액과 상관없이 출금할 수 있어요 */
    private Optional<Blocker> earningsBlocker(long userId, boolean last) {
        WithdrawalService.EarningsView money = earnings.earnings(userId);
        String link = "/studio/earnings";
        if (money.availableAmount() <= 0) {
            return repo.withdrawalInProgress(userId)
                    ? Optional.of(new Blocker(BlockKind.EARNINGS, "처리 중인 출금",
                            "처리 중인 출금이 있어요. 지급이 끝난 뒤에 탈퇴할 수 있어요", link))
                    : Optional.empty();
        }
        String title = "출금하지 않은 수익금 " + won(money.availableAmount());
        WithdrawalService.AccountView account = money.account();
        String how;
        if (account == null) {
            how = "먼저 출금 계좌를 등록해 주세요. 등록하면 금액이 적어도 여기서 전액 출금할 수 있어요";
        } else if (last) {
            how = account.bank() + " " + account.accountNo() + " 계좌로 전액 출금한 뒤 탈퇴할 수 있어요";
        } else {
            how = "다른 항목을 먼저 정리하면 여기서 전액 출금할 수 있어요";
        }
        return Optional.of(new Blocker(BlockKind.EARNINGS, title, title + "이 있어요. " + how, link,
                account != null && last));
    }

    private static Blocker blocker(LiveContract c) {
        String name = "'" + c.title() + "' 외주";
        String link = "/contracts/" + c.id();
        return switch (c.status()) {
            case "PENDING_PAYMENT" -> new Blocker(BlockKind.PAYMENT_WAITING, c.title(),
                    c.client() ? name + "의 입금(결제)을 기다리고 있어요. 결제하고 끝내거나 취소한 뒤에 탈퇴할 수 있어요"
                            : name + "의 의뢰인 입금(결제)을 기다리고 있어요. 외주가 끝나거나 취소된 뒤에 탈퇴할 수 있어요",
                    link);
            case "COMPLETED" -> new Blocker(BlockKind.PAYMENT_WAITING, c.title(),
                    name + "에 아직 정리되지 않은 금액이 있어요. 모두 주고받은 뒤에 탈퇴할 수 있어요", link);
            case "DISPUTED" -> new Blocker(BlockKind.CONTRACT_LIVE, c.title(),
                    name + "를 관리자가 확인하고 있어요. 해결된 뒤에 탈퇴할 수 있어요", link);
            default -> new Blocker(BlockKind.CONTRACT_LIVE, c.title(),
                    name + "가 진행 중이에요. 외주가 끝나거나 취소된 뒤에 탈퇴할 수 있어요", link);
        };
    }

    private void requireOwner(User user, Request request) {
        if (user.getPasswordHash() == null) {
            if (request.confirm() == null || !CONFIRM.equals(request.confirm().strip())) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "'" + CONFIRM + "'를 그대로 입력해 주세요");
            }
        } else if (request.password() == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.WRONG_PASSWORD, "비밀번호가 맞지 않아요");
        }
    }

    /** 표가 없거나 로그인을 끊을 수 없는 예전 DB 에서는 시작하지 않아요 */
    private void requireReady() {
        if (!repo.ready() || !tokens.ready()) {
            throw new BusinessException(ErrorCode.ACCOUNT_LEAVE_NOT_READY);
        }
    }

    private User findUser(long userId) {
        return users.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }

    private static String won(long amount) {
        return NumberFormat.getNumberInstance(Locale.KOREA).format(amount) + "원";
    }
}

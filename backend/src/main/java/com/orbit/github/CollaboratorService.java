package com.orbit.github;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 팀원을 팀 저장소의 협업자(collaborator)로 맞춰요.
 *
 * <p>저장소를 연결한 사람(팀장·관리자) 계정으로 초대하고, 초대받은 팀원 계정으로 바로 수락해요.
 * 그래서 팀원은 GitHub 메일을 기다리지 않고 자기 이름으로 커밋할 수 있어요.
 * 조직(Organization) 저장소는 조직 설정에 따라 초대가 막혀 있을 수 있어요. 그때는 GitHub 에서 직접 초대해야 해요.
 */
@Service
public class CollaboratorService {

    /** OK: 올릴 수 있음 / INVITED: 초대 보냄 / NOT_CONNECTED: GitHub 미연결 / NEED_INVITER: 초대할 계정 없음 / FAILED */
    public record MemberStatus(long userId, String name, String login, String state, String message) {
    }

    private static final Logger log = LoggerFactory.getLogger(CollaboratorService.class);

    private final TeamRepoRepository repos;
    private final GitHubAccountRepository accountRepo;
    private final GitHubAccountService accounts;
    private final GitHubClient github;
    private final TeamLookup teams;

    public CollaboratorService(TeamRepoRepository repos, GitHubAccountRepository accountRepo,
                               GitHubAccountService accounts, GitHubClient github, TeamLookup teams) {
        this.repos = repos;
        this.accountRepo = accountRepo;
        this.accounts = accounts;
        this.github = github;
        this.teams = teams;
    }

    /** 팀원별 협업자 상태 (팀원 누구나 볼 수 있어요) */
    public List<MemberStatus> list(long teamId, long repoId, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        List<TeamLookup.UserBrief> members = teams.members(teamId);
        Map<Long, GitHubAccountRepository.Account> acc = accountRepo.findAll(members.stream().map(TeamLookup.UserBrief::id).toList())
                .stream().collect(Collectors.toMap(GitHubAccountRepository.Account::userId, Function.identity()));
        String inviter = inviterToken(repo, userId);
        List<String> pending = List.of();
        if (inviter != null) {
            try {
                pending = github.pendingInvitees(inviter, repo.fullName());
            } catch (GitHubException e) {
                log.debug("초대 목록을 못 읽었어요 ({}): {}", repo.fullName(), e.getMessage());
            }
        }
        List<MemberStatus> out = new ArrayList<>();
        for (TeamLookup.UserBrief m : members) {
            GitHubAccountRepository.Account a = acc.get(m.id());
            if (a == null) {
                out.add(new MemberStatus(m.id(), m.name(), null, "NOT_CONNECTED", "GitHub 계정을 아직 연결하지 않았어요"));
                continue;
            }
            out.add(check(repo, m, a.login(), inviter, pending));
        }
        return out;
    }

    /** 한 사람(targetUserId) 또는 모두(null)를 협업자로 맞춰요. 팀장·관리자만, 자기 자신은 누구나 */
    public List<MemberStatus> sync(long teamId, long repoId, Long targetUserId, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        boolean self = targetUserId != null && targetUserId == userId;
        if (!self && !isManager(teamId, userId)) {
            throw new BusinessException(ErrorCode.MANAGER_ONLY);
        }
        List<MemberStatus> out = new ArrayList<>();
        for (TeamLookup.UserBrief m : teams.members(teamId)) {
            if (targetUserId == null || m.id() == targetUserId) {
                out.add(syncMember(repo, m, userId));
            }
        }
        return out;
    }

    // ── 자동으로 맞추기 ────────────────────────────────────────

    /** 팀원이 GitHub 을 연결하면, 그 사람이 속한 팀의 모든 저장소에 맞춰요 (응답을 기다리지 않게 따로 돌려요) */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onConnected(GitHubAccountService.Connected e) {
        Thread.ofVirtual().name("github-collab-" + e.userId()).start(() -> {
            for (TeamRepoRepository.TeamRepo repo : repos.listForUser(e.userId())) {
                TeamLookup.UserBrief me = brief(repo.teamId(), e.userId());
                if (me != null) {
                    MemberStatus s = syncMember(repo, me, e.userId());
                    log.info("GitHub 협업자 맞추기 {} → {}: {}", s.login(), repo.fullName(), s.state());
                }
            }
        });
    }

    /** 저장소를 새로 연결하면 팀원 모두를 맞춰요 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRepoConnected(RepoService.RepoConnected e) {
        Thread.ofVirtual().name("github-collab-repo-" + e.repoId()).start(() -> repos.find(e.teamId(), e.repoId())
                .ifPresent(repo -> teams.members(e.teamId()).forEach(m -> syncMember(repo, m, repo.connectedBy() == null ? m.id() : repo.connectedBy()))));
    }

    // ── 내부 ──────────────────────────────────────────────────

    private MemberStatus syncMember(TeamRepoRepository.TeamRepo repo, TeamLookup.UserBrief m, long actorUserId) {
        GitHubAccountRepository.Account a = accountRepo.find(m.id()).orElse(null);
        String own = a == null ? null : accounts.tokenOrNull(m.id());
        if (a == null || own == null) {
            return new MemberStatus(m.id(), m.name(), a == null ? null : a.login(), "NOT_CONNECTED", "GitHub 계정을 아직 연결하지 않았어요");
        }
        String full = repo.fullName();
        try {
            GitHubClient.RepoInfo mine = github.repo(own, full);
            if (mine != null && mine.push()) {
                return new MemberStatus(m.id(), m.name(), a.login(), "OK", "올릴 수 있어요");
            }
            String inviter = inviterToken(repo, actorUserId);
            if (inviter == null) {
                return new MemberStatus(m.id(), m.name(), a.login(), "NEED_INVITER",
                        "저장소를 연결한 팀장·관리자가 GitHub 계정을 연결해야 초대할 수 있어요");
            }
            github.addCollaborator(inviter, full, a.login());
            github.acceptInvitation(own, full); // 초대받은 사람 계정으로 바로 수락해요
            GitHubClient.RepoInfo after = github.repo(own, full);
            if (after != null && after.push()) {
                return new MemberStatus(m.id(), m.name(), a.login(), "OK", "협업자로 들어갔어요");
            }
            return new MemberStatus(m.id(), m.name(), a.login(), "INVITED", "초대를 보냈어요. GitHub 알림에서 수락해 주세요");
        } catch (GitHubException e) {
            log.warn("협업자 맞추기 실패 ({} → {}): {}", a.login(), full, e.getMessage());
            String msg = e.status() == 403 || e.status() == 404 || e.status() == 422
                    ? "초대하지 못했어요. 저장소를 연결한 계정에 관리자 권한이 없거나, 조직 저장소라 외부 협업자 초대가 막혀 있어요. GitHub 저장소 설정에서 직접 초대해 주세요"
                    : e.getMessage();
            return new MemberStatus(m.id(), m.name(), a.login(), "FAILED", msg);
        }
    }

    private MemberStatus check(TeamRepoRepository.TeamRepo repo, TeamLookup.UserBrief m, String login,
                               String inviter, List<String> pending) {
        if (login == null) {
            return new MemberStatus(m.id(), m.name(), null, "NOT_CONNECTED", "GitHub 계정을 아직 연결하지 않았어요");
        }
        try {
            if (inviter != null) {
                String perm = github.permissionOf(inviter, repo.fullName(), login);
                if (List.of("admin", "maintain", "write").contains(perm)) {
                    return new MemberStatus(m.id(), m.name(), login, "OK", "올릴 수 있어요");
                }
            } else {
                String own = accounts.tokenOrNull(m.id());
                GitHubClient.RepoInfo info = own == null ? null : github.repo(own, repo.fullName());
                if (info != null && info.push()) {
                    return new MemberStatus(m.id(), m.name(), login, "OK", "올릴 수 있어요");
                }
            }
            if (pending.contains(login.toLowerCase())) {
                return new MemberStatus(m.id(), m.name(), login, "INVITED", "초대를 보냈어요. 아직 수락하지 않았어요");
            }
            return new MemberStatus(m.id(), m.name(), login, "NONE", "아직 협업자가 아니에요");
        } catch (GitHubException e) {
            return new MemberStatus(m.id(), m.name(), login, "FAILED", e.getMessage());
        }
    }

    /** 초대에 쓸 토큰: 저장소를 연결한 사람(지금도 팀장·관리자일 때) → 없으면 지금 부른 사람(팀장·관리자일 때) */
    private String inviterToken(TeamRepoRepository.TeamRepo repo, long actorUserId) {
        if (repo.connectedBy() != null && isManager(repo.teamId(), repo.connectedBy())) {
            String t = accounts.tokenOrNull(repo.connectedBy());
            if (t != null) {
                return t;
            }
        }
        return isManager(repo.teamId(), actorUserId) ? accounts.tokenOrNull(actorUserId) : null;
    }

    private boolean isManager(long teamId, long userId) {
        return teams.canManage(teamId, userId);
    }

    private TeamRepoRepository.TeamRepo require(long teamId, long repoId, long userId) {
        teams.requireMember(teamId, userId);
        return repos.find(teamId, repoId).orElseThrow(() -> new BusinessException(ErrorCode.REPO_NOT_FOUND));
    }

    private TeamLookup.UserBrief brief(long teamId, long userId) {
        return teams.members(teamId).stream().filter(m -> m.id() == userId).findFirst().orElse(null);
    }
}

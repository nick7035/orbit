package com.orbit.code;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.github.BranchPolicy;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.GitHubException;
import com.orbit.github.TeamRepoRepository;
import com.orbit.team.TeamAccess;

/**
 * 브랜치와 PR (팀 흐름: main = 최종, develop = 통합, feature/* = 기능).
 *
 * <ul>
 *   <li>새 브랜치는 develop(없으면 기본 브랜치)에서 따고, GitHub 에도 바로 만들어요</li>
 *   <li>보호 브랜치(기본: main·develop)는 Orbit 에서 편집·커밋 못 하고 PR 로만 합쳐요</li>
 *   <li>PR 합치기: 최종 브랜치(main)로는 팀장만(merge 커밋), 나머지는 팀장·관리자(squash)</li>
 *   <li>합친 뒤 브랜치와 그 작업 공간을 지우고, 합친 쪽 작업 공간을 GitHub 최신으로 맞춰요</li>
 * </ul>
 */
@Service
public class CodeBranchService {

    private static final Logger log = LoggerFactory.getLogger(CodeBranchService.class);

    private final TeamRepoRepository repos;
    private final CodeDocRepository docs;
    private final CodeGitService git;
    private final GitHubAccountService accounts;
    private final GitHubClient github;
    private final BranchPolicy policy;
    private final TeamAccess teamAccess;
    private final RealtimeRelay relay;
    private final TransactionTemplate tx;

    public CodeBranchService(TeamRepoRepository repos, CodeDocRepository docs, CodeGitService git,
                             GitHubAccountService accounts, GitHubClient github, BranchPolicy policy,
                             TeamAccess teamAccess, RealtimeRelay relay, PlatformTransactionManager txManager) {
        this.repos = repos;
        this.docs = docs;
        this.git = git;
        this.accounts = accounts;
        this.github = github;
        this.policy = policy;
        this.teamAccess = teamAccess;
        this.relay = relay;
        this.tx = new TransactionTemplate(txManager);
    }

    // ── 브랜치 ────────────────────────────────────────────────

    public CodeGitDtos.Branches branches(long teamId, long repoId, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        String token = accounts.tokenOrNull(userId);
        Set<String> names = new LinkedHashSet<>();
        boolean fromGitHub = false;
        if (token != null) {
            try {
                names.addAll(github.branches(token, repo.fullName()));
                fromGitHub = true;
            } catch (GitHubException e) {
                log.debug("브랜치 목록을 GitHub 에서 못 받았어요: {}", e.getMessage());
            }
        }
        // GitHub 을 못 보면 여기 있는 작업 공간이라도 보여 줘요
        names.add(repo.defaultBranch());
        names.addAll(docs.localBranches(repoId));
        String fin = BranchPolicy.finalBranch(repo.defaultBranch(), names);
        Set<String> imported = repos.syncedBranches(repoId);
        Map<String, Integer> counts = docs.changeCounts(repoId);
        Set<String> prot = policy.protectedOf(repo);
        List<CodeGitDtos.BranchItem> items = new ArrayList<>();
        for (String n : names) {
            items.add(new CodeGitDtos.BranchItem(n, prot.contains(n), n.equals(repo.defaultBranch()),
                    imported.contains(n), counts.getOrDefault(n, 0)));
        }
        // 기본 브랜치 → develop → 나머지 이름 순
        items.sort((a, b) -> {
            int ra = rank(a, fin), rb = rank(b, fin);
            return ra != rb ? Integer.compare(ra, rb) : a.name().compareTo(b.name());
        });
        return new CodeGitDtos.Branches(repo.defaultBranch(), fin, policy.prBase(repo, names, null), List.copyOf(prot),
                fromGitHub, items);
    }

    /** 새 브랜치: GitHub 에 만들고 바로 불러와서 작업 공간을 만들어요 */
    public CodeGitDtos.CreateBranchResult create(long teamId, long repoId, CodeGitDtos.CreateBranchRequest req, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        String name = BranchPolicy.checkName(req.name());
        if (policy.isProtected(repo, name)) {
            throw new BusinessException(ErrorCode.BRANCH_NAME_INVALID, "'" + name + "' 는 보호 브랜치 이름이라 새로 만들 수 없어요");
        }
        String token = accounts.token(userId);
        List<String> existing = github.branches(token, repo.fullName());
        if (existing.contains(name)) {
            throw new BusinessException(ErrorCode.BRANCH_EXISTS);
        }
        String from = req.from() == null || req.from().isBlank()
                ? policy.prBase(repo, existing, null) : BranchPolicy.checkRef(req.from());
        String fromSha = github.branchHead(token, repo.fullName(), from);
        if (fromSha == null) {
            throw new BusinessException(ErrorCode.BRANCH_NOT_FOUND, "GitHub 에 '" + from + "' 브랜치가 없어요");
        }
        try {
            github.createBranch(token, repo.fullName(), name, fromSha);
        } catch (GitHubException e) {
            if (e.status() == 422) {
                throw new BusinessException(ErrorCode.BRANCH_EXISTS);
            }
            throw e;
        }
        CodeGitDtos.PullResult pulled = git.pull(teamId, repoId, name, userId);
        changed(teamId);
        return new CodeGitDtos.CreateBranchResult(name, from, pulled);
    }

    // ── PR ───────────────────────────────────────────────────

    public List<CodeGitDtos.PullItem> pulls(long teamId, long repoId, String state, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        String s = state == null || !List.of("open", "closed", "all").contains(state) ? "open" : state;
        return github.pulls(accounts.token(userId), repo.fullName(), s).stream().map(CodeBranchService::item).toList();
    }

    public CodeGitDtos.PullDetail pull(long teamId, long repoId, int number, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        String token = accounts.token(userId);
        GitHubClient.PullRequest p = findPull(token, repo, number);
        String fin = finalOf(repo, token);
        List<CodeGitDtos.PullFileItem> files = github.pullFiles(token, repo.fullName(), number).stream()
                .map(f -> new CodeGitDtos.PullFileItem(f.filename(), f.status(), f.additions(), f.deletions(), f.patch()))
                .toList();
        return new CodeGitDtos.PullDetail(item(p), p.body(), p.mergeable(), p.mergeableState(), p.commits(),
                p.changedFiles(), p.additions(), p.deletions(), files, canMerge(repo, fin, p.base(), userId),
                mergeMethod(fin, p.base()), p.headSha());
    }

    public CodeGitDtos.PullItem createPull(long teamId, long repoId, CodeGitDtos.CreatePullRequest req, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        String token = accounts.token(userId);
        String head = BranchPolicy.checkRef(req.head());
        String base = req.base() == null || req.base().isBlank()
                ? policy.prBase(repo, github.branches(token, repo.fullName()), head) : BranchPolicy.checkRef(req.base());
        if (head.equals(base)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "같은 브랜치끼리는 PR 을 만들 수 없어요");
        }
        long uncommitted = docs.list(teamId, repoId, head).stream().filter(m -> m.status() != null).count();
        if (uncommitted > 0) {
            throw new BusinessException(ErrorCode.CODE_UNCOMMITTED,
                    "'" + head + "' 에 커밋하지 않은 변경이 " + uncommitted + "개 있어요. 먼저 커밋한 뒤 PR 을 만들어 주세요");
        }
        try {
            GitHubClient.PullRequest p = github.createPull(token, repo.fullName(), head, base, req.title().trim(), req.body());
            changed(teamId);
            return item(p);
        } catch (GitHubException e) {
            if (e.status() == 422 && e.getMessage().contains("already exists")) {
                throw new BusinessException(ErrorCode.PR_EXISTS);
            }
            if (e.status() == 422 && e.getMessage().contains("No commits")) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "'" + head + "' 에 '" + base + "' 와 다른 커밋이 없어요. 먼저 커밋해 주세요");
            }
            throw e;
        }
    }

    public CodeGitDtos.MergeResult merge(long teamId, long repoId, int number, CodeGitDtos.MergeRequest req, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        String token = accounts.token(userId);
        GitHubClient.PullRequest p = findPull(token, repo, number);
        String fin = finalOf(repo, token);
        if (p.base().equals(fin)) {
            teamAccess.requireLeader(teamId, userId); // 최종 브랜치(main)는 팀장만
        } else {
            teamAccess.requireManager(teamId, userId);
        }
        if (p.merged() || !"open".equals(p.state())) {
            throw new BusinessException(ErrorCode.PR_NOT_MERGEABLE, "이미 합쳤거나 닫힌 PR 이에요");
        }
        // 확인한 뒤에 올라온 커밋까지 모르고 합치지 않게 해요
        if (req != null && req.headSha() != null && !req.headSha().equals(p.headSha())) {
            throw new BusinessException(ErrorCode.PR_CHANGED);
        }
        if (Boolean.FALSE.equals(p.mergeable())) {
            throw new BusinessException(ErrorCode.PR_NOT_MERGEABLE,
                    "충돌이 있어서 합칠 수 없어요. '" + p.head() + "' 브랜치에서 '" + p.base() + "' 를 불러와 충돌을 정리해 주세요");
        }
        String method = req == null || req.method() == null || req.method().isBlank() ? mergeMethod(fin, p.base()) : req.method();
        if (!List.of("merge", "squash", "rebase").contains(method)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "합치는 방식은 merge, squash, rebase 중 하나예요");
        }
        String sha;
        try {
            sha = github.mergePull(token, repo.fullName(), number, method, p.title() + " (#" + number + ")", p.headSha());
        } catch (GitHubException e) {
            if (e.status() == 409 && e.getMessage().contains("Head branch was modified")) {
                throw new BusinessException(ErrorCode.PR_CHANGED);
            }
            if (e.status() == 405 || e.status() == 409) {
                throw new BusinessException(ErrorCode.PR_NOT_MERGEABLE);
            }
            throw e;
        }
        // 포크에서 온 PR 의 head 는 포크의 브랜치 이름이에요. 우리 저장소의 같은 이름 브랜치를 지우면 안 돼요
        boolean delete = (req == null || req.deleteBranch() == null || req.deleteBranch()) && !policy.isProtected(repo, p.head())
                && sameRepo(p.headRepo(), repo.fullName());
        String note = null;
        if (delete) {
            int pending = deleteCleanWorkspace(repoId, p.head());
            if (pending > 0) {
                delete = false;
                note = "'" + p.head() + "' 에 커밋하지 않은 변경이 " + pending + "개 있어서 브랜치와 작업 공간을 남겨 뒀어요";
            } else {
                try {
                    github.deleteBranch(token, repo.fullName(), p.head());
                } catch (GitHubException e) {
                    log.warn("합친 브랜치를 지우지 못했어요 ({}): {}", p.head(), e.getMessage());
                    delete = false;
                    note = "GitHub 의 '" + p.head() + "' 브랜치는 지우지 못했어요. 필요 없으면 GitHub 에서 지워 주세요";
                }
            }
        }
        // 합친 쪽 작업 공간을 최신으로 (아직 불러온 적 없으면 그냥 둬요)
        CodeGitDtos.PullResult basePull = null;
        if (repos.syncedBranches(repoId).contains(p.base())) {
            try {
                basePull = git.pull(teamId, repoId, p.base(), userId);
            } catch (BusinessException e) {
                log.warn("합친 뒤 '{}' 를 불러오지 못했어요: {}", p.base(), e.getMessage());
            }
        }
        changed(teamId);
        return new CodeGitDtos.MergeResult(sha, p.base(), delete, basePull, note);
    }

    /**
     * 합친 브랜치의 작업 공간을 지워요. PR 을 만든 뒤에 고친 것이 남아 있으면 하나도 지우지 않아요.
     *
     * @return 남아 있는 변경 수. 0 이면 지웠어요
     */
    private int deleteCleanWorkspace(long repoId, String branch) {
        List<Long> gone = new ArrayList<>();
        Integer pending = tx.execute(status -> {
            docs.lockBranch(repoId, branch);
            int n = docs.lockPending(repoId, branch);
            if (n == 0) {
                gone.addAll(docs.deleteWorkspace(repoId, branch));
            }
            return n;
        });
        gone.forEach(id -> relay.toTopic(LiveDocService.topic(id), Map.of("type", "gone")));
        return pending == null ? 0 : pending;
    }

    // ── 내부 ──────────────────────────────────────────────────

    static boolean sameRepo(String headRepo, String fullName) {
        return headRepo != null && headRepo.equalsIgnoreCase(fullName);
    }

    private boolean canMerge(TeamRepoRepository.TeamRepo repo, String finalBranch, String base, long userId) {
        try {
            if (base.equals(finalBranch)) {
                teamAccess.requireLeader(repo.teamId(), userId);
            } else {
                teamAccess.requireManager(repo.teamId(), userId);
            }
            return true;
        } catch (BusinessException e) {
            return false;
        }
    }

    /** main(기본 브랜치)으로는 기록이 이어지게 merge 커밋, 나머지는 PR 하나가 커밋 하나가 되게 squash */
    private static String mergeMethod(String finalBranch, String base) {
        return base.equals(finalBranch) ? "merge" : "squash";
    }

    /** 최종 브랜치 (기본 브랜치가 develop 이면 GitHub 브랜치 목록을 보고 main/master 를 골라요) */
    private String finalOf(TeamRepoRepository.TeamRepo repo, String token) {
        if (!BranchPolicy.DEVELOP.equals(repo.defaultBranch())) {
            return repo.defaultBranch();
        }
        try {
            return BranchPolicy.finalBranch(repo.defaultBranch(), github.branches(token, repo.fullName()));
        } catch (GitHubException e) {
            return policy.finalBranch(repo);
        }
    }

    private GitHubClient.PullRequest findPull(String token, TeamRepoRepository.TeamRepo repo, int number) {
        try {
            return github.pull(token, repo.fullName(), number);
        } catch (GitHubException e) {
            if (e.status() == 404) {
                throw new BusinessException(ErrorCode.PR_NOT_FOUND);
            }
            throw e;
        }
    }

    private TeamRepoRepository.TeamRepo require(long teamId, long repoId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return repos.find(teamId, repoId).orElseThrow(() -> new BusinessException(ErrorCode.REPO_NOT_FOUND));
    }

    private void changed(long teamId) {
        relay.toTopic("/topic/teams/" + teamId + "/code", Map.of("type", "branches"));
    }

    private static int rank(CodeGitDtos.BranchItem b, String finalBranch) {
        if (b.name().equals(finalBranch)) {
            return 0;
        }
        return BranchPolicy.DEVELOP.equals(b.name()) ? 1 : 2;
    }

    private static CodeGitDtos.PullItem item(GitHubClient.PullRequest p) {
        return new CodeGitDtos.PullItem(p.number(), p.title(), p.state(), p.merged(), p.draft(), p.head(), p.base(),
                p.author(), p.url(), p.createdAt());
    }
}

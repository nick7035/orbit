package com.orbit.code;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.github.BranchPolicy;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.GitHubClient.CommitInfo;
import com.orbit.github.GitHubException;
import com.orbit.github.TeamRepoRepository;
import com.orbit.team.TeamAccess;

/**
 * 브랜치 지도: 브랜치마다 최근 커밋을 GitHub 에서 가져와 하나의 그림(커밋 → 부모)으로 합쳐요.
 * <ul>
 *   <li>브랜치는 최종 브랜치(main) → PR 기본 대상(develop) → PR 이 열린 브랜치 → 나머지 이름 순으로 최대 {@value #MAX_BRANCHES}개</li>
 *   <li>브랜치마다 최근 {@value #COMMITS_PER_BRANCH}개. 같은 커밋은 하나로 합쳐요</li>
 *   <li>GitHub 호출을 아끼려고 저장소마다 {@value #CACHE_SECONDS}초 동안 기억해요 (refresh 로 새로 받기)</li>
 *   <li>Orbit 에서 고치고 아직 커밋 안 한 파일 수(changes)는 매번 새로 세요</li>
 * </ul>
 */
@Service
public class BranchGraphService {

    private static final Logger log = LoggerFactory.getLogger(BranchGraphService.class);

    static final int MAX_BRANCHES = 20;
    static final int COMMITS_PER_BRANCH = 40;
    static final long CACHE_SECONDS = 60;

    /** 회원마다 GitHub 에서 볼 수 있는 것이 달라서, 기억도 저장소 + 회원마다 */
    private record Key(long repoId, long userId) {
    }

    /** GitHub 에서 받은 것 (저장소·회원마다 잠깐 기억) */
    record Fetched(List<CommitInfo> commits, Map<String, String> heads, List<GitHubClient.PullRequest> openPulls,
                   boolean truncated, Instant at) {
    }

    private final TeamRepoRepository repos;
    private final CodeDocRepository docs;
    private final GitHubAccountService accounts;
    private final GitHubClient github;
    private final BranchPolicy policy;
    private final TeamAccess teamAccess;
    private final Clock clock;
    private final Map<Key, Fetched> cache = new ConcurrentHashMap<>();

    @Autowired
    public BranchGraphService(TeamRepoRepository repos, CodeDocRepository docs, GitHubAccountService accounts,
                              GitHubClient github, BranchPolicy policy, TeamAccess teamAccess) {
        this(repos, docs, accounts, github, policy, teamAccess, Clock.systemUTC());
    }

    BranchGraphService(TeamRepoRepository repos, CodeDocRepository docs, GitHubAccountService accounts,
                       GitHubClient github, BranchPolicy policy, TeamAccess teamAccess, Clock clock) {
        this.repos = repos;
        this.docs = docs;
        this.accounts = accounts;
        this.github = github;
        this.policy = policy;
        this.teamAccess = teamAccess;
        this.clock = clock;
    }

    public CodeGitDtos.BranchGraph graph(long teamId, long repoId, long userId, boolean refresh) {
        teamAccess.requireMember(teamId, userId);
        TeamRepoRepository.TeamRepo repo = repos.find(teamId, repoId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REPO_NOT_FOUND));
        String token = accounts.token(userId); // 기억이 있어도 GitHub 연결은 매번 확인해요
        Key key = new Key(repoId, userId);
        Fetched f = cache.get(key);
        if (refresh || f == null || f.at().plusSeconds(CACHE_SECONDS).isBefore(clock.instant())) {
            f = fetch(repo, token);
            cache.values().removeIf(old -> old.at().plusSeconds(CACHE_SECONDS).isBefore(clock.instant()));
            cache.put(key, f);
        }

        Set<String> names = f.heads().keySet();
        String fin = BranchPolicy.finalBranch(repo.defaultBranch(), names);
        String prBase = policy.prBase(repo, names, null);
        Set<String> prot = policy.protectedOf(repo);
        Map<String, Integer> changes = docs.changeCounts(repoId);
        Map<String, GitHubClient.PullRequest> pullByHead = new HashMap<>();
        for (GitHubClient.PullRequest p : f.openPulls()) {
            pullByHead.putIfAbsent(p.head(), p);
        }
        List<CodeGitDtos.GraphHead> heads = new ArrayList<>();
        f.heads().forEach((branch, sha) -> {
            GitHubClient.PullRequest p = pullByHead.get(branch);
            heads.add(new CodeGitDtos.GraphHead(branch, sha, prot.contains(branch), branch.equals(repo.defaultBranch()),
                    changes.getOrDefault(branch, 0), p == null ? null
                    : new CodeGitDtos.PullItem(p.number(), p.title(), p.state(), p.merged(), p.draft(), p.head(),
                            p.base(), p.author(), p.url(), p.createdAt())));
        });
        List<CodeGitDtos.GraphCommit> commits = f.commits().stream()
                .map(c -> new CodeGitDtos.GraphCommit(c.sha(), c.parents(), c.message(), c.authorName(), c.login(),
                        c.avatarUrl(), c.date()))
                .toList();
        return new CodeGitDtos.BranchGraph(repo.fullName(), fin, prBase, heads, commits, f.truncated(), f.at().toString());
    }

    private Fetched fetch(TeamRepoRepository.TeamRepo repo, String token) {
        List<String> all = github.branches(token, repo.fullName());
        List<GitHubClient.PullRequest> open;
        try {
            open = github.pulls(token, repo.fullName(), "open");
        } catch (GitHubException e) {
            log.debug("브랜치 지도: PR 목록을 못 받았어요: {}", e.getMessage());
            open = List.of();
        }
        String fin = BranchPolicy.finalBranch(repo.defaultBranch(), all);
        String prBase = policy.prBase(repo, all, null);
        List<String> picked = pick(all, fin, prBase, open.stream().map(GitHubClient.PullRequest::head).toList());

        Map<String, String> heads = new LinkedHashMap<>();
        Map<String, List<CommitInfo>> byBranch = new LinkedHashMap<>();
        for (String b : picked) {
            try {
                List<CommitInfo> cs = github.commits(token, repo.fullName(), b, COMMITS_PER_BRANCH);
                if (!cs.isEmpty()) {
                    heads.put(b, cs.getFirst().sha());
                    byBranch.put(b, cs);
                }
            } catch (GitHubException e) {
                // 그사이 지워진 브랜치 등. 그 브랜치만 빼고 그려요
                log.debug("브랜치 지도: '{}' 커밋을 못 받았어요: {}", b, e.getMessage());
            }
        }
        return new Fetched(order(byBranch.values()), heads, open, all.size() > picked.size(), clock.instant());
    }

    /** 최종 브랜치 → PR 기본 대상 → PR 이 열린 브랜치 → 나머지 이름 순, 최대 MAX_BRANCHES 개 */
    static List<String> pick(List<String> all, String fin, String prBase, List<String> pullHeads) {
        Set<String> out = new LinkedHashSet<>();
        Set<String> exists = new LinkedHashSet<>(all);
        for (String b : List.of(fin == null ? "" : fin, prBase == null ? "" : prBase)) {
            if (exists.contains(b)) {
                out.add(b);
            }
        }
        pullHeads.stream().filter(exists::contains).forEach(out::add);
        all.stream().sorted().forEach(out::add);
        return out.stream().limit(MAX_BRANCHES).toList();
    }

    /**
     * 여러 브랜치의 커밋을 합쳐서 그리는 순서로 늘어놓아요.
     * 자식 커밋이 항상 부모보다 먼저 오고(위상 정렬), 그 안에서는 최근 것이 먼저예요.
     * 받은 범위 밖의 부모(더 옛날 커밋)는 그대로 두면 화면이 "아래로 이어짐" 으로 그려요.
     */
    static List<CommitInfo> order(Collection<List<CommitInfo>> lists) {
        Map<String, CommitInfo> bySha = new LinkedHashMap<>();
        for (List<CommitInfo> l : lists) {
            for (CommitInfo c : l) {
                bySha.putIfAbsent(c.sha(), c);
            }
        }
        // 아직 안 나온 자식 수
        Map<String, Integer> pendingChildren = new HashMap<>();
        for (CommitInfo c : bySha.values()) {
            for (String p : c.parents()) {
                if (bySha.containsKey(p)) {
                    pendingChildren.merge(p, 1, Integer::sum);
                }
            }
        }
        Comparator<CommitInfo> recentFirst = Comparator.comparing(CommitInfo::date).reversed()
                .thenComparing(CommitInfo::sha);
        PriorityQueue<CommitInfo> ready = new PriorityQueue<>(recentFirst);
        for (CommitInfo c : bySha.values()) {
            if (pendingChildren.getOrDefault(c.sha(), 0) == 0) {
                ready.add(c);
            }
        }
        List<CommitInfo> out = new ArrayList<>(bySha.size());
        while (!ready.isEmpty()) {
            CommitInfo c = ready.poll();
            out.add(c);
            for (String p : c.parents()) {
                if (bySha.containsKey(p) && pendingChildren.merge(p, -1, Integer::sum) == 0) {
                    ready.add(bySha.get(p));
                }
            }
        }
        return out;
    }
}

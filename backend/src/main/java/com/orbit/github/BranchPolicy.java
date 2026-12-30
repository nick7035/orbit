package com.orbit.github;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.ServerNotice;

/**
 * 보호 브랜치 규칙.
 *
 * <p>기본값: 최종 브랜치(main) + develop (+ 저장소 기본 브랜치). 보호 브랜치에서는 Orbit 으로 편집·커밋하지 못하고,
 * 새 브랜치를 만들어 작업한 뒤 PR 로 합쳐요. PR 기본 대상은 develop 이 있으면 develop, 없으면 최종 브랜치예요.
 *
 * <p>최종 브랜치: 보통은 저장소 기본 브랜치(main)예요. GitHub 기본 브랜치를 develop 으로 바꾼 팀도 많아서,
 * 기본 브랜치가 develop 이면 main(없고 master 가 있으면 master)을 최종 브랜치로 봐요.
 *
 * <p>Orbit 안에서만 막아요. VS Code 에서 바로 push 하는 것까지 막으려면 GitHub 의 브랜치 보호(룰셋)를 써야 해요.
 */
@Component
public class BranchPolicy {

    public static final String DEVELOP = "develop";
    /** 서버끼리의 알림: 보호 브랜치가 바뀌었어요 */
    static final String CHANGED_NOTICE = "branch-policy";
    /** feature/login, fix/upload-size, chore/ci 처럼 */
    private static final Pattern NAME = Pattern.compile("^[a-z0-9][a-z0-9._-]*(/[a-z0-9][a-z0-9._-]*)*$");
    private static final long CACHE_MS = 10_000;

    private final TeamRepoRepository repos;
    /** repoId → (보호 브랜치, 읽은 시각). 편집할 때마다 DB 를 읽지 않게 잠깐 기억해요 */
    private final Map<Long, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(Set<String> branches, long at) {
    }

    public BranchPolicy(TeamRepoRepository repos) {
        this.repos = repos;
    }

    /** 최종 브랜치 (develop → 여기로 합치는 곳). branches 를 모르면 null */
    public static String finalBranch(String defaultBranch, Collection<String> branches) {
        if (!DEVELOP.equals(defaultBranch)) {
            return defaultBranch;
        }
        if (branches != null && !branches.contains("main") && branches.contains("master")) {
            return "master";
        }
        return "main";
    }

    public String finalBranch(TeamRepoRepository.TeamRepo repo) {
        return finalBranch(repo.defaultBranch(), null);
    }

    public Set<String> protectedOf(TeamRepoRepository.TeamRepo repo) {
        return parse(repo.protectedRaw(), repo.defaultBranch());
    }

    public boolean isProtected(TeamRepoRepository.TeamRepo repo, String branch) {
        return protectedOf(repo).contains(branch);
    }

    /** 편집할 때 쓰는 빠른 확인 (저장소 id 로) */
    public boolean isProtected(Long repoId, String branch) {
        if (repoId == null) {
            return false; // GitHub 없는 팀 코드 공간
        }
        long now = System.currentTimeMillis();
        Cached c = cache.get(repoId);
        if (c == null || now - c.at() > CACHE_MS) {
            Set<String> set = repos.findById(repoId).map(this::protectedOf).orElse(Set.of());
            c = new Cached(set, now);
            cache.put(repoId, c);
        }
        return c.branches().contains(branch);
    }

    public void requireWritable(TeamRepoRepository.TeamRepo repo, String branch) {
        if (isProtected(repo, branch)) {
            throw new BusinessException(ErrorCode.BRANCH_PROTECTED,
                    "'" + branch + "' 는 보호 브랜치라 직접 커밋·편집할 수 없어요. 새 브랜치를 만들어 작업한 뒤 PR 로 합쳐 주세요");
        }
    }

    public void forget(long repoId) {
        cache.remove(repoId);
    }

    @EventListener
    public void onServerNotice(ServerNotice notice) {
        if (CHANGED_NOTICE.equals(notice.type()) && notice.data().get("repoId") instanceof Number repoId) {
            forget(repoId.longValue());
        }
    }

    /** PR 기본 대상: develop 이 있으면 develop, 없으면(또는 develop 을 합칠 때) 최종 브랜치 */
    public String prBase(TeamRepoRepository.TeamRepo repo, Collection<String> branches, String head) {
        if (branches.contains(DEVELOP) && !DEVELOP.equals(head)) {
            return DEVELOP;
        }
        return finalBranch(repo.defaultBranch(), branches);
    }

    /** 새 브랜치 이름 검사 */
    public static String checkName(String raw) {
        String n = raw == null ? "" : raw.trim();
        if (n.length() > 100 || !NAME.matcher(n).matches() || n.contains("..") || n.endsWith(".")
                || Arrays.stream(n.split("/")).anyMatch(seg -> seg.endsWith(".lock"))) {
            throw new BusinessException(ErrorCode.BRANCH_NAME_INVALID);
        }
        return n;
    }

    /**
     * 이미 있는 브랜치를 가리키는 이름 검사 (git 의 이름 규칙). 앞뒤 공백을 뗀 이름을 돌려줘요.
     * 새 이름({@link #checkName})보다 느슨해서 한글·대문자도 돼요.
     */
    public static String checkRef(String raw) {
        String n = raw == null ? "" : raw.trim();
        boolean bad = n.isEmpty() || n.length() > 255 || n.endsWith(".") || n.contains("..") || n.contains("@{")
                || n.chars().anyMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c)
                        || "~^:?*[\\".indexOf(c) >= 0)
                || Arrays.stream(n.split("/", -1))
                        .anyMatch(seg -> seg.isEmpty() || seg.startsWith(".") || seg.endsWith(".lock"));
        if (bad) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "브랜치 이름이 올바르지 않아요.");
        }
        return n;
    }

    /**
     * "main, develop" → [main, develop]. null 이면 기본값 (최종 브랜치 + develop + 기본 브랜치).
     * 기본 브랜치가 develop 이면 브랜치 목록 없이는 최종이 main 인지 master 인지 몰라서 둘 다 보호해요
     */
    static Set<String> parse(String raw, String defaultBranch) {
        if (raw == null) {
            if (DEVELOP.equals(defaultBranch)) {
                return new LinkedHashSet<>(List.of("main", DEVELOP, "master"));
            }
            return new LinkedHashSet<>(List.of(finalBranch(defaultBranch, null), DEVELOP, defaultBranch));
        }
        Set<String> out = new LinkedHashSet<>();
        Arrays.stream(raw.split(",")).map(String::trim).filter(x -> !x.isEmpty()).forEach(out::add);
        return out;
    }

    static String format(Collection<String> branches) {
        return String.join(",", branches);
    }
}

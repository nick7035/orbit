package com.orbit.github;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.team.TeamAccess;

/** 팀에 GitHub 저장소 연결·해제 (팀 하나에 여러 개). 연결·해제는 팀장·관리자만 */
@Service
public class RepoService {

    /** 화면에 보여 줄 저장소 */
    public record RepoView(long id, String fullName, String owner, String name, String defaultBranch,
                           Long connectedBy, String headSha, java.time.OffsetDateTime syncedAt, String url,
                           List<String> protectedBranches) {
    }

    /** 저장소를 새로 연결했어요 (팀원들을 협업자로 초대하려고) */
    public record RepoConnected(long teamId, long repoId) {
    }

    /** owner/name, https://github.com/owner/name(.git), git@github.com:owner/name.git */
    private static final Pattern FULL_NAME = Pattern.compile(
            "^(?:https?://github\\.com/|git@github\\.com:)?([A-Za-z0-9-]{1,39})/([A-Za-z0-9._-]{1,100}?)(?:\\.git)?/?$");

    private final TeamRepoRepository repos;
    private final TeamAccess teamAccess;
    private final GitHubAccountService accounts;
    private final GitHubClient github;
    private final RealtimeRelay relay;
    private final ApplicationEventPublisher events;
    private final BranchPolicy policy;

    public RepoService(TeamRepoRepository repos, TeamAccess teamAccess, GitHubAccountService accounts,
                       GitHubClient github, RealtimeRelay relay, ApplicationEventPublisher events, BranchPolicy policy) {
        this.repos = repos;
        this.teamAccess = teamAccess;
        this.accounts = accounts;
        this.github = github;
        this.relay = relay;
        this.events = events;
        this.policy = policy;
    }

    RepoView view(TeamRepoRepository.TeamRepo r) {
        return new RepoView(r.id(), r.fullName(), r.owner(), r.name(), r.defaultBranch(), r.connectedBy(),
                r.headSha(), r.syncedAt(), "https://github.com/" + r.fullName(), List.copyOf(policy.protectedOf(r)));
    }

    /** 보호 브랜치 바꾸기 (팀장·관리자). 빈 목록이면 보호하지 않아요 */
    @Transactional
    public RepoView updateProtected(long teamId, long repoId, List<String> branches, long userId) {
        teamAccess.requireManager(teamId, userId);
        repos.find(teamId, repoId).orElseThrow(() -> new BusinessException(ErrorCode.REPO_NOT_FOUND));
        java.util.LinkedHashSet<String> clean = new java.util.LinkedHashSet<>();
        for (String b : branches == null ? List.<String>of() : branches) {
            if (b != null && !b.isBlank()) {
                if (!b.trim().matches("^[A-Za-z0-9._/\\-]{1,100}$")) {
                    throw new BusinessException(ErrorCode.BRANCH_NAME_INVALID);
                }
                clean.add(b.trim());
            }
        }
        String joined = BranchPolicy.format(clean);
        if (joined.length() > 500) { // github_repos.protected_branches varchar(500)
            throw new BusinessException(ErrorCode.INVALID_INPUT, "보호 브랜치가 너무 많아요");
        }
        repos.updateProtected(repoId, joined);
        // 이 서버와 다른 서버가 기억한 보호 목록을 지워요 (저장이 끝난 뒤에)
        relay.toServers(BranchPolicy.CHANGED_NOTICE, java.util.Map.of("repoId", repoId));
        changed(teamId);
        return view(repos.find(teamId, repoId).orElseThrow());
    }

    @Transactional(readOnly = true)
    public List<RepoView> list(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return repos.list(teamId).stream().map(this::view).toList();
    }

    /** 팀원 확인 + 저장소 찾기 (다른 기능에서 써요) */
    @Transactional(readOnly = true)
    public TeamRepoRepository.TeamRepo require(long teamId, long repoId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return repos.find(teamId, repoId).orElseThrow(() -> new BusinessException(ErrorCode.REPO_NOT_FOUND));
    }

    @Transactional
    public RepoView connect(long teamId, long userId, String input) {
        teamAccess.requireManager(teamId, userId);
        String[] on = parse(input);
        String token = accounts.token(userId);
        GitHubClient.RepoInfo info = github.repo(token, on[0] + "/" + on[1]);
        if (info == null) {
            throw new BusinessException(ErrorCode.GITHUB_REPO_NOT_FOUND);
        }
        if (!info.push()) {
            throw new BusinessException(ErrorCode.GITHUB_NO_PUSH,
                    "내 GitHub 계정에 " + info.fullName() + " 저장소에 올릴(push) 권한이 없어요. 저장소 관리자 계정으로 연결해 주세요");
        }
        long id;
        try {
            id = repos.insert(teamId, info.owner(), info.name(), info.defaultBranch(), userId);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.REPO_ALREADY_CONNECTED);
        }
        changed(teamId);
        events.publishEvent(new RepoConnected(teamId, id));
        return view(repos.find(teamId, id).orElseThrow());
    }

    /** 연결 끊기. 이 저장소의 실시간 코딩 파일도 함께 지워져요 (GitHub 에는 그대로 있어요) */
    @Transactional
    public void disconnect(long teamId, long repoId, long userId) {
        teamAccess.requireManager(teamId, userId);
        if (repos.delete(teamId, repoId) == 0) {
            throw new BusinessException(ErrorCode.REPO_NOT_FOUND);
        }
        changed(teamId);
    }

    /** 팀 화면(파일 트리·저장소 목록)에 "다시 불러오세요" 신호 */
    private void changed(long teamId) {
        relay.toTopic("/topic/teams/" + teamId + "/code", Map.of("type", "repos"));
    }

    static String[] parse(String input) {
        Matcher m = FULL_NAME.matcher(input == null ? "" : input.trim());
        if (!m.matches()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "저장소는 '소유자/저장소' 또는 GitHub 주소로 적어 주세요. 예: octocat/hello-world");
        }
        return new String[] {m.group(1), m.group(2)};
    }
}

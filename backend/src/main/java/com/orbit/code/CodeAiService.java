package com.orbit.code;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.github.BranchPolicy;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.GitHubException;
import com.orbit.github.TeamRepoRepository;
import com.orbit.team.TeamAccess;

/**
 * 실시간 코딩 AI: 커밋 메시지 초안 · PR 초안 · PR 리뷰.
 *
 * <p>바뀐 줄만 모아서(비밀 값은 가리고, 크기는 줄여서) AI 서버(ai-server)로 보내요. Claude API 키는 AI 서버에만 있어요.
 * AI 는 초안·제안만 하고, 커밋·PR·합치기는 항상 사람이 확인하고 눌러요.
 */
@Service
public class CodeAiService {

    /** 한 사람이 한 시간에 부를 수 있는 횟수 (비용 관리) */
    static final int PER_HOUR = 30;
    /** 커밋 메시지에 볼 파일 수 (GitHub 에서 옛 내용을 받아야 해서) */
    private static final int MAX_COMMIT_FILES = 20;
    /** PR 초안·리뷰에 보내는 파일 수 (ai-server 의 files max_length 와 같아요) */
    private static final int MAX_PR_FILES = 100;

    private final CodeService code;
    private final CodeDocRepository docs;
    private final TeamRepoRepository repos;
    private final TeamAccess teamAccess;
    private final GitHubAccountService accounts;
    private final GitHubClient github;
    private final AiClient ai;
    private final JdbcTemplate jdbc;
    private final AiRateLimiter limiter;

    public CodeAiService(CodeService code, CodeDocRepository docs, TeamRepoRepository repos, TeamAccess teamAccess,
                         GitHubAccountService accounts, GitHubClient github, AiClient ai, JdbcTemplate jdbc,
                         AiRateLimiter limiter) {
        this.code = code;
        this.docs = docs;
        this.repos = repos;
        this.teamAccess = teamAccess;
        this.accounts = accounts;
        this.github = github;
        this.ai = ai;
        this.jdbc = jdbc;
        this.limiter = limiter;
    }

    // ── 요청·응답 (AI 서버와 같은 모양) ───────────────────────

    public record TaskRef(int number, String title) {
    }

    public record CommitAiRequest(String branch, List<DiffText.FileDiff> files, List<TaskRef> tasks) {
    }

    public record CommitAiResult(String message, List<Integer> doneTasks, String model) {
    }

    public record PrAiRequest(String head, String base, List<DiffText.FileDiff> files, List<String> commits) {
    }

    public record PrAiResult(String title, String body, String model) {
    }

    public record ReviewAiRequest(String title, String body, String head, String base, List<DiffText.FileDiff> files) {
    }

    public record ReviewComment(String file, Integer line, String severity, String comment) {
    }

    public record ReviewAiResult(String summary, String risk, List<ReviewComment> comments, List<String> good, String model) {
    }

    // ── 커밋 메시지 ───────────────────────────────────────────

    public CommitAiResult commitMessage(long teamId, long repoId, String branch, List<Long> docIds, long userId) {
        CodeService.Workspace ws = code.workspace(teamId, repoId, branch, userId);
        TeamRepoRepository.TeamRepo repo = repos.find(teamId, repoId).orElseThrow();
        Set<Long> pick = docIds == null || docIds.isEmpty() ? null : new HashSet<>(docIds);
        List<CodeDocRepository.Doc> changed = docs.all(ws.teamId(), ws.repoId(), ws.branch()).stream()
                .filter(d -> d.status() != null && (pick == null || pick.contains(d.id())))
                .limit(MAX_COMMIT_FILES).toList();
        if (changed.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_NOTHING_TO_READ);
        }
        limit(userId);
        String token = accounts.tokenOrNull(userId);
        List<DiffText.FileDiff> files = new ArrayList<>();
        for (CodeDocRepository.Doc d : changed) {
            String before = "";
            if (d.baseSha() != null && token != null && !DiffText.isSecretFile(d.path())) {
                try {
                    before = Objects.requireNonNullElse(github.blobText(token, repo.fullName(), d.baseSha()), "");
                } catch (GitHubException e) {
                    before = ""; // 옛 내용을 못 받으면 새 내용 전체를 보여 줘요
                }
            }
            files.add(DiffText.of(d.path(), d.status(), before, d.deleted() ? "" : d.content()));
        }
        return ai.post("/code/commit-message", new CommitAiRequest(ws.branch(), DiffText.limitTotal(files), openTasks(teamId)),
                CommitAiResult.class);
    }

    // ── PR 초안 ───────────────────────────────────────────────

    public PrAiResult prDraft(long teamId, long repoId, String head, String base, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        if (head == null || base == null || head.isBlank() || base.isBlank() || head.equals(base)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "합칠 브랜치와 대상 브랜치를 골라 주세요");
        }
        String from = BranchPolicy.checkRef(head);
        String into = BranchPolicy.checkRef(base);
        String token = accounts.token(userId);
        GitHubClient.Compare c = github.compare(token, repo.fullName(), into, from);
        if (c.files().isEmpty()) {
            throw new BusinessException(ErrorCode.AI_NOTHING_TO_READ, "'" + head + "' 에 '" + base + "' 와 다른 변경이 없어요. 먼저 커밋해 주세요");
        }
        limit(userId);
        List<DiffText.FileDiff> files = c.files().stream().limit(MAX_PR_FILES)
                .map(f -> DiffText.ofPatch(f.filename(), f.status(), f.patch())).toList();
        List<String> commits = c.commitMessages().stream().map(m -> DiffText.mask(m.lines().findFirst().orElse(""))).toList();
        return ai.post("/code/pr-draft", new PrAiRequest(head, base, DiffText.limitTotal(files), commits), PrAiResult.class);
    }

    // ── PR 리뷰 ───────────────────────────────────────────────

    public ReviewAiResult review(long teamId, long repoId, int number, long userId) {
        TeamRepoRepository.TeamRepo repo = require(teamId, repoId, userId);
        String token = accounts.token(userId);
        GitHubClient.PullRequest p;
        try {
            p = github.pull(token, repo.fullName(), number);
        } catch (GitHubException e) {
            if (e.status() == 404) {
                throw new BusinessException(ErrorCode.PR_NOT_FOUND);
            }
            throw e;
        }
        List<GitHubClient.PullFile> pf = github.pullFiles(token, repo.fullName(), number);
        if (pf.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_NOTHING_TO_READ);
        }
        limit(userId);
        List<DiffText.FileDiff> files = pf.stream().limit(MAX_PR_FILES)
                .map(f -> DiffText.ofPatch(f.filename(), f.status(), f.patch())).toList();
        return ai.post("/code/review", new ReviewAiRequest(p.title(), DiffText.mask(p.body()), p.head(), p.base(),
                DiffText.limitTotal(files)), ReviewAiResult.class);
    }

    // ── 내부 ──────────────────────────────────────────────────

    /** 아직 안 끝난 할 일 (최근 것 40개) — AI 가 "완료 #번호" 를 고를 수 있게 */
    private List<TaskRef> openTasks(long teamId) {
        return jdbc.query("""
                select t.number, t.title from tasks t join task_columns c on c.id = t.column_id
                 where t.team_id = ? and not c.is_done order by t.number desc limit 40
                """, (rs, i) -> new TaskRef(rs.getInt(1), rs.getString(2)), teamId);
    }

    /** 한 사람이 한 시간에 PER_HOUR 번까지 */
    private void limit(long userId) {
        limiter.check("code", userId, PER_HOUR);
    }

    private TeamRepoRepository.TeamRepo require(long teamId, long repoId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return repos.find(teamId, repoId).orElseThrow(() -> new BusinessException(ErrorCode.REPO_NOT_FOUND));
    }
}

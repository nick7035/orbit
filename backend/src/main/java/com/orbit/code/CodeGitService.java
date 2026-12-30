package com.orbit.code;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.github.BranchPolicy;
import com.orbit.github.GitHubAccountRepository;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.GitHubException;
import com.orbit.github.TeamRepoRepository;
import com.orbit.task.TaskService;

/**
 * GitHub ↔ 실시간 코딩 파일.
 *
 * <h2>불러오기 (pull)</h2>
 * GitHub 브랜치의 최신 커밋을 받아 작업 공간에 넣어요. 파일마다:
 * <ul>
 *   <li>여기서 안 고친 파일 → GitHub 내용으로 바꿔요</li>
 *   <li>여기서도 고치고 GitHub 에서도 바뀐 파일 → 줄 단위로 합쳐요(3-way). 같은 줄을 다르게 고쳤으면 충돌 표시(&lt;&lt;&lt;&lt;&lt;&lt;&lt;)를 넣어요</li>
 *   <li>GitHub 에서 지워진 파일 → 안 고쳤으면 지우고, 고쳤으면 새 파일로 남겨요</li>
 * </ul>
 * GitHub 과 주고받는 동안에는 DB 를 잠그지 않고, 다 받은 뒤 짧은 트랜잭션으로 한 번에 넣어요.
 *
 * <h2>커밋</h2>
 * 바뀐 파일(새 파일·고침·지움)을 한 커밋으로 올려요. 커밋하는 사람 계정으로 올리고,
 * 그 파일을 같이 고친 팀원은 Co-authored-by 로 넣어요. 메시지의 "완료 #12", "fix #12" 는 할 일 카드를 완료 칸으로 옮겨요.
 * GitHub 에 우리가 모르는 새 커밋이 있으면 덮어쓰지 않게 먼저 불러오라고 해요.
 */
@Service
public class CodeGitService {

    /** 불러올 파일 최대 크기 */
    static final long MAX_IMPORT = 1_000_000;
    /** code_documents.path 의 길이. 더 긴 경로는 건너뛰어요 */
    private static final int MAX_PATH = 500;
    /** 이보다 많이 받아야 하면 zip 하나로 받아요 */
    private static final int ZIP_AFTER = 15;
    /** 보호 브랜치에서는 저장 안 된 편집이 이 시간 안에 있을 때만 그 파일을 갈아 끼우지 않아요 */
    private static final int TYPING_SECONDS = 10;
    private static final Set<String> BINARY = Set.of(
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "icns", "tif", "tiff", "psd", "ai", "sketch", "fig",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "hwp", "hwpx", "zip", "gz", "tgz", "7z", "rar", "jar",
            "war", "class", "exe", "dll", "so", "dylib", "bin", "dat", "db", "sqlite", "mp3", "mp4", "mov", "avi",
            "wav", "ogg", "webm", "woff", "woff2", "ttf", "otf", "eot", "apk", "aab", "ipa", "keystore", "jks", "p12");
    /** "close #3", "fixes #3", "resolved #3", "완료 #3", "#3 완료" */
    private static final Pattern CLOSE = Pattern.compile(
            "(?i)(?:\\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\\b|완료)\\s*:?\\s*#(\\d+)|#(\\d+)\\s*완료");
    private static final Pattern REF = Pattern.compile("#(\\d+)");

    private final CodeDocRepository docs;
    private final CodeService code;
    private final LiveDocService live;
    private final TeamRepoRepository repos;
    private final GitHubAccountService accounts;
    private final GitHubAccountRepository accountRepo;
    private final GitHubClient github;
    private final CommitRepository commits;
    private final TaskService tasks;
    private final TeamLookup teams;
    private final TransactionTemplate tx;
    private final BranchPolicy policy;

    public CodeGitService(CodeDocRepository docs, CodeService code, LiveDocService live, TeamRepoRepository repos,
                          GitHubAccountService accounts, GitHubAccountRepository accountRepo, GitHubClient github,
                          CommitRepository commits, TaskService tasks, TeamLookup teams,
                          PlatformTransactionManager txManager, BranchPolicy policy) {
        this.docs = docs;
        this.code = code;
        this.live = live;
        this.repos = repos;
        this.accounts = accounts;
        this.accountRepo = accountRepo;
        this.github = github;
        this.commits = commits;
        this.tasks = tasks;
        this.teams = teams;
        this.tx = new TransactionTemplate(txManager);
        this.policy = policy;
    }

    // ── 불러오기 ──────────────────────────────────────────────

    public CodeGitDtos.PullResult pull(long teamId, long repoId, String branch, long userId) {
        CodeService.Workspace ws = code.workspace(teamId, repoId, branch, userId);
        TeamRepoRepository.TeamRepo repo = repos.find(teamId, repoId).orElseThrow();
        String token = accounts.token(userId);
        String full = repo.fullName();

        String head = github.branchHead(token, full, ws.branch());
        if (head == null) {
            throw new BusinessException(ErrorCode.GITHUB_EMPTY_REPO,
                    "GitHub 에 '" + ws.branch() + "' 브랜치가 없거나 빈 저장소예요. GitHub 에서 README 를 하나 만든 뒤 다시 불러와 주세요");
        }
        String synced = repos.headSha(repoId, ws.branch()).orElse(null);
        List<CodeDocRepository.Doc> before = docs.all(ws.teamId(), ws.repoId(), ws.branch());
        List<CodeDocRepository.Doc> unauthored = unauthoredChanges(before);
        if (head.equals(synced) && !before.isEmpty() && unauthored.isEmpty()) {
            return new CodeGitDtos.PullResult(head, true, 0, 0, 0, 0, 0, List.of(), List.of());
        }

        // 1) GitHub 파일 목록과 받아야 할 내용 (DB 잠금 없이)
        List<GitHubClient.RemoteFile> remoteAll = github.listFiles(token, full, head);
        Map<String, CodeDocRepository.Doc> local = before.stream()
                .collect(Collectors.toMap(CodeDocRepository.Doc::path, Function.identity()));
        Map<String, String> unread = new HashMap<>(); // 여기로 못 가져온 파일: 경로 → GitHub 의 지문
        Map<String, GitHubClient.RemoteFile> remote = new LinkedHashMap<>();
        for (GitHubClient.RemoteFile f : remoteAll) {
            if (f.size() > MAX_IMPORT || isBinaryPath(f.path()) || f.path().length() > MAX_PATH) {
                unread.put(f.path(), f.sha());
            } else {
                remote.put(f.path(), f);
            }
        }
        Set<String> need = new LinkedHashSet<>();
        Set<String> baseShas = new HashSet<>();
        Map<String, String> bases = new HashMap<>();
        Set<String> repair = importArtifacts(unauthored, remote);
        need.addAll(repair);
        for (GitHubClient.RemoteFile f : remote.values()) {
            CodeDocRepository.Doc d = local.get(f.path());
            if (d == null || !f.sha().equals(d.baseSha())) {
                need.add(f.path());
                if (d != null && d.baseSha() != null) {
                    if (changedHere(d)) {
                        baseShas.add(d.baseSha());
                    } else {
                        bases.put(d.baseSha(), d.content()); // 받는 동안 고쳐져도 이것을 공통 조상으로 합쳐요
                    }
                }
            }
        }
        Map<String, String> contents = fetch(token, full, head, need, remote);
        for (String sha : baseShas) {
            if (bases.containsKey(sha)) {
                continue;
            }
            try {
                String text = github.blobText(token, full, sha);
                if (text != null) {
                    bases.put(sha, text);
                }
            } catch (GitHubException e) {
                // GitHub 에서 아주 없어진 옛 내용은 빼 둬요 (apply 가 충돌로 남겨요). 잠깐의 오류면 불러오기를 다시 하게 해요
                if (!e.notFound()) {
                    throw e;
                }
            }
        }
        need.stream().filter(p -> !contents.containsKey(p)) // UTF-8 글자가 아닌 파일
                .forEach(p -> unread.put(p, Objects.requireNonNull(remote.get(p)).sha()));
        Set<String> remotePaths = remoteAll.stream().map(GitHubClient.RemoteFile::path).collect(Collectors.toSet());

        // 2) 한 번에 넣기
        return tx.execute(status -> {
            docs.lockBranch(repoId, ws.branch());
            // 받는 동안 다른 불러오기·커밋이 끝났으면, 예전 것을 덮어써 되돌리지 않게 멈춰요
            if (!Objects.equals(repos.headSha(repoId, ws.branch()).orElse(null), synced)) {
                throw new BusinessException(ErrorCode.GITHUB_AHEAD, "그사이 다른 팀원이 불러오거나 커밋했어요. 다시 불러와 주세요");
            }
            return apply(ws, repo, head, remote, remotePaths, contents, bases, repair, userId, unread);
        });
    }

    /**
     * 예전 버그로 "바뀜" 으로 잘못 남았을 수 있는 파일: 고친 사람이 없는데 GitHub 쪽은 그대로예요.
     * (CP949 파일이 � 로 깨졌거나, zip 의 CRLF 줄바꿈을 받은 경우). 다시 받아서 {@link #isImportArtifact} 로 확인해요.
     */
    private Set<String> importArtifacts(List<CodeDocRepository.Doc> unauthored, Map<String, GitHubClient.RemoteFile> remote) {
        Set<String> out = new LinkedHashSet<>();
        for (CodeDocRepository.Doc d : unauthored) {
            GitHubClient.RemoteFile f = remote.get(d.path());
            if (f != null && f.sha().equals(d.baseSha())) {
                out.add(d.path()); // GitHub 쪽은 그대로인데 여기 내용만 달라요 → 다시 받아요
            }
        }
        return out;
    }

    /** 바뀜으로 보이는데 고친 사람이 없고, 예전 버그의 흔적(� 나 CR)이 있는 파일 */
    private List<CodeDocRepository.Doc> unauthoredChanges(List<CodeDocRepository.Doc> before) {
        List<CodeDocRepository.Doc> suspects = before.stream()
                .filter(d -> !d.deleted() && d.baseSha() != null && !d.baseSha().equals(d.contentSha())
                        && (d.content().indexOf('\uFFFD') >= 0 || d.content().indexOf('\r') >= 0))
                .toList();
        if (suspects.isEmpty()) {
            return List.of();
        }
        Map<Long, List<Long>> authors = docs.authors(suspects.stream().map(CodeDocRepository.Doc::id).toList());
        return suspects.stream().filter(d -> !authors.containsKey(d.id())).toList();
    }

    /**
     * 정말 예전 버그의 흔적인지. 아니면 사용자의 변경이라 되돌리지 않아요. d 는 잠그고 읽은 값이어야 해요.
     *
     * @param rc GitHub 의 내용. UTF-8 글자가 아니면 null
     */
    private boolean isImportArtifact(CodeDocRepository.Doc d, GitHubClient.RemoteFile f, String rc) {
        if (d.deleted() || !f.sha().equals(d.baseSha()) || d.baseSha().equals(d.contentSha())
                || d.liveSeq() != d.savedSeq() || !docs.authors(List.of(d.id())).isEmpty()) {
            return false;
        }
        return rc == null ? d.content().indexOf('\uFFFD') >= 0
                : rc.replace("\r\n", "\n").equals(d.content().replace("\r\n", "\n"));
    }

    private CodeGitDtos.PullResult apply(CodeService.Workspace ws, TeamRepoRepository.TeamRepo repo, String head,
                                         Map<String, GitHubClient.RemoteFile> remote, Set<String> remotePaths,
                                         Map<String, String> contents, Map<String, String> bases,
                                         Set<String> repair, long userId, Map<String, String> unread) {
        String theirsLabel = "GitHub " + ws.branch();
        String oursLabel = "Orbit 작업 중";
        int added = 0, updated = 0, merged = 0, removed = 0;
        List<CodeGitDtos.Note> conflicts = new ArrayList<>();
        List<CodeGitDtos.Note> notes = new ArrayList<>();
        List<Long> matched = new ArrayList<>(); // GitHub 과 다시 맞춘 파일
        Map<String, CodeDocRepository.Doc> local = docs.all(ws.teamId(), ws.repoId(), ws.branch()).stream()
                .collect(Collectors.toMap(CodeDocRepository.Doc::path, Function.identity()));

        for (GitHubClient.RemoteFile f : remote.values()) {
            String rc = contents.get(f.path());
            CodeDocRepository.Doc d = local.get(f.path());
            if (d != null) {
                d = docs.lock(d.id()).orElse(null); // 받아 오는 동안 바뀌었을 수 있어서 다시 읽어요
            }
            if (d != null && repair.contains(f.path()) && isImportArtifact(d, f, rc)) {
                if (rc != null) {
                    reset(d, rc, f.sha(), userId);
                    notes.add(new CodeGitDtos.Note(f.path(), "아무도 고치지 않았는데 바뀜으로 보이던 파일을 GitHub 내용으로 되돌렸어요"));
                } else {
                    docs.delete(d.id()); // UTF-8 글자가 아니라 여기서 다루지 않는 파일 (예: CP949 .bat)
                    live.announceGone(d.id());
                    notes.add(new CodeGitDtos.Note(f.path(), "UTF-8 글자가 아닌 파일이라 실시간 코딩에서 뺐어요 (GitHub 의 파일은 그대로예요)"));
                }
                updated++;
                continue;
            }
            if (d != null && f.sha().equals(d.baseSha())) {
                continue; // GitHub 쪽은 그대로
            }
            if (rc == null) {
                continue; // 못 받은 파일 (글자가 아니거나 너무 큼)
            }
            if (d == null) {
                docs.insert(ws.teamId(), ws.repoId(), ws.branch(), f.path(), rc, f.sha(), userId);
                added++;
            } else if (f.sha().equals(d.contentSha()) && !d.deleted()) {
                docs.committed(d.id(), f.sha()); // 여기서 고친 내용이 GitHub 과 똑같아졌어요
                matched.add(d.id());
            } else if (!changedHere(d)) {
                reset(d, rc, f.sha(), userId);
                matched.add(d.id());
                updated++;
            } else if (d.deleted()) {
                reset(d, rc, f.sha(), userId);
                matched.add(d.id());
                updated++;
                notes.add(new CodeGitDtos.Note(f.path(), "여기서 지운 파일이 GitHub 에서 바뀌어서 GitHub 내용으로 되살렸어요"));
            } else {
                String base = d.baseSha() == null ? "" : bases.get(d.baseSha());
                Merge3.Result r = base == null ? Merge3.conflict(d.content(), rc, oursLabel, theirsLabel)
                        : Merge3.merge(base, d.content(), rc, oursLabel, theirsLabel);
                reset(d, r.text, f.sha(), userId);
                matched.add(d.id());
                if (r.clean()) {
                    merged++;
                } else {
                    conflicts.add(new CodeGitDtos.Note(f.path(), "같은 곳을 양쪽에서 고쳤어요 (" + r.conflicts + "곳). 충돌 표시를 정리해 주세요"));
                }
            }
        }
        // GitHub 에서 바뀌었는데 여기로 못 가져온 파일. 옛 내용을 최신인 것처럼 두지 않아요 (커밋은 commitFiles 가 막아요)
        for (CodeDocRepository.Doc seen : local.values()) {
            String sha = unread.get(seen.path());
            CodeDocRepository.Doc d = sha == null ? null : docs.lock(seen.id()).orElse(null);
            if (d == null || sha.equals(d.baseSha())) {
                continue;
            }
            if (changedHere(d) || d.liveSeq() > d.savedSeq()) {
                notes.add(new CodeGitDtos.Note(d.path(), "GitHub 의 새 내용이 너무 크거나 글자가 아니라서 못 가져왔어요. 여기서 고친 내용은 남겼지만 커밋할 수는 없어요"));
            } else {
                docs.delete(d.id());
                live.announceGone(d.id());
                removed++;
                notes.add(new CodeGitDtos.Note(d.path(), "GitHub 의 새 내용이 너무 크거나 글자가 아니라서 실시간 코딩에서 뺐어요 (GitHub 의 파일은 그대로예요)"));
            }
        }
        // GitHub 에서 지워진 파일
        for (CodeDocRepository.Doc seen : local.values()) {
            if (seen.baseSha() == null || remotePaths.contains(seen.path())) {
                continue;
            }
            CodeDocRepository.Doc d = docs.lock(seen.id()).orElse(null); // 그사이 편집·저장됐을 수 있어요
            if (d == null || d.baseSha() == null) {
                continue;
            }
            if (d.deleted() || !changedHere(d)) {
                requireNotTyping(d);
                docs.delete(d.id());
                live.announceGone(d.id());
                removed++;
            } else {
                docs.committed(d.id(), null);
                notes.add(new CodeGitDtos.Note(d.path(), "GitHub 에서 지워진 파일이에요. 여기서 고친 내용은 새 파일로 남겼어요"));
            }
        }
        clearSettledAuthors(matched); // 남은 변경이 없는데 다음 커밋의 공동 작성자로 들어가지 않게 해요
        repos.saveHead(repo.id(), ws.branch(), head);
        code.filesChanged(ws);
        return new CodeGitDtos.PullResult(head, false, added, updated, merged, removed, unread.size(), conflicts, notes);
    }

    // ── 커밋 화면 ─────────────────────────────────────────────

    public CodeGitDtos.Changes changes(long teamId, long repoId, String branch, long userId) {
        CodeService.Workspace ws = code.workspace(teamId, repoId, branch, userId);
        TeamRepoRepository.TeamRepo repo = repos.find(teamId, repoId).orElseThrow();
        List<CodeDocRepository.Meta> list = docs.list(ws.teamId(), ws.repoId(), ws.branch()).stream()
                .filter(m -> m.status() != null).toList();
        Map<Long, List<Long>> authors = docs.authors(list.stream().map(CodeDocRepository.Meta::id).toList());
        Map<Long, TeamLookup.UserBrief> users = teams.users(ws.teamId(), authors.values().stream().flatMap(List::stream).distinct().toList());
        List<CodeGitDtos.Change> changes = list.stream().map(m -> new CodeGitDtos.Change(m.id(), m.path(), m.status(),
                m.conflict(), m.editing(),
                authors.getOrDefault(m.id(), List.of()).stream().filter(users::containsKey)
                        .map(id -> new CodeGitDtos.Person(id, users.get(id).name())).toList())).toList();

        String synced = repos.headSha(repoId, ws.branch()).orElse(null);
        String token = accounts.tokenOrNull(userId);
        String remote = null;
        boolean canPush = false;
        if (token != null) {
            try {
                remote = github.branchHead(token, repo.fullName(), ws.branch());
                GitHubClient.RepoInfo info = github.repo(token, repo.fullName());
                canPush = info != null && info.push();
            } catch (GitHubException e) {
                // GitHub 을 못 봐도 변경 목록은 보여 줘요
            }
        }
        boolean behind = remote != null && !remote.equals(synced);
        return new CodeGitDtos.Changes(ws.branch(), synced, remote, behind, token != null, canPush, changes,
                policy.isProtected(repo, ws.branch()));
    }

    // ── 커밋 ──────────────────────────────────────────────────

    public CodeGitDtos.CommitResult commit(long teamId, long repoId, CodeGitDtos.CommitRequest req, long userId) {
        CodeService.Workspace ws = code.workspace(teamId, repoId, req.branch(), userId);
        TeamRepoRepository.TeamRepo repo = repos.find(teamId, repoId).orElseThrow();
        policy.requireWritable(repo, ws.branch());
        String token = accounts.token(userId);
        String full = repo.fullName();
        GitHubClient.RepoInfo info = github.repo(token, full);
        if (info == null || !info.push()) {
            throw new BusinessException(ErrorCode.GITHUB_NO_PUSH);
        }
        String remote = github.branchHead(token, full, ws.branch());
        if (remote == null) {
            throw new BusinessException(ErrorCode.GITHUB_EMPTY_REPO);
        }
        String synced = repos.headSha(repoId, ws.branch()).orElse(null);
        if (!remote.equals(synced)) {
            throw new BusinessException(ErrorCode.GITHUB_AHEAD);
        }

        Set<Long> pick = req.docIds() == null || req.docIds().isEmpty() ? null : new HashSet<>(req.docIds());
        List<CodeDocRepository.Doc> selected = docs.all(ws.teamId(), ws.repoId(), ws.branch()).stream()
                .filter(d -> d.status() != null && (pick == null || pick.contains(d.id()))).toList();
        if (req.picked() != null) {
            requireAsPicked(req.picked(), selected);
        }
        if (selected.isEmpty()) {
            throw new BusinessException(ErrorCode.NOTHING_TO_COMMIT);
        }
        List<String> conflicted = selected.stream().filter(d -> !d.deleted() && d.conflict()).map(CodeDocRepository.Doc::path).toList();
        if (!conflicted.isEmpty()) {
            throw new BusinessException(ErrorCode.CODE_CONFLICT_UNRESOLVED,
                    ErrorCode.CODE_CONFLICT_UNRESOLVED.message() + ": " + String.join(", ", conflicted));
        }

        List<Long> ids = selected.stream().map(CodeDocRepository.Doc::id).toList();
        Map<Long, Integer> edits = commits.edits(ids);
        List<Long> coIds = edits.keySet().stream().filter(id -> id != userId).toList();
        List<String> trailers = coAuthorTrailers(ws.teamId(), coIds);
        Map<Long, TeamLookup.UserBrief> names = teams.users(ws.teamId(), coIds);
        String message = req.message().trim() + (trailers.isEmpty() ? "" : "\n\n" + String.join("\n", trailers));

        List<GitHubClient.FileChange> changes = selected.stream()
                .map(d -> new GitHubClient.FileChange(d.path(), d.deleted() ? null : d.content(), d.baseSha())).toList();
        String sha;
        try {
            sha = github.commitFiles(token, full, ws.branch(), remote, changes, message);
        } catch (GitHubException e) {
            if (e.status() == 422 || e.status() == 409) {
                throw new BusinessException(ErrorCode.GITHUB_AHEAD);
            }
            throw e;
        }
        String login = accountRepo.find(userId).map(GitHubAccountRepository.Account::login).orElse(null);
        return tx.execute(status -> {
            docs.lockBranch(repoId, ws.branch());
            // 이미 GitHub 에 올라갔으니 기록은 남겨요. 그사이 더 새 것을 불러왔으면 head 는 되돌리지 않아요
            boolean headUnchanged = Objects.equals(repos.headSha(repoId, ws.branch()).orElse(null), synced);
            return afterCommit(ws, repo, sha, headUnchanged, req.message().trim(), selected, edits, names, userId, login);
        });
    }

    /** 고른 뒤에 지웠거나 이름을 바꿨으면 멈춰요. 본문은 견주지 않아요 (같이 치는 동안 커밋이 계속 막혀요) */
    private static void requireAsPicked(List<CodeGitDtos.Picked> picked, List<CodeDocRepository.Doc> selected) {
        Map<Long, CodeDocRepository.Doc> now = selected.stream()
                .collect(Collectors.toMap(CodeDocRepository.Doc::id, Function.identity()));
        List<String> moved = picked.stream().filter(p -> {
            CodeDocRepository.Doc d = now.get(p.id());
            return d == null || !d.path().equals(p.path()) || !Objects.equals(d.status(), p.status());
        }).map(CodeGitDtos.Picked::path).toList();
        if (!moved.isEmpty()) {
            throw new BusinessException(ErrorCode.CODE_CHANGES_MOVED,
                    "고르는 동안 바뀐 파일이 있어요: " + String.join(", ", moved) + ". 목록을 다시 확인해 주세요");
        }
    }

    private CodeGitDtos.CommitResult afterCommit(CodeService.Workspace ws, TeamRepoRepository.TeamRepo repo, String sha,
                                                 boolean moveHead, String message, List<CodeDocRepository.Doc> selected,
                                                 Map<Long, Integer> edits, Map<Long, TeamLookup.UserBrief> names,
                                                 long userId, String login) {
        Set<Long> rows = selected.stream().map(CodeDocRepository.Doc::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        // 그사이 불러오기가 끝났으면 기준(base)은 불러오기가 맞춰 놓았어요. 옛 지문으로 되돌리지 않아요
        if (moveHead) {
            for (CodeDocRepository.Doc d : selected) {
                Long now = applyCommitted(ws, d, userId);
                if (now != null) {
                    rows.add(now); // 그사이 같은 경로에 다시 만든 파일
                }
            }
        }
        clearSettledAuthors(rows);
        if (moveHead) {
            repos.saveHead(repo.id(), ws.branch(), sha);
        }

        long commitId = commits.insertCommit(repo.id(), sha, message, userId, login, ws.branch());
        edits.forEach((uid, n) -> commits.addCoauthor(commitId, uid, n));

        String commitUrl = "https://github.com/" + repo.fullName() + "/commit/" + sha;
        // "closes #N" 은 바로 완료가 아니라 제출(검토 중)이 돼요. 팀장·관리자가 검토해서 승인해요.
        // 내가 맡았거나 담당자가 없는 카드만 제출하고, 다른 사람이 맡은 카드에는 커밋만 이어 둬요
        List<Integer> closed = new ArrayList<>();
        List<Integer> linked = new ArrayList<>();
        Set<Integer> closeNumbers = closeNumbers(message);
        List<CommitRepository.TaskRef> refs = refNumbers(message).stream()
                .flatMap(n -> commits.taskByNumber(ws.teamId(), n).stream()).toList();
        tasks.lockForCommit(ws.teamId(), userId, refs.stream().map(CommitRepository.TaskRef::id).toList());
        for (CommitRepository.TaskRef t : refs) {
            int number = t.number();
            boolean close = closeNumbers.contains(number);
            commits.linkTask(commitId, t.id(), close ? "CLOSE" : "REF");
            if (close && !t.done() && tasks.submitFromCommit(ws.teamId(), t.id(), userId, commitUrl, message)) {
                closed.add(number);
                continue;
            }
            linked.add(number);
        }
        code.filesChanged(ws);
        List<String> co = names.values().stream().map(TeamLookup.UserBrief::name).toList();
        return new CodeGitDtos.CommitResult(sha, commitUrl,
                selected.size(), co, closed, linked);
    }

    /**
     * 커밋한 것은 "경로의 내용"이에요. 올리는 동안 이름 바꾸기·지우기·다시 만들기가 있었을 수 있어서,
     * 지금 그 경로에 있는 파일에 반영해요.
     *
     * @param committed 올린 그때의 파일
     * @return 반영한 파일의 id. 남은 파일이 없으면 null
     */
    private Long applyCommitted(CodeService.Workspace ws, CodeDocRepository.Doc committed, long userId) {
        // 올린 내용의 지문. 지운 파일이면 null
        String remote = committed.deleted() ? null : committed.contentSha();
        CodeDocRepository.Doc now = docs.findByPath(ws.teamId(), ws.repoId(), ws.branch(), committed.path())
                .flatMap(x -> docs.lock(x.id())).orElse(null);
        if (now == null) {
            if (remote != null) {
                // GitHub 에는 있는데 여기에는 없어요: 다음 커밋에서 지우게 표시를 남겨요
                long tomb = docs.insert(ws.teamId(), ws.repoId(), ws.branch(), committed.path(), "", remote, userId);
                docs.markDeleted(tomb, userId);
            }
        } else if (remote == null && now.deleted()) {
            docs.delete(now.id());
        } else {
            // 그사이 더 고쳤으면 그 부분은 계속 "고침"으로, 다시 만들었으면 "새 파일"로 보여요
            docs.committed(now.id(), remote);
            return now.id();
        }
        return null;
    }

    /** 남은 변경이 없는 파일만 고친 사람을 지워요 */
    private void clearSettledAuthors(Collection<Long> ids) {
        docs.clearAuthors(ids.stream().filter(id -> docs.lock(id)
                .filter(d -> !d.deleted() && Objects.equals(d.baseSha(), d.contentSha()) && d.liveSeq() == d.savedSeq())
                .isPresent()).toList());
    }

    // ── 도우미 ────────────────────────────────────────────────

    /** 여기서 고쳤는지 (새 파일·고침·지움) */
    static boolean changedHere(CodeDocRepository.Doc d) {
        return d.deleted() || d.baseSha() == null || !d.baseSha().equals(d.contentSha());
    }

    static boolean isBinaryPath(String path) {
        int dot = path.lastIndexOf('.');
        int slash = path.lastIndexOf('/');
        if (dot <= slash + 1) {
            return false;
        }
        return BINARY.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    static Set<Integer> closeNumbers(String message) {
        Set<Integer> out = new LinkedHashSet<>();
        Matcher m = CLOSE.matcher(message);
        while (m.find()) {
            String n = m.group(1) != null ? m.group(1) : m.group(2);
            parse(n).ifPresent(out::add);
        }
        return out;
    }

    static Set<Integer> refNumbers(String message) {
        Set<Integer> out = new LinkedHashSet<>();
        Matcher m = REF.matcher(message);
        while (m.find()) {
            parse(m.group(1)).ifPresent(out::add);
        }
        return out;
    }

    private static java.util.Optional<Integer> parse(String s) {
        try {
            return java.util.Optional.of(Integer.parseInt(s));
        } catch (NumberFormatException e) {
            return java.util.Optional.empty();
        }
    }

    /** Co-authored-by 줄. GitHub 을 연결한 사람은 GitHub 의 noreply 주소로, 아니면 Orbit 가입 이메일로 */
    private List<String> coAuthorTrailers(long teamId, List<Long> userIds) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        Map<Long, GitHubAccountRepository.Account> acc = accountRepo.findAll(userIds).stream()
                .collect(Collectors.toMap(GitHubAccountRepository.Account::userId, Function.identity()));
        Map<Long, TeamLookup.UserBrief> names = teams.users(teamId, userIds);
        Map<Long, String> emails = commits.emails(userIds);
        List<String> out = new ArrayList<>();
        for (Long id : userIds) {
            TeamLookup.UserBrief u = names.get(id);
            if (u == null) {
                continue;
            }
            GitHubAccountRepository.Account a = acc.get(id);
            String email = a != null && a.githubId() > 0
                    ? a.githubId() + "+" + a.login() + "@users.noreply.github.com"
                    : emails.get(id);
            if (email != null) {
                out.add("Co-authored-by: " + u.name().replaceAll("[<>\\n]", "") + " <" + email + ">");
            }
        }
        return out;
    }

    private void reset(CodeDocRepository.Doc d, String content, String baseSha, long userId) {
        requireNotTyping(d);
        String rev = docs.replace(d.id(), content, baseSha, false, userId);
        live.announceReset(d.id(), rev);
    }

    /**
     * 친 글자가 아직 저장 전이면, 내용을 갈아 끼우거나 지우지 않고 불러오기 전체를 되돌려요.
     * 고친 사람이 저장하기 전에 나갔어도 그 파일을 열면 화면이 바로 저장해서 다시 불러올 수 있어요.
     * 보호 브랜치는 열어도 저장할 수 없어서, 방금 친 것만 기다려요 (불러오기가 계속 막히지 않게)
     */
    private void requireNotTyping(CodeDocRepository.Doc d) {
        if (d.deleted() || d.liveSeq() <= d.savedSeq()) {
            return;
        }
        boolean typing = docs.editedWithin(d.id(), TYPING_SECONDS);
        if (!typing && !code.isProtected(d.repoId(), d.branch())) {
            throw new BusinessException(ErrorCode.GITHUB_AHEAD,
                    "'" + d.path() + "' 에 아직 저장되지 않은 편집이 있어요. 그 파일을 열어 '저장됨' 이 보이면 다시 불러와 주세요");
        }
        if (typing) {
            throw new BusinessException(ErrorCode.GITHUB_AHEAD,
                    "'" + d.path() + "' 를 지금 편집하고 있어요. 잠시 뒤 다시 불러와 주세요");
        }
    }

    private Map<String, String> fetch(String token, String full, String head, Set<String> need,
                                      Map<String, GitHubClient.RemoteFile> remote) {
        if (need.isEmpty()) {
            return new HashMap<>();
        }
        Map<String, String> out = new HashMap<>();
        Set<String> exact = new LinkedHashSet<>(need);
        if (need.size() > ZIP_AFTER) {
            Map<String, String> zip = github.zipTexts(token, full, head, need, MAX_IMPORT);
            // 값이 null = zip 에 있지만 글자가 아니거나 너무 큼. zip 에 아예 없는 경로(export-ignore)는 하나씩 받아요
            exact.removeIf(p -> zip.containsKey(p) && zip.get(p) == null);
            zip.forEach((p, text) -> {
                // zip 은 줄바꿈이 바뀌어 올 수 있어서(.gitattributes eol=crlf), 지문이 GitHub 과 같은 것만 믿어요
                if (text != null && GitHubClient.blobSha(text).equals(Objects.requireNonNull(remote.get(p)).sha())) {
                    out.put(p, text);
                    exact.remove(p);
                }
            });
        }
        for (String p : exact) {
            String text = github.blobText(token, full, Objects.requireNonNull(remote.get(p)).sha());
            if (text != null) {
                out.put(p, text);
            }
        }
        return out;
    }
}

package com.orbit.code;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.github.BranchPolicy;
import com.orbit.github.TeamRepoRepository;
import com.orbit.team.TeamAccess;

/**
 * 실시간 코딩 파일 목록·만들기·이름 바꾸기·지우기.
 * 내용 편집은 {@link LiveDocService}, GitHub 불러오기·커밋은 {@link CodeGitService} 가 해요.
 */
@Service
public class CodeService {

    /** 파일 하나 최대 크기 (UTF-8 글자 수 기준으로 대략) */
    static final int MAX_CONTENT = 1_000_000;
    static final String NO_REPO_BRANCH = "main";
    private static final Pattern BRANCH = Pattern.compile("^[A-Za-z0-9._/\\-]{1,100}$");

    /** 작업 공간 = 팀 + 저장소(null 이면 팀 코드 공간) + 브랜치 */
    public record Workspace(long teamId, Long repoId, String branch) {
    }

    private final CodeDocRepository docs;
    private final TeamRepoRepository repos;
    private final TeamAccess teamAccess;
    private final TeamLookup teams;
    private final RealtimeRelay relay;
    private final BranchPolicy policy;

    public CodeService(CodeDocRepository docs, TeamRepoRepository repos, TeamAccess teamAccess, TeamLookup teams,
                       RealtimeRelay relay, BranchPolicy policy) {
        this.docs = docs;
        this.repos = repos;
        this.teamAccess = teamAccess;
        this.teams = teams;
        this.relay = relay;
        this.policy = policy;
    }

    @Transactional(readOnly = true)
    public List<CodeDtos.FileItem> list(long teamId, Long repoId, String branch, long userId) {
        Workspace ws = workspace(teamId, repoId, branch, userId);
        return items(docs.list(ws.teamId(), ws.repoId(), ws.branch()));
    }

    @Transactional
    public CodeDtos.FileItem create(long teamId, CodeDtos.CreateFileRequest req, long userId) {
        Workspace ws = workspace(teamId, req.repoId(), req.branch(), userId);
        requireWritable(ws.repoId(), ws.branch());
        String path = normalizePath(req.path());
        String content = req.content() == null ? "" : req.content();
        checkSize(content);
        docs.lockWorkspace(ws.teamId(), ws.repoId(), ws.branch());
        CodeDocRepository.Doc old = lockByPath(ws.teamId(), ws.repoId(), ws.branch(), path);
        long id;
        if (old != null) {
            if (!old.deleted()) {
                throw new BusinessException(ErrorCode.CODE_PATH_EXISTS);
            }
            // 지운 표시만 남은 파일(GitHub 에 있음)이면 되살려요
            docs.replace(old.id(), content, old.baseSha(), false, userId);
            id = old.id();
        } else {
            try {
                id = docs.insert(ws.teamId(), ws.repoId(), ws.branch(), path, content, null, userId);
            } catch (DuplicateKeyException e) {
                throw new BusinessException(ErrorCode.CODE_PATH_EXISTS);
            }
        }
        docs.ensureAuthor(id, userId);
        filesChanged(ws);
        return item(id);
    }

    /**
     * 이름(경로) 바꾸기. GitHub 에 있던 파일이면 git 처럼 "옛 경로 지우기 + 새 경로 추가"가 돼요:
     * 옛 경로에 지운 표시를 남기고, 이 파일은 새 파일(A)이 돼요.
     */
    @Transactional
    public CodeDtos.FileItem rename(long docId, String newPath, long userId) {
        CodeDocRepository.Doc d = lockForChange(docId, userId);
        String path = normalizePath(newPath);
        if (path.equals(d.path())) {
            return item(docId);
        }
        CodeDocRepository.Doc target = lockByPath(d.teamId(), d.repoId(), d.branch(), path);
        if (target != null && !target.deleted()) {
            throw new BusinessException(ErrorCode.CODE_PATH_EXISTS);
        }
        if (target != null) {
            docs.delete(target.id()); // 지운 표시만 있던 경로로 되돌아가요
        }
        try {
            docs.rename(docId, path, userId);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.CODE_PATH_EXISTS);
        }
        // 새 경로의 GitHub 내용: 지운 표시가 있었으면 그 내용, 아니면 아직 없음(새 파일)
        docs.committed(docId, target == null ? null : target.baseSha());
        if (d.baseSha() != null) {
            long tomb = docs.insert(d.teamId(), d.repoId(), d.branch(), d.path(), "", d.baseSha(), userId);
            docs.markDeleted(tomb, userId);
        }
        docs.ensureAuthor(docId, userId);
        filesChanged(new Workspace(d.teamId(), d.repoId(), d.branch()));
        return item(docId);
    }

    /** 지우기. GitHub 에 없는 새 파일은 바로 지우고, 있던 파일은 커밋할 때 지우도록 표시만 해요 */
    @Transactional
    public void delete(long docId, long userId) {
        CodeDocRepository.Doc d = lockForChange(docId, userId);
        if (d.baseSha() == null) {
            docs.delete(docId);
        } else {
            docs.markDeleted(docId, userId);
        }
        relay.toTopic("/topic/code/" + docId, Map.of("type", "gone"));
        filesChanged(new Workspace(d.teamId(), d.repoId(), d.branch()));
    }

    /** 권한을 확인한 뒤 작업 공간을 잠그고, 파일을 잠근 값으로 다시 읽어요 (그사이 불러오기·커밋이 끝났을 수 있어요) */
    private CodeDocRepository.Doc lockForChange(long docId, long userId) {
        CodeDocRepository.Doc seen = requireDoc(docId, userId);
        requireWritable(seen.repoId(), seen.branch());
        docs.lockWorkspace(seen.teamId(), seen.repoId(), seen.branch());
        return docs.lock(docId).filter(x -> !x.deleted())
                .orElseThrow(() -> new BusinessException(ErrorCode.CODE_FILE_NOT_FOUND));
    }

    private CodeDocRepository.Doc lockByPath(long teamId, Long repoId, String branch, String path) {
        return docs.findByPath(teamId, repoId, branch, path).flatMap(x -> docs.lock(x.id())).orElse(null);
    }

    // ── 다른 서비스에서 쓰는 것 ────────────────────────────────

    /** 팀원 확인 + 저장소·브랜치 확인 */
    public Workspace workspace(long teamId, Long repoId, String branch, long userId) {
        teamAccess.requireMember(teamId, userId);
        if (repoId == null) {
            return new Workspace(teamId, null, NO_REPO_BRANCH);
        }
        TeamRepoRepository.TeamRepo repo = repos.find(teamId, repoId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REPO_NOT_FOUND));
        String b = branch == null || branch.isBlank() ? repo.defaultBranch() : branch.trim();
        if (!BRANCH.matcher(b).matches() || b.contains("..")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "브랜치 이름이 올바르지 않아요.");
        }
        return new Workspace(teamId, repoId, BranchPolicy.checkRef(b));
    }

    /** 보호 브랜치(main·develop 등)면 편집 못 해요 */
    public void requireWritable(Long repoId, String branch) {
        if (policy.isProtected(repoId, branch)) {
            throw new BusinessException(ErrorCode.BRANCH_PROTECTED,
                    "'" + branch + "' 는 보호 브랜치라 직접 편집할 수 없어요. 새 브랜치를 만들어 작업한 뒤 PR 로 합쳐 주세요");
        }
    }

    public boolean isProtected(Long repoId, String branch) {
        return policy.isProtected(repoId, branch);
    }

    /** 팀원 확인 + 지우지 않은 파일 */
    public CodeDocRepository.Doc requireDoc(long docId, long userId) {
        CodeDocRepository.Doc d = docs.find(docId).filter(x -> !x.deleted())
                .orElseThrow(() -> new BusinessException(ErrorCode.CODE_FILE_NOT_FOUND));
        teamAccess.requireMember(d.teamId(), userId);
        return d;
    }

    /** 파일 트리를 다시 불러오라는 신호 */
    public void filesChanged(Workspace ws) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("type", "files");
        msg.put("repoId", ws.repoId());
        msg.put("branch", ws.branch());
        relay.toTopic("/topic/teams/" + ws.teamId() + "/code", msg);
    }

    public CodeDtos.FileItem item(long docId) {
        return items(List.of(docs.meta(docId).orElseThrow(() -> new BusinessException(ErrorCode.CODE_FILE_NOT_FOUND))))
                .getFirst();
    }

    List<CodeDtos.FileItem> items(List<CodeDocRepository.Meta> list) {
        // 한 번에 바꾸는 파일은 모두 같은 팀 것이에요
        Map<Long, TeamLookup.UserBrief> users = list.isEmpty() ? Map.of() : teams.users(list.getFirst().teamId(),
                list.stream().map(CodeDocRepository.Meta::updatedBy).filter(Objects::nonNull).distinct().toList());
        return list.stream().map(m -> new CodeDtos.FileItem(m.id(), m.repoId(), m.branch(), m.path(), m.status(),
                m.conflict(), m.editing(), m.updatedBy(),
                m.updatedBy() == null || users.get(m.updatedBy()) == null ? null : users.get(m.updatedBy()).name(),
                m.updatedAt())).toList();
    }

    static void checkSize(String content) {
        if (content != null && content.length() > MAX_CONTENT) {
            throw new BusinessException(ErrorCode.CODE_FILE_TOO_LARGE);
        }
    }

    /**
     * 경로 정리·검사: 앞뒤 공백·맨 앞 / 제거, \ · .. · 빈 칸 · 제어 문자 금지.
     * 예: " /src//App.jsx " 는 안 되고 "src/App.jsx" 는 돼요.
     */
    static String normalizePath(String raw) {
        String p = raw == null ? "" : raw.trim();
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        if (p.isEmpty() || p.length() > 400 || p.endsWith("/") || p.contains("\\") || p.contains("//")) {
            throw new BusinessException(ErrorCode.CODE_PATH_INVALID);
        }
        for (String seg : p.split("/")) {
            if (seg.isBlank() || seg.equals(".") || seg.equals("..") || seg.equalsIgnoreCase(".git")
                    || !seg.equals(seg.trim())) {
                throw new BusinessException(ErrorCode.CODE_PATH_INVALID);
            }
        }
        for (int i = 0; i < p.length(); i++) {
            if (Character.isISOControl(p.charAt(i))) {
                throw new BusinessException(ErrorCode.CODE_PATH_INVALID);
            }
        }
        return p;
    }
}

package com.orbit.code;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.github.GitHubClient;

/**
 * 실시간 코딩 파일 (code_documents) 과 동시 편집 변경 (code_live_updates), 고친 사람 (code_doc_authors).
 *
 * <p>작업 공간 = 팀 + 저장소(repo_id, null 이면 GitHub 없는 팀 코드 공간) + 브랜치.
 */
@Repository
public class CodeDocRepository {

    /** 파일 상태: A 새 파일 / M 고침 / D 지움 / null 그대로 (GitHub 과 같음) */
    static final String STATUS_SQL = """
            case when d.deleted then 'D' when d.base_sha is null then 'A'
                 when d.content_sha is distinct from d.base_sha then 'M' end""";

    /** 내용 없이 (목록용) */
    public record Meta(long id, long teamId, Long repoId, String branch, String path, String status,
                       boolean conflict, boolean editing, Long updatedBy, OffsetDateTime updatedAt) {
    }

    /** 내용까지 */
    public record Doc(long id, long teamId, Long repoId, String branch, String path, String content,
                      String contentSha, String baseSha, boolean deleted, boolean conflict,
                      String liveRev, long liveSeq, long savedSeq) {

        String status() {
            if (deleted) {
                return "D";
            }
            if (baseSha == null) {
                return "A";
            }
            return baseSha.equals(contentSha) ? null : "M";
        }
    }

    /** 동시 편집 세션 (편집기를 열 때 받는 것) */
    public record Live(String rev, String base, long seq, long savedSeq) {
    }

    public record Update(long seq, byte[] data) {
    }

    /** 한 문장으로 같이 읽은 세션 번호와 변경 */
    public record RevUpdates(String rev, List<Update> updates) {
    }

    private static final String META = """
            select d.id, d.team_id, d.repo_id, d.branch, d.path, %s as status, d.conflict,
                   (d.live_seq > d.saved_seq) as editing, d.updated_by, d.updated_at
              from code_documents d
            """.formatted(STATUS_SQL);

    private static final String DOC = """
            select id, team_id, repo_id, branch, path, content, content_sha, base_sha, deleted, conflict,
                   live_rev, live_seq, saved_seq
              from code_documents
            """;

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public CodeDocRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    // ── 파일 ──────────────────────────────────────────────────

    /** 작업 공간의 파일 (지운 것 포함, 경로 순) */
    public List<Meta> list(long teamId, Long repoId, String branch) {
        return jdbc.query(META + " where d.team_id = ? and d.repo_id is not distinct from ? and d.branch = ? order by d.path",
                CodeDocRepository::meta, teamId, repoId, branch);
    }

    public Optional<Meta> meta(long id) {
        return jdbc.query(META + " where d.id = ?", CodeDocRepository::meta, id).stream().findFirst();
    }

    public Optional<Doc> find(long id) {
        return jdbc.query(DOC + " where id = ?", CodeDocRepository::doc, id).stream().findFirst();
    }

    /** 잠그고 읽기 (쓰기 트랜잭션 안에서만) */
    public Optional<Doc> lock(long id) {
        return jdbc.query(DOC + " where id = ? for update", CodeDocRepository::doc, id).stream().findFirst();
    }

    public Optional<Doc> findByPath(long teamId, Long repoId, String branch, String path) {
        return jdbc.query(DOC + " where team_id = ? and repo_id is not distinct from ? and branch = ? and path = ?",
                CodeDocRepository::doc, teamId, repoId, branch, path).stream().findFirst();
    }

    /** 작업 공간의 파일 전부 (내용 포함). 불러오기·커밋에서 써요 */
    public List<Doc> all(long teamId, Long repoId, String branch) {
        return jdbc.query(DOC + " where team_id = ? and repo_id is not distinct from ? and branch = ? order by path",
                CodeDocRepository::doc, teamId, repoId, branch);
    }

    /** 파일이 있는 곳 (내용 없이 빠르게) */
    public record Place(long teamId, Long repoId, String branch) {
    }

    public Optional<Place> place(long id) {
        return jdbc.query("select team_id, repo_id, branch from code_documents where id = ?",
                (rs, i) -> new Place(rs.getLong(1), rs.getObject(2, Long.class), rs.getString(3)), id).stream().findFirst();
    }

    public Optional<Long> teamOf(long id) {
        return jdbc.query("select team_id from code_documents where id = ?", (rs, i) -> rs.getLong(1), id)
                .stream().findFirst();
    }

    public long insert(long teamId, Long repoId, String branch, String path, String content, String baseSha, Long userId) {
        Long id = jdbc.queryForObject("""
                insert into code_documents (team_id, repo_id, branch, path, content, content_sha, base_sha,
                                            live_rev, live_base, updated_by, conflict)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id
                """, Long.class, teamId, repoId, branch, path, content, GitHubClient.blobSha(content), baseSha,
                newRev(), content, userId, Merge3.hasMarkers(content));
        return id == null ? 0 : id;
    }

    /**
     * 서버가 내용을 통째로 바꿔요 (불러오기·되살리기). 동시 편집 세션도 새로 시작하고 쌓인 변경을 지워요.
     * 돌려주는 값: 새 세션 번호
     */
    public String replace(long id, String content, String baseSha, boolean deleted, Long userId) {
        String rev = newRev();
        jdbc.update("""
                update code_documents
                   set content = ?, content_sha = ?, base_sha = ?, deleted = ?, conflict = ?,
                       live_rev = ?, live_base = ?, live_seq = 0, saved_seq = 0,
                       updated_by = coalesce(?, updated_by), updated_at = now()
                 where id = ?
                """, content, GitHubClient.blobSha(content), baseSha, deleted, Merge3.hasMarkers(content),
                rev, content, userId, id);
        jdbc.update("delete from code_live_updates where document_id = ?", id);
        return rev;
    }

    /** 커밋이 끝난 파일: GitHub 내용이 지금 내용과 같아졌어요 */
    public void committed(long id, String contentSha) {
        jdbc.update("update code_documents set base_sha = ? where id = ?", contentSha, id);
    }

    public void rename(long id, String path, Long userId) {
        jdbc.update("update code_documents set path = ?, updated_by = ?, updated_at = now() where id = ?", path, userId, id);
    }

    /** 지운 표시 (GitHub 에 있는 파일이라 커밋할 때 지워야 해요) */
    public void markDeleted(long id, Long userId) {
        jdbc.update("update code_documents set deleted = true, conflict = false, updated_by = ?, updated_at = now() where id = ?",
                userId, id);
    }

    public void delete(long id) {
        jdbc.update("delete from code_documents where id = ?", id);
    }

    /** 같은 저장소·브랜치의 불러오기·커밋 반영을 한 번에 하나씩 (트랜잭션이 끝나면 풀려요. 다른 서버끼리도 돼요) */
    public void lockBranch(long repoId, String branch) {
        jdbc.query("select pg_advisory_xact_lock(?, ?)", (org.springframework.jdbc.core.RowCallbackHandler) rs -> { },
                Long.hashCode(repoId), branch.hashCode());
    }

    /**
     * 작업 공간의 파일 목록이 바뀌는 일(만들기·이름 바꾸기·지우기·불러오기·커밋 반영)을 한 번에 하나씩.
     * 잠금 순서는 늘 작업 공간 → 파일 행이에요
     */
    public void lockWorkspace(long teamId, Long repoId, String branch) {
        if (repoId != null) {
            lockBranch(repoId, branch);
            return;
        }
        jdbc.query("select pg_advisory_xact_lock(hashtext('orbit-code-team'), ?)",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> { }, Long.hashCode(teamId));
    }

    /** 브랜치마다 커밋 안 한 변경 수 (저장소 하나) */
    public Map<String, Integer> changeCounts(long repoId) {
        Map<String, Integer> out = new java.util.HashMap<>();
        jdbc.query("select d.branch, count(*) from code_documents d where d.repo_id = ? and (" + STATUS_SQL + ") is not null group by d.branch",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> out.put(rs.getString(1), rs.getInt(2)), repoId);
        return out;
    }

    /** 이 저장소에서 작업 공간이 있는 브랜치 */
    public List<String> localBranches(long repoId) {
        return jdbc.query("select distinct branch from code_documents where repo_id = ? order by branch",
                (rs, i) -> rs.getString(1), repoId);
    }

    /** 커밋하지 않았거나 아직 본문으로 저장되지 않은 파일 수. 파일 행을 잠가서, 끝날 때까지 더 고칠 수 없어요 */
    public int lockPending(long repoId, String branch) {
        List<Boolean> rows = jdbc.query("select (" + STATUS_SQL + ") is not null or d.live_seq > d.saved_seq"
                + " from code_documents d where d.repo_id = ? and d.branch = ? order by d.id for update",
                (rs, i) -> rs.getBoolean(1), repoId, branch);
        return (int) rows.stream().filter(b -> b).count();
    }

    /** 브랜치 작업 공간 지우기 (PR 을 합치고 브랜치를 지웠을 때). 지운 파일 id 들 */
    public List<Long> deleteWorkspace(long repoId, String branch) {
        List<Long> ids = jdbc.query("delete from code_documents where repo_id = ? and branch = ? returning id",
                (rs, i) -> rs.getLong(1), repoId, branch);
        jdbc.update("delete from code_branches where repo_id = ? and branch = ?", repoId, branch);
        return ids;
    }

    // ── 동시 편집 ─────────────────────────────────────────────

    public Optional<Live> live(long id) {
        return jdbc.query("select live_rev, live_base, live_seq, saved_seq from code_documents where id = ?",
                (rs, i) -> new Live(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4)), id)
                .stream().findFirst();
    }

    /**
     * 다음 변경 순번. 세션 번호(rev)가 다르면(서버가 새로 시작함) 비어 있어요.
     * 같은 파일 행을 잠그니까 서버가 여러 대여도 순번이 겹치지 않아요.
     */
    public Optional<Long> nextSeq(long id, String rev) {
        return jdbc.query("""
                update code_documents set live_seq = live_seq + 1
                 where id = ? and live_rev = ? and not deleted
                returning live_seq
                """, (rs, i) -> rs.getLong(1), id, rev).stream().findFirst();
    }

    public void insertUpdate(long id, long seq, byte[] data, long userId) {
        jdbc.update("insert into code_live_updates (document_id, seq, data, user_id) values (?, ?, ?, ?)", id, seq, data, userId);
    }

    public List<Update> updates(long id, long afterSeq) {
        return jdbc.query("select seq, data from code_live_updates where document_id = ? and seq > ? order by seq",
                (rs, i) -> new Update(rs.getLong(1), rs.getBytes(2)), id, afterSeq);
    }

    /** 세션 번호와 after 다음의 변경을 한 문장으로 읽어요 (따로 읽으면 그 사이 새 세션이 섞여요). 파일이 없으면 비어 있어요 */
    public Optional<RevUpdates> updatesWithRev(long id, long afterSeq) {
        return jdbc.query("""
                select d.live_rev, u.seq, u.data from code_documents d
                  left join code_live_updates u on u.document_id = d.id and u.seq > ?
                 where d.id = ? order by u.seq
                """, rs -> {
            if (!rs.next()) {
                return Optional.<RevUpdates>empty();
            }
            String rev = rs.getString(1);
            List<Update> out = new java.util.ArrayList<>();
            do {
                if (rs.getObject(2) != null) {
                    out.add(new Update(rs.getLong(2), rs.getBytes(3)));
                }
            } while (rs.next());
            return Optional.of(new RevUpdates(rev, out));
        }, afterSeq, id);
    }

    /** 마지막 변경이 DB 시계로 seconds 초 안에 들어왔는지 */
    public boolean editedWithin(long id, int seconds) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from code_live_updates
                                where document_id = ? and created_at > clock_timestamp() - make_interval(secs => ?))
                """, Boolean.class, id, seconds));
    }

    /** 마지막 변경이 들어온 때 (없으면 null) */
    public OffsetDateTime lastUpdateAt(long id) {
        return jdbc.query("select max(created_at) from code_live_updates where document_id = ?",
                (rs, i) -> rs.getObject(1, OffsetDateTime.class), id).stream().findFirst().orElse(null);
    }

    public int countUpdates(long id) {
        Integer n = jdbc.queryForObject("select count(*) from code_live_updates where document_id = ?", Integer.class, id);
        return n == null ? 0 : n;
    }

    /** seq 까지의 변경을 한 덩어리(전체 상태)로 줄여요 */
    public boolean compact(long id, long seq, byte[] state) {
        int n = jdbc.update("update code_live_updates set data = ? where document_id = ? and seq = ?", state, id, seq);
        if (n == 0) {
            return false;
        }
        jdbc.update("delete from code_live_updates where document_id = ? and seq < ?", id, seq);
        return true;
    }

    /**
     * 편집기가 보낸 내용을 저장해요. 세션이 같고, 이미 저장된 것보다 새것일 때만.
     * 저장했으면 true
     */
    public boolean save(long id, String rev, long seq, String content, long userId) {
        return jdbc.update("""
                update code_documents
                   set content = ?, content_sha = ?, conflict = ?, saved_seq = ?, updated_by = ?, updated_at = now()
                 where id = ? and live_rev = ? and ? > saved_seq and ? <= live_seq and not deleted
                """, content, GitHubClient.blobSha(content), Merge3.hasMarkers(content), seq, userId,
                id, rev, seq, seq) > 0;
    }

    /**
     * 동시 편집 세션을 지금 저장된 내용으로 새로 시작해요 (변경이 너무 많이 쌓였을 때).
     * 모두 저장된 상태(live_seq = saved_seq)이고 세션이 그대로일 때만. 돌려주는 값: 새 세션 번호
     */
    public Optional<String> restartLive(long id, String expectRev) {
        String rev = newRev();
        int n = jdbc.update("""
                update code_documents set live_rev = ?, live_base = content, live_seq = 0, saved_seq = 0
                 where id = ? and live_rev = ? and live_seq = saved_seq
                """, rev, id, expectRev);
        if (n == 0) {
            return Optional.empty();
        }
        jdbc.update("delete from code_live_updates where document_id = ?", id);
        return Optional.of(rev);
    }

    // ── 고친 사람 ─────────────────────────────────────────────

    public void addAuthor(long id, long userId) {
        jdbc.update("""
                insert into code_doc_authors (document_id, user_id, edits) values (?, ?, 1)
                on conflict (document_id, user_id) do update
                   set edits = code_doc_authors.edits + 1, last_edit_at = now()
                """, id, userId);
        jdbc.update("""
                insert into code_edit_stats (document_id, user_id, day, lines_edited) values (?, ?, current_date, 1)
                on conflict (document_id, user_id, day) do update set lines_edited = code_edit_stats.lines_edited + 1
                """, id, userId);
    }

    /** 고친 사람 기록이 없으면 넣어요 (통계는 올리지 않아요) */
    public void ensureAuthor(long id, long userId) {
        jdbc.update("insert into code_doc_authors (document_id, user_id, edits) values (?, ?, 1) on conflict do nothing",
                id, userId);
    }

    /** 파일마다 고친 사람 id (커밋 전까지 쌓여요) */
    public Map<Long, List<Long>> authors(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<Long>> out = new java.util.HashMap<>();
        named.query("select document_id, user_id from code_doc_authors where document_id in (:ids) order by edits desc",
                new MapSqlParameterSource("ids", ids),
                rs -> {
                    out.computeIfAbsent(rs.getLong(1), k -> new java.util.ArrayList<>()).add(rs.getLong(2));
                });
        return out;
    }

    public void clearAuthors(Collection<Long> ids) {
        if (!ids.isEmpty()) {
            named.update("delete from code_doc_authors where document_id in (:ids)", new MapSqlParameterSource("ids", ids));
        }
    }

    static String newRev() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private static Meta meta(ResultSet rs, int i) throws SQLException {
        return new Meta(rs.getLong("id"), rs.getLong("team_id"), rs.getObject("repo_id", Long.class),
                rs.getString("branch"), rs.getString("path"), rs.getString("status"), rs.getBoolean("conflict"),
                rs.getBoolean("editing"), rs.getObject("updated_by", Long.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private static Doc doc(ResultSet rs, int i) throws SQLException {
        return new Doc(rs.getLong("id"), rs.getLong("team_id"), rs.getObject("repo_id", Long.class),
                rs.getString("branch"), rs.getString("path"), rs.getString("content"), rs.getString("content_sha"),
                rs.getString("base_sha"), rs.getBoolean("deleted"), rs.getBoolean("conflict"),
                rs.getString("live_rev"), rs.getLong("live_seq"), rs.getLong("saved_seq"));
    }
}

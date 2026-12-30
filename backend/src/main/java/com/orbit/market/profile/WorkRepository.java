package com.orbit.market.profile;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** profile_works · profile_work_links · profile_work_files 읽고 쓰기 (V39) */
@Repository
public class WorkRepository {

    public record WorkRow(long id, long profileId, String title, String summary, String category, boolean isPublic,
                          int sortOrder, OffsetDateTime createdAt) {
    }

    public record LinkRow(long id, long workId, String title, String url, String kind) {
    }

    public record FileRow(long id, long workId, String name, String storageKey, long sizeBytes, String mimeType,
                          OffsetDateTime createdAt) {
    }

    private final JdbcTemplate jdbc;

    public WorkRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── 작업물 ───────────────────────────────────────────

    public long insert(long profileId, String title, String summary, String category, boolean isPublic, int sortOrder,
                       long userId) {
        return jdbc.queryForObject("""
                insert into profile_works (profile_id, title, summary, category, is_public, sort_order, created_by)
                values (?, ?, ?, ?, ?, ?, ?) returning id
                """, Long.class, profileId, title, summary, category, isPublic, sortOrder, userId);
    }

    public void update(long workId, String title, String summary, String category, boolean isPublic, int sortOrder) {
        jdbc.update("""
                update profile_works set title = ?, summary = ?, category = ?, is_public = ?, sort_order = ?,
                       updated_at = now()
                 where id = ?
                """, title, summary, category, isPublic, sortOrder, workId);
    }

    public void delete(long workId) {
        jdbc.update("delete from profile_works where id = ?", workId);
    }

    public Optional<WorkRow> find(long workId) {
        return jdbc.query("select * from profile_works where id = ?", (rs, i) -> row(rs), workId).stream().findFirst();
    }

    /** 한 프로필의 작업물 (순서 → 먼저 만든 순) */
    public List<WorkRow> ofProfile(long profileId, boolean publicOnly) {
        return jdbc.query("select * from profile_works where profile_id = ?" + (publicOnly ? " and is_public" : "")
                + " order by sort_order, id", (rs, i) -> row(rs), profileId);
    }

    /** 여러 프로필의 공개 작업물을 한 번에 (마켓 목록 카드용) */
    public List<WorkRow> publicOfProfiles(Collection<Long> profileIds) {
        if (profileIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("select * from profile_works where is_public and profile_id = any (?::bigint[])"
                + " order by profile_id, sort_order, id", (rs, i) -> row(rs), (Object) profileIds.toArray(Long[]::new));
    }

    private static WorkRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new WorkRow(rs.getLong("id"), rs.getLong("profile_id"), rs.getString("title"), rs.getString("summary"),
                rs.getString("category"), rs.getBoolean("is_public"), rs.getInt("sort_order"),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    // ── 링크 ─────────────────────────────────────────────

    /** 링크를 이 목록으로 바꿔요 (순서 = 목록 순서) */
    public void replaceLinks(long workId, List<LinkRow> links) {
        jdbc.update("delete from profile_work_links where work_id = ?", workId);
        int order = 0;
        for (LinkRow l : links) {
            jdbc.update("insert into profile_work_links (work_id, title, url, kind, sort_order) values (?, ?, ?, ?, ?)",
                    workId, l.title(), l.url(), l.kind(), order++);
        }
    }

    public Map<Long, List<LinkRow>> linksOf(Collection<Long> workIds) {
        Map<Long, List<LinkRow>> out = new LinkedHashMap<>();
        if (workIds.isEmpty()) {
            return out;
        }
        jdbc.query("select * from profile_work_links where work_id = any (?::bigint[]) order by work_id, sort_order, id",
                (java.sql.ResultSet rs) -> {
                    LinkRow l = new LinkRow(rs.getLong("id"), rs.getLong("work_id"), rs.getString("title"),
                            rs.getString("url"), rs.getString("kind"));
                    out.computeIfAbsent(l.workId(), k -> new ArrayList<>()).add(l);
                }, (Object) workIds.toArray(Long[]::new));
        return out;
    }

    // ── 파일 ─────────────────────────────────────────────

    public long insertFile(long workId, String name, String storageKey, long size, String mime) {
        return jdbc.queryForObject("""
                insert into profile_work_files (work_id, name, storage_key, size_bytes, mime_type)
                values (?, ?, ?, ?, ?) returning id
                """, Long.class, workId, name, storageKey, size, mime);
    }

    public Optional<FileRow> file(long fileId) {
        return jdbc.query("select * from profile_work_files where id = ?", (rs, i) -> fileRow(rs), fileId)
                .stream().findFirst();
    }

    public void deleteFile(long fileId) {
        jdbc.update("delete from profile_work_files where id = ?", fileId);
    }

    public int fileCount(long workId) {
        Integer n = jdbc.queryForObject("select count(*) from profile_work_files where work_id = ?", Integer.class, workId);
        return n == null ? 0 : n;
    }

    /** 작업물을 지우기 전에 저장소에서도 지울 파일 위치 */
    public List<String> storageKeysOf(long workId) {
        return jdbc.queryForList("select storage_key from profile_work_files where work_id = ?", String.class, workId);
    }

    public Map<Long, List<FileRow>> filesOf(Collection<Long> workIds) {
        Map<Long, List<FileRow>> out = new LinkedHashMap<>();
        if (workIds.isEmpty()) {
            return out;
        }
        jdbc.query("select * from profile_work_files where work_id = any (?::bigint[]) order by work_id, id",
                (java.sql.ResultSet rs) -> {
                    FileRow f = fileRow(rs);
                    out.computeIfAbsent(f.workId(), k -> new ArrayList<>()).add(f);
                }, (Object) workIds.toArray(Long[]::new));
        return out;
    }

    private static FileRow fileRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new FileRow(rs.getLong("id"), rs.getLong("work_id"), rs.getString("name"), rs.getString("storage_key"),
                rs.getLong("size_bytes"), rs.getString("mime_type"), rs.getObject("created_at", OffsetDateTime.class));
    }

    /** 이 작업물 파일을 볼 수 있는지 (공개 작업물이 공개 프로필에 있으면 누구나) */
    public boolean isPubliclyVisible(long workId) {
        Boolean ok = jdbc.queryForObject("""
                select exists (select 1 from profile_works w join market_profiles p on p.id = w.profile_id
                                where w.id = ? and w.is_public and p.is_public)
                """, Boolean.class, workId);
        return Boolean.TRUE.equals(ok);
    }
}

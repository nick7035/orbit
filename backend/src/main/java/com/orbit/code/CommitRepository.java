package com.orbit.code;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** 커밋 기록 (github_commits · commit_coauthors · commit_tasks) 과 커밋 메시지의 #번호 할 일 */
@Repository
public class CommitRepository {

    public record TaskRef(long id, int number, String title, boolean done) {
    }

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public CommitRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    public long insertCommit(long repoId, String sha, String message, long userId, String authorName, String branch) {
        Long id = jdbc.queryForObject("""
                insert into github_commits (repo_id, sha, message, author_user_id, author_name, branch, committed_at, committed_by)
                values (?, ?, ?, ?, ?, ?, now(), ?)
                on conflict (repo_id, sha) do update set message = excluded.message
                returning id
                """, Long.class, repoId, sha, message, userId, authorName, branch, userId);
        return id == null ? 0 : id;
    }

    public void addCoauthor(long commitId, long userId, int edits) {
        jdbc.update("""
                insert into commit_coauthors (commit_id, user_id, edited_lines) values (?, ?, ?)
                on conflict (commit_id, user_id) do update set edited_lines = excluded.edited_lines
                """, commitId, userId, edits);
    }

    public void linkTask(long commitId, long taskId, String action) {
        jdbc.update("""
                insert into commit_tasks (commit_id, task_id, action) values (?, ?, ?)
                on conflict (commit_id, task_id) do update set action = excluded.action
                """, commitId, taskId, action);
    }

    public Optional<TaskRef> taskByNumber(long teamId, int number) {
        return jdbc.query("""
                select t.id, t.number, t.title, c.is_done
                  from tasks t join task_columns c on c.id = t.column_id
                 where t.team_id = ? and t.number = ?
                """, (rs, i) -> new TaskRef(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getBoolean(4)),
                teamId, number).stream().findFirst();
    }

    /** 커밋 전까지 고친 횟수 (파일 여러 개 합계) */
    public Map<Long, Integer> edits(Collection<Long> docIds) {
        if (docIds.isEmpty()) {
            return Map.of();
        }
        return named.query("""
                select user_id, sum(edits)::int from code_doc_authors where document_id in (:ids) group by user_id
                """, new MapSqlParameterSource("ids", docIds), (rs, i) -> Map.entry(rs.getLong(1), rs.getInt(2)))
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** 공동 작성자 표시용 이메일 (GitHub 을 연결 안 한 사람) */
    public Map<Long, String> emails(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<Map.Entry<Long, String>> rows = named.query("select id, email from users where id in (:ids)",
                new MapSqlParameterSource("ids", userIds), (rs, i) -> Map.entry(rs.getLong(1), rs.getString(2)));
        return rows.stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}

package com.orbit.github;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 팀에 연결한 GitHub 저장소 (github_repos) 와 브랜치별 마지막 동기화 (code_branches) */
@Repository
public class TeamRepoRepository {

    public record TeamRepo(long id, long teamId, String owner, String name, String defaultBranch,
                           Long connectedBy, String headSha, OffsetDateTime syncedAt, String protectedRaw) {

        public String fullName() {
            return owner + "/" + name;
        }
    }

    private static final String SELECT = """
            select r.id, r.team_id, r.owner, r.name, r.default_branch, r.connected_by, b.head_sha, b.synced_at,
                   r.protected_branches
              from github_repos r
              left join code_branches b on b.repo_id = r.id and b.branch = r.default_branch
            """;

    private final JdbcTemplate jdbc;

    public TeamRepoRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<TeamRepo> list(long teamId) {
        return jdbc.query(SELECT + " where r.team_id = ? order by r.sort_order, r.id", TeamRepoRepository::map, teamId);
    }

    public Optional<TeamRepo> find(long teamId, long repoId) {
        return jdbc.query(SELECT + " where r.team_id = ? and r.id = ?", TeamRepoRepository::map, teamId, repoId)
                .stream().findFirst();
    }

    public Optional<TeamRepo> findById(long repoId) {
        return jdbc.query(SELECT + " where r.id = ?", TeamRepoRepository::map, repoId).stream().findFirst();
    }

    /** 보호 브랜치 바꾸기 (null 이면 기본값) */
    public void updateProtected(long repoId, String raw) {
        jdbc.update("update github_repos set protected_branches = ? where id = ?", raw, repoId);
    }

    /** 이 사람이 팀원인 모든 팀의 저장소 */
    public List<TeamRepo> listForUser(long userId) {
        return jdbc.query(SELECT + " join team_members m on m.team_id = r.team_id where m.user_id = ? order by r.id",
                TeamRepoRepository::map, userId);
    }

    public long insert(long teamId, String owner, String name, String defaultBranch, long connectedBy) {
        Long id = jdbc.queryForObject("""
                insert into github_repos (team_id, owner, name, default_branch, connected_by, sort_order)
                values (?, ?, ?, ?, ?, (select coalesce(max(sort_order), -1) + 1 from github_repos where team_id = ?))
                returning id
                """, Long.class, teamId, owner, name, defaultBranch, connectedBy, teamId);
        return id == null ? 0 : id;
    }

    public int delete(long teamId, long repoId) {
        return jdbc.update("delete from github_repos where team_id = ? and id = ?", teamId, repoId);
    }

    // ── 브랜치별 마지막으로 불러오거나 커밋한 GitHub 커밋 ─────────────

    public java.util.Set<String> syncedBranches(long repoId) {
        return new java.util.HashSet<>(jdbc.query("select branch from code_branches where repo_id = ?", (rs, i) -> rs.getString(1), repoId));
    }

    public Optional<String> headSha(long repoId, String branch) {
        return jdbc.query("select head_sha from code_branches where repo_id = ? and branch = ?",
                (rs, i) -> rs.getString(1), repoId, branch).stream().findFirst();
    }

    public void saveHead(long repoId, String branch, String headSha) {
        jdbc.update("""
                insert into code_branches (repo_id, branch, head_sha, synced_at) values (?, ?, ?, now())
                on conflict (repo_id, branch) do update set head_sha = excluded.head_sha, synced_at = now()
                """, repoId, branch, headSha);
        jdbc.update("update github_repos set last_synced_at = now() where id = ?", repoId);
    }

    private static TeamRepo map(ResultSet rs, int i) throws SQLException {
        return new TeamRepo(rs.getLong("id"), rs.getLong("team_id"), rs.getString("owner"), rs.getString("name"),
                rs.getString("default_branch"), rs.getObject("connected_by", Long.class), rs.getString("head_sha"),
                rs.getObject("synced_at", OffsetDateTime.class), rs.getString("protected_branches"));
    }
}

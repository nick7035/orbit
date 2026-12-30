package com.orbit.invite;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 팀 가입 QR 의 읽기 · 잠금 · 쓰기는 모두 여기(JdbcTemplate)로 해요.
 * JPA 와 섞으면 잠그기 전에 읽어 둔 옛 역할이 그대로 나오거나, 아직 안 쓴 값이 안 보일 수 있어요.
 */
@Repository
public class TeamJoinQrRepository {

    record Qr(long id, long teamId, long createdBy, long lastLogId, OffsetDateTime expiresAt,
              OffsetDateTime revokedAt) {
    }

    record TeamState(String name, String imageUrl, String intro, String slug, boolean archived, boolean personal) {
    }

    record Joined(long userId, String name, String avatarUrl, OffsetDateTime joinedAt) {
    }

    private final JdbcTemplate jdbc;

    public TeamJoinQrRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── 회원 · 팀원 ─────────────────────────────────

    /** 회원 행을 id 순서로 key share 잠금. 탈퇴(for update)와 차례를 지켜요 */
    void lockUsers(long one, long other) {
        jdbc.queryForList("select id from users where id in (?, ?) order by id for key share", Long.class, one, other);
    }

    boolean withdrawn(long userId) {
        return exists("select exists (select 1 from account_withdrawals where user_id = ?)", userId);
    }

    /** 팀원 행을 잠그고 역할을 읽어요. 팀원이 아니면 null */
    String lockRole(long teamId, long userId) {
        return jdbc.queryForList("select role from team_members where team_id = ? and user_id = ? for update",
                String.class, teamId, userId).stream().findFirst().orElse(null);
    }

    /** 잠그지 않고 역할만 읽어요. 팀원이 아니면 null */
    String role(long teamId, long userId) {
        return jdbc.queryForList("select role from team_members where team_id = ? and user_id = ?",
                String.class, teamId, userId).stream().findFirst().orElse(null);
    }

    void insertMember(long teamId, long userId) {
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", teamId, userId);
    }

    void insertJoinedLog(long teamId, long userId, long actorId, OffsetDateTime at) {
        jdbc.update("""
                insert into team_member_logs (team_id, action, target_id, actor_id, created_at)
                values (?, 'JOINED', ?, ?, ?)""", teamId, userId, actorId, at);
    }

    List<Long> managers(long teamId) {
        return jdbc.queryForList(
                "select user_id from team_members where team_id = ? and role in ('LEADER', 'MANAGER') order by user_id",
                Long.class, teamId);
    }

    int memberCount(long teamId) {
        return jdbc.queryForObject("select count(*) from team_members where team_id = ?", Integer.class, teamId);
    }

    String memberName(long teamId, long userId) {
        return jdbc.queryForObject("select member_name(?, ?)", String.class, teamId, userId);
    }

    /** id 보다 뒤에 이 사람이 내보내진 기록이 있는지 */
    boolean kickedAfter(long teamId, long userId, long logId) {
        return exists("""
                select exists (select 1 from team_member_logs
                                where team_id = ? and action = 'KICKED' and target_id = ? and id > ?)""",
                teamId, userId, logId);
    }

    long lastLogId(long teamId) {
        return jdbc.queryForObject("select coalesce(max(id), 0) from team_member_logs where team_id = ?",
                Long.class, teamId);
    }

    /** since 뒤에 들어와 지금도 팀원인 사람. 기록이 둘이면 마지막 하나만, 최근 20명 */
    List<Joined> joinedSince(long teamId, OffsetDateTime since) {
        return jdbc.query("""
                select x.target_id, member_name(?, x.target_id) as name, member_avatar(?, x.target_id) as avatar,
                       x.created_at
                  from (select distinct on (l.target_id) l.id, l.target_id, l.created_at
                          from team_member_logs l
                          join team_members m on m.team_id = l.team_id and m.user_id = l.target_id
                         where l.team_id = ? and l.action = 'JOINED' and l.created_at >= ?
                         order by l.target_id, l.id desc) x
                 order by x.created_at desc, x.id desc
                 limit 20
                """, (rs, i) -> new Joined(rs.getLong("target_id"), rs.getString("name"), rs.getString("avatar"),
                rs.getObject("created_at", OffsetDateTime.class)), teamId, teamId, teamId, since);
    }

    // ── 팀 ──────────────────────────────────────────

    Optional<TeamState> team(long teamId) {
        return team(teamId, "");
    }

    /** 팀 행을 잠그면서 보관 · 개인 공간까지 읽어요. 보관하기는 팀 행만 바꿔서 여기서 봐야 새지 않아요 */
    Optional<TeamState> lockTeam(long teamId) {
        return team(teamId, " for update");
    }

    private Optional<TeamState> team(long teamId, String lock) {
        return jdbc.query("select name, image_url, intro, slug, archived_at is not null as archived, personal "
                        + "from teams where id = ?" + lock,
                (rs, i) -> new TeamState(rs.getString("name"), rs.getString("image_url"), rs.getString("intro"),
                        rs.getString("slug"), rs.getBoolean("archived"), rs.getBoolean("personal")), teamId).stream().findFirst();
    }

    boolean isWorkspace(long teamId) {
        return exists("select exists (select 1 from contracts where workspace_team_id = ?)", teamId);
    }

    // ── 가입 신청 ────────────────────────────────────

    boolean pendingRequest(long teamId, long userId) {
        return exists("""
                select exists (select 1 from team_join_requests
                                where team_id = ? and user_id = ? and status = 'PENDING')""", teamId, userId);
    }

    /** 내 대기 중 신청을 잠가요. 그사이 처리됐으면 빈 목록 */
    List<Long> lockPendingRequest(long teamId, long userId) {
        return jdbc.queryForList("""
                select id from team_join_requests
                 where team_id = ? and user_id = ? and status = 'PENDING' for update""", Long.class, teamId, userId);
    }

    /** 다른 트랜잭션(수락 · 거절)이 잡고 있는 신청은 건너뛰어요. 기다리면 팀 행을 놓고 서로 기다려요 */
    List<Long> lockPendingRequestSkipLocked(long teamId, long userId) {
        return jdbc.queryForList("""
                select id from team_join_requests
                 where team_id = ? and user_id = ? and status = 'PENDING' for update skip locked""",
                Long.class, teamId, userId);
    }

    void approveRequest(long requestId, long reviewerId, OffsetDateTime at) {
        jdbc.update("update team_join_requests set status = 'APPROVED', reviewed_by = ?, reviewed_at = ? where id = ?",
                reviewerId, at, requestId);
    }

    // ── QR ─────────────────────────────────────────

    /** 끝난(시간이 지났거나 끈) 지 cutoff 보다 오래된 행은 없는 것으로 봐요 */
    Optional<Qr> find(String tokenHash, OffsetDateTime cutoff) {
        return jdbc.query("select * from team_join_qrs where token_hash = ? and least(expires_at, revoked_at) >= ?",
                (rs, i) -> qr(rs), tokenHash, cutoff).stream().findFirst();
    }

    Optional<Qr> lock(long id) {
        return jdbc.query("select * from team_join_qrs where id = ? for update", (rs, i) -> qr(rs), id)
                .stream().findFirst();
    }

    /** 내가 만든 행만 지워요. 남의 행까지 지우면 두 관리자가 동시에 만들 때 서로 기다릴 수 있어요 */
    void deleteOld(long teamId, long userId, OffsetDateTime cutoff) {
        jdbc.update("delete from team_join_qrs where team_id = ? and created_by = ? "
                + "and least(expires_at, revoked_at) < ?", teamId, userId, cutoff);
    }

    void revoke(long teamId, long userId, OffsetDateTime at) {
        jdbc.update("update team_join_qrs set revoked_at = ? "
                + "where team_id = ? and created_by = ? and revoked_at is null", at, teamId, userId);
    }

    /** 그 시각에 만든 내 QR 이 아직 켜져 있는지 (시간이 다 된 것은 화면이 스스로 알아요). DB 는 마이크로초까지만 기억해요 */
    boolean madeAndOn(long teamId, long userId, OffsetDateTime createdAt) {
        return exists("""
                select exists (select 1 from team_join_qrs
                                where team_id = ? and created_by = ? and revoked_at is null
                                  and created_at = date_trunc('microseconds', ?::timestamptz))""",
                teamId, userId, createdAt);
    }

    void insert(long teamId, long userId, String tokenHash, long lastLogId, OffsetDateTime createdAt,
                OffsetDateTime expiresAt) {
        jdbc.update("""
                insert into team_join_qrs (team_id, created_by, token_hash, last_log_id, created_at, expires_at)
                values (?, ?, ?, ?, ?, ?)""", teamId, userId, tokenHash, lastLogId, createdAt, expiresAt);
    }

    private static Qr qr(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Qr(rs.getLong("id"), rs.getLong("team_id"), rs.getLong("created_by"), rs.getLong("last_log_id"),
                rs.getObject("expires_at", OffsetDateTime.class), rs.getObject("revoked_at", OffsetDateTime.class));
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }
}

package com.orbit.notice;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/** team_notices · team_notice_reads (V35) */
@Repository
public class NoticeRepository {

    /** 공지 한 줄 (쓴 사람 이름은 서비스가 붙여요) */
    public record Row(long id, long teamId, Long authorId, String title, String body, boolean mustRead, boolean pinned,
                      Long sourceMessageId, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    private static final String COLUMNS = """
            id, team_id, author_id, title, body, must_read, pinned, source_message_id, created_at, updated_at""";

    private final JdbcTemplate jdbc;

    public NoticeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean tableExists() {
        return TableCheck.exists(jdbc, "team_notices");
    }

    /** 고정된 것 먼저, 최근 것 먼저 */
    public List<Row> list(long teamId) {
        return jdbc.query("select " + COLUMNS + " from team_notices where team_id = ? order by pinned desc, created_at desc, id desc",
                NoticeRepository::row, teamId);
    }

    /** 고치기 전에 잠그고 읽어요. 둘이 같이 고치면 나중 사람은 앞 사람이 고친 것을 봐요 */
    public Optional<Row> findForUpdate(long teamId, long id) {
        return jdbc.query("select " + COLUMNS + " from team_notices where team_id = ? and id = ? for no key update",
                NoticeRepository::row, teamId, id).stream().findFirst();
    }

    public Optional<Row> find(long teamId, long id) {
        return jdbc.query("select " + COLUMNS + " from team_notices where team_id = ? and id = ?",
                NoticeRepository::row, teamId, id).stream().findFirst();
    }

    public long insert(long teamId, long authorId, String title, String body, boolean mustRead, boolean pinned,
                       Long sourceMessageId) {
        Long id = jdbc.queryForObject("""
                insert into team_notices (team_id, author_id, title, body, must_read, pinned, source_message_id)
                values (?, ?, ?, ?, ?, ?, ?) returning id""",
                Long.class, teamId, authorId, title, body, mustRead, pinned, sourceMessageId);
        return id == null ? 0 : id;
    }

    /** pinned 가 null 이면 고정은 그대로 둬요 */
    public int update(long teamId, long id, String title, String body, boolean mustRead, Boolean pinned) {
        return jdbc.update("""
                update team_notices set title = ?, body = ?, must_read = ?, pinned = coalesce(?::boolean, pinned),
                       updated_at = now()
                 where team_id = ? and id = ?""", title, body, mustRead, pinned, teamId, id);
    }

    /** 고정만 바꿔요. 글을 고친 게 아니라서 updated_at 은 그대로예요 */
    public int pin(long teamId, long id, boolean pinned) {
        return jdbc.update("update team_notices set pinned = ? where team_id = ? and id = ?", pinned, teamId, id);
    }

    public int delete(long teamId, long id) {
        return jdbc.update("delete from team_notices where team_id = ? and id = ?", teamId, id);
    }

    /** 이 팀 공지면 지워지지 않게 잡아 두고 true */
    public boolean hold(long teamId, long id) {
        return !jdbc.queryForList("select 1 from team_notices where team_id = ? and id = ? for key share",
                Integer.class, teamId, id).isEmpty();
    }

    /** 확인했어요 (여러 번 눌러도 처음 시각 그대로). 새로 확인했으면 1 */
    public int markRead(long noticeId, long userId) {
        return jdbc.update("insert into team_notice_reads (notice_id, user_id) values (?, ?) on conflict do nothing",
                noticeId, userId);
    }

    /** 공지 id → (지금 팀원 중) 확인한 사람 수 */
    public Map<Long, Integer> readCounts(long teamId) {
        Map<Long, Integer> out = new HashMap<>();
        jdbc.query("""
                select r.notice_id, count(*) from team_notice_reads r
                  join team_notices n on n.id = r.notice_id
                  join team_members m on m.team_id = n.team_id and m.user_id = r.user_id
                 where n.team_id = ? group by r.notice_id""", rs -> {
            out.put(rs.getLong(1), rs.getInt(2));
        }, teamId);
        return out;
    }

    /** 내가 확인한 공지 id */
    public List<Long> readByUser(long teamId, long userId) {
        return jdbc.queryForList("""
                select r.notice_id from team_notice_reads r join team_notices n on n.id = r.notice_id
                 where n.team_id = ? and r.user_id = ?""", Long.class, teamId, userId);
    }

    /** user id → 확인한 시각 */
    public Map<Long, OffsetDateTime> readers(long noticeId) {
        Map<Long, OffsetDateTime> out = new HashMap<>();
        jdbc.query("select user_id, read_at from team_notice_reads where notice_id = ?", rs -> {
            out.put(rs.getLong(1), rs.getObject(2, OffsetDateTime.class));
        }, noticeId);
        return out;
    }

    /** 이 팀 채팅방의 안 지운 메시지면 그 방 id ("공지로 올리기") */
    public Optional<Long> messageRoom(long teamId, long messageId) {
        return jdbc.queryForList("""
                select r.id from chat_messages m join chat_rooms r on r.id = m.room_id
                 where m.id = ? and r.team_id = ? and m.deleted_at is null""", Long.class, messageId, teamId)
                .stream().findFirst();
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getLong("id"), rs.getLong("team_id"), (Long) rs.getObject("author_id"), rs.getString("title"),
                rs.getString("body"), rs.getBoolean("must_read"), rs.getBoolean("pinned"),
                (Long) rs.getObject("source_message_id"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }
}

package com.orbit.dm;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.dm.DmDtos.Peer;

/** dm_threads · dm_members · dm_messages 읽고 쓰기 (V64, 프로젝트마다 따로는 V92) */
@Repository
public class DmRepository {

    private static final String NAME = "coalesce(nullif(u.nickname, ''), u.name)";

    /** 메시지가 있는 두 사람의 방 */
    public record ThreadRow(long id, long lastMessageId) {
    }

    /** 목록 한 줄의 재료 */
    public record ListRow(Peer peer, long lastSenderId, String lastBody, String lastFileKind, String lastFileName,
                          OffsetDateTime lastAt, int unread, boolean teammate) {
    }

    /** fileKind 가 null 이면 글만 있는 메시지 */
    public record MessageRow(long id, long senderId, String body, OffsetDateTime createdAt, String fileKind,
                             String fileName, long fileSize) {
    }

    /** 다른 프로젝트의 안 읽은 메시지 수 */
    public record TeamUnread(long teamId, int count) {
    }

    /** 파일을 열 때 필요한 것. 당사자 둘의 id 가 같이 와요. teamId 는 프로젝트를 나누기 전 대화면 null */
    public record FileRow(String storageKey, String name, String mime, String kind, Long teamId, long userLowId,
                          long userHighId) {
    }

    private static final String MESSAGE_COLUMNS = "id, sender_id, body, created_at, file_kind, file_name, file_size";

    private static final RowMapper<MessageRow> MESSAGE = (rs, i) -> new MessageRow(rs.getLong("id"),
            rs.getLong("sender_id"), rs.getString("body"), rs.getObject("created_at", OffsetDateTime.class),
            rs.getString("file_kind"), rs.getString("file_name"), rs.getLong("file_size"));

    private final JdbcTemplate jdbc;
    private final TableCheck tables;
    private final TableCheck clientKeys;

    public DmRepository(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.tables = new TableCheck("dm_threads · dm_members · dm_messages", "1:1 대화",
                () -> TableCheck.exists(jdbc, "dm_threads") && TableCheck.exists(jdbc, "dm_members")
                        && TableCheck.exists(jdbc, "dm_messages"),
                clock);
        this.clientKeys = new TableCheck("dm_messages.client_key", "1:1 대화 두 번 보내기 막기",
                () -> TableCheck.hasColumn(jdbc, "dm_messages", "client_key"), clock);
    }

    /** 세 표가 모두 있는지 */
    public boolean ready() {
        return tables.ready();
    }

    // ── 사람 ──

    /** 이 프로젝트의 팀원인지 (보관된 팀도 팀원이면 팀원) */
    public boolean isMember(long teamId, long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from team_members where team_id = ? and user_id = ?)",
                Boolean.class, teamId, userId));
    }

    public Peer peer(long userId) {
        return jdbc.queryForObject("select u.id, " + NAME + " as name from users u where u.id = ?",
                (rs, i) -> new Peer(rs.getLong("id"), rs.getString("name")), userId);
    }

    /** 이 프로젝트의 팀원 (나 제외, 이름순) */
    public List<Peer> members(long teamId, long me) {
        return jdbc.query("select u.id, " + NAME + " as name from team_members m join users u on u.id = m.user_id "
                        + "where m.team_id = ? and u.id <> ? order by name, u.id",
                (rs, i) -> new Peer(rs.getLong("id"), rs.getString("name")), teamId, me);
    }

    // ── 방 ──

    /** 이 프로젝트에서 메시지가 있는 방만. 조회로는 방을 만들지 않아요 */
    public Optional<ThreadRow> findThread(long teamId, long a, long b) {
        return jdbc.query("""
                select id, last_message_id from dm_threads
                 where team_id = ? and user_low_id = ? and user_high_id = ? and last_message_id > 0""",
                (rs, i) -> new ThreadRow(rs.getLong("id"), rs.getLong("last_message_id")),
                teamId, Math.min(a, b), Math.max(a, b)).stream().findFirst();
    }

    /** 메시지가 있는 방을 잠그고 가져와요 (보내기와 차례로) */
    public Optional<ThreadRow> lockThread(long teamId, long a, long b) {
        return jdbc.query("""
                select id, last_message_id from dm_threads
                 where team_id = ? and user_low_id = ? and user_high_id = ? and last_message_id > 0 for update""",
                (rs, i) -> new ThreadRow(rs.getLong("id"), rs.getLong("last_message_id")),
                teamId, Math.min(a, b), Math.max(a, b)).stream().findFirst();
    }

    /**
     * 방을 찾거나 만들고 잠가요. 같은 방의 메시지 id 순서와 저장 순서를 맞춰서,
     * 늦게 저장된 작은 id 가 "이미 읽음"으로 사라지지 않게 해요. 트랜잭션 안에서만 불러요
     */
    public long openAndLockThread(long teamId, long a, long b) {
        long low = Math.min(a, b);
        long high = Math.max(a, b);
        jdbc.update("insert into dm_threads (team_id, user_low_id, user_high_id) values (?, ?, ?) "
                + "on conflict do nothing", teamId, low, high);
        long threadId = jdbc.queryForObject(
                "select id from dm_threads where team_id = ? and user_low_id = ? and user_high_id = ? for update",
                Long.class, teamId, low, high);
        for (long userId : new long[] {low, high}) {
            jdbc.update("insert into dm_members (thread_id, user_id) values (?, ?) on conflict do nothing",
                    threadId, userId);
        }
        return threadId;
    }

    // ── 메시지 ──

    /** 같은 번호로 이미 저장한 내 메시지. 방을 잠근 뒤에 불러야 겹친 요청도 하나만 저장돼요 */
    public Optional<MessageRow> sent(long threadId, long senderId, String clientKey) {
        if (clientKey == null || !clientKeys.ready()) {
            return Optional.empty();
        }
        return jdbc.query("select " + MESSAGE_COLUMNS + " from dm_messages "
                + "where thread_id = ? and sender_id = ? and client_key = ?", MESSAGE, threadId, senderId, clientKey)
                .stream().findFirst();
    }

    /** clientKey 는 화면이 만든 번호 (예전 화면이면 null) */
    public void setClientKey(long messageId, String clientKey) {
        if (clientKey != null && clientKeys.ready()) {
            jdbc.update("update dm_messages set client_key = ? where id = ?", clientKey, messageId);
        }
    }

    public MessageRow insertMessage(long threadId, long senderId, String body) {
        return jdbc.queryForObject("insert into dm_messages (thread_id, sender_id, body) values (?, ?, ?) returning "
                + MESSAGE_COLUMNS, MESSAGE, threadId, senderId, body);
    }

    public MessageRow insertFileMessage(long threadId, long senderId, String key, String name, String mime,
                                        long size, String kind) {
        return jdbc.queryForObject("insert into dm_messages "
                        + "(thread_id, sender_id, file_key, file_name, file_mime, file_size, file_kind) "
                        + "values (?, ?, ?, ?, ?, ?, ?) returning " + MESSAGE_COLUMNS,
                MESSAGE, threadId, senderId, key, name, mime, size, kind);
    }

    /** 방의 마지막 메시지를 갱신하고, 보낸 사람은 여기까지 읽은 것으로 */
    public void markSent(long threadId, long senderId, long messageId) {
        jdbc.update("""
                update dm_threads set last_message_id = ?,
                       last_at = (select created_at from dm_messages where id = ?)
                 where id = ?""", messageId, messageId, threadId);
        jdbc.update("update dm_members set last_read_id = ? where thread_id = ? and user_id = ?",
                messageId, threadId, senderId);
    }

    /** before 보다 앞의 것 중 새것 size 개를, 오래된 것 → 새것 순서로. before 가 null 이면 가장 최근 */
    public List<MessageRow> messages(long threadId, Long before, int size) {
        return jdbc.query("select * from (select " + MESSAGE_COLUMNS + " from dm_messages "
                        + "where thread_id = ? and id < ? order by id desc limit ?) m order by id",
                MESSAGE, threadId, before == null ? Long.MAX_VALUE : before, size);
    }

    public Optional<FileRow> file(long messageId) {
        return jdbc.query("""
                select m.file_key, m.file_name, m.file_mime, m.file_kind, t.team_id, t.user_low_id,
                       t.user_high_id
                  from dm_messages m join dm_threads t on t.id = m.thread_id
                 where m.id = ? and m.file_key is not null""",
                (rs, i) -> new FileRow(rs.getString("file_key"), rs.getString("file_name"), rs.getString("file_mime"),
                        rs.getString("file_kind"), (Long) rs.getObject("team_id"), rs.getLong("user_low_id"),
                        rs.getLong("user_high_id")),
                messageId).stream().findFirst();
    }

    // ── 목록·읽음·숨기기 ──

    /** 이 프로젝트의 내 목록. 최근 대화 순 최대 200개, 숨긴 방은 새 메시지가 올 때까지 빠져요 */
    public List<ListRow> list(long me, long teamId) {
        return jdbc.query("select u.id as peer_id, " + NAME + " as peer_name, "
                        + "l.sender_id, l.body, l.file_kind, l.file_name, t.last_at, "
                        + "case when t.last_message_id > m.last_read_id then "
                        + "  (select count(*) from dm_messages x where x.thread_id = t.id and x.id > m.last_read_id "
                        + "      and x.sender_id <> m.user_id) else 0 end as unread, "
                        + "exists (select 1 from team_members b where b.team_id = t.team_id and b.user_id = u.id) "
                        + "  as teammate "
                        + "from dm_members m "
                        + "join dm_threads t on t.id = m.thread_id "
                        + "join users u on u.id = case when t.user_low_id = m.user_id then t.user_high_id "
                        + "                            else t.user_low_id end "
                        + "join dm_messages l on l.id = t.last_message_id "
                        + "where m.user_id = ? and t.team_id = ? and t.last_message_id > m.hidden_id "
                        + "order by t.last_message_id desc limit 200",
                (rs, i) -> new ListRow(new Peer(rs.getLong("peer_id"), rs.getString("peer_name")),
                        rs.getLong("sender_id"), rs.getString("body"), rs.getString("file_kind"),
                        rs.getString("file_name"), rs.getObject("last_at", OffsetDateTime.class),
                        rs.getInt("unread"), rs.getBoolean("teammate")),
                me, teamId);
    }

    /**
     * 프로젝트별 안 읽은 수 (안 읽은 것이 있는 프로젝트만). 다 읽은 방은 메시지를 세지 않아요.
     * 내가 나간 프로젝트와 프로젝트를 나누기 전 대화(team_id 없음)는 볼 수 없어서 세지 않아요
     */
    public List<TeamUnread> unreadByTeam(long me) {
        return jdbc.query("""
                select t.team_id, count(*)
                  from dm_members m
                  join dm_threads t on t.id = m.thread_id and t.last_message_id > m.last_read_id
                  join dm_messages x on x.thread_id = t.id and x.id > m.last_read_id and x.sender_id <> m.user_id
                 where m.user_id = ?
                   and exists (select 1 from team_members tm where tm.team_id = t.team_id and tm.user_id = m.user_id)
                 group by t.team_id order by t.team_id""",
                (rs, i) -> new TeamUnread(rs.getLong(1), rs.getInt(2)), me);
    }

    public int unreadOf(long threadId, long me) {
        return jdbc.queryForObject("""
                select count(*)
                  from dm_members m
                  join dm_threads t on t.id = m.thread_id and t.last_message_id > m.last_read_id
                  join dm_messages x on x.thread_id = t.id and x.id > m.last_read_id and x.sender_id <> m.user_id
                 where m.thread_id = ? and m.user_id = ?""", Integer.class, threadId, me);
    }

    public long lastReadId(long threadId, long userId) {
        return jdbc.queryForObject("select last_read_id from dm_members where thread_id = ? and user_id = ?",
                Long.class, threadId, userId);
    }

    /** 읽음은 앞으로만 가고, 마지막 메시지를 넘지 않아요. 바뀌었을 때만 새 값 */
    public Optional<Long> advanceRead(long threadId, long me, long messageId) {
        return jdbc.queryForList("""
                update dm_members m set last_read_id = least(?, t.last_message_id)
                  from dm_threads t
                 where t.id = m.thread_id and m.thread_id = ? and m.user_id = ?
                   and m.last_read_id < least(?, t.last_message_id)
                returning m.last_read_id""", Long.class, messageId, threadId, me, messageId)
                .stream().findFirst();
    }

    /**
     * 숨기기: hidden_id 와 last_read_id 를 한 번에 같은 값으로. 방을 잠근 뒤에 불러요.
     *
     * @return 바꾸기 전의 last_read_id
     */
    public long hide(long threadId, long me, long lastMessageId) {
        long before = jdbc.queryForObject(
                "select last_read_id from dm_members where thread_id = ? and user_id = ? for update",
                Long.class, threadId, me);
        jdbc.update("update dm_members set hidden_id = ?, last_read_id = ? where thread_id = ? and user_id = ?",
                lastMessageId, lastMessageId, threadId, me);
        return before;
    }
}

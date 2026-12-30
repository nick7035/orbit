package com.orbit.chat;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.chat.dto.ChatDtos.AbandonedRoom;
import com.orbit.chat.dto.ChatDtos.RoomRead;
import com.orbit.chat.dto.FileBrief;
import com.orbit.common.TableCheck;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.user.avatar.UserAvatars;

/** 멘션·읽음 상태·안 읽은 개수·방 참여 멤버처럼 SQL 로 쓰는 게 더 단순한 것들 */
@Repository
public class ChatJdbc {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TableCheck roomMembersSchema;
    private final TableCheck replySchema;
    private final TableCheck clientKeySchema;

    public ChatJdbc(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
        this.roomMembersSchema = new TableCheck("chat_room_members", "채팅방 멤버 지정",
                this::roomMembersSchemaReady, Clock.systemUTC());
        this.replySchema = new TableCheck("chat_messages.reply_to_id", "채팅 답장",
                this::replySchemaReady, Clock.systemUTC());
        this.clientKeySchema = new TableCheck("chat_messages.client_key", "두 번 보내기 막기",
                () -> TableCheck.hasColumn(jdbc, "chat_messages", "client_key"), Clock.systemUTC());
    }

    // ------------------------------------------------------------------ 두 번 보내기 막기 (V110)

    /** 같은 번호로 이미 저장한 내 메시지 id. 겹친 요청은 트랜잭션이 끝날 때까지 한 줄로 세워요 */
    public Optional<Long> sentMessage(long roomId, long senderId, String clientKey) {
        if (!clientKeySchema.ready()) {
            return Optional.empty();
        }
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) rs -> { },
                "chat-send:" + roomId + ":" + senderId + ":" + clientKey);
        return jdbc.queryForList("select id from chat_messages where room_id = ? and sender_id = ? and client_key = ?",
                Long.class, roomId, senderId, clientKey).stream().findFirst();
    }

    public void setClientKey(long messageId, String clientKey) {
        if (clientKey != null && clientKeySchema.ready()) {
            jdbc.update("update chat_messages set client_key = ? where id = ?", clientKey, messageId);
        }
    }

    // ------------------------------------------------------------------ 답장 (V65)
    // 공용 DB 는 develop 에 머지된 뒤에 칸이 생겨서, 엔티티에 넣지 않고 여기서 칸이 있을 때만 읽고 써요

    private boolean replySchemaReady() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                               where table_schema = current_schema()
                                 and table_name = 'chat_messages' and column_name = 'reply_to_id')""", Boolean.class));
    }

    public boolean hasReplySchema() {
        return replySchema.ready();
    }

    public void setReplyTo(long messageId, long replyToId) {
        jdbc.update("update chat_messages set reply_to_id = ? where id = ?", replyToId, messageId);
    }

    /** 메시지 id → 답장한 원래 메시지 id (답장인 것만). 칸이 없으면 비어 있어요 */
    public Map<Long, Long> replyTargets(Collection<Long> messageIds) {
        if (messageIds.isEmpty() || !hasReplySchema()) {
            return Map.of();
        }
        Map<Long, Long> out = new HashMap<>();
        named.query("select id, reply_to_id from chat_messages where id in (:ids) and reply_to_id is not null",
                Map.of("ids", messageIds), rs -> {
                    out.put(rs.getLong("id"), rs.getLong("reply_to_id"));
                });
        return out;
    }

    public void insertMentions(long messageId, Collection<Long> userIds) {
        for (Long uid : userIds) {
            jdbc.update("insert into message_mentions (message_id, user_id) values (?, ?) on conflict do nothing",
                    messageId, uid);
        }
    }

    /** 이 방이 속한 팀에서의 역할 (LEADER·MANAGER·MEMBER). 팀을 나간 사람은 결과에 없어요 */
    public Map<Long, String> rolesInRoom(long roomId, Collection<Long> userIds) {
        Map<Long, String> out = new HashMap<>();
        if (userIds.isEmpty()) {
            return out;
        }
        named.query("""
                select m.user_id, m.role from team_members m join chat_rooms r on r.team_id = m.team_id
                 where r.id = :room and m.user_id in (:ids)""",
                new MapSqlParameterSource("room", roomId).addValue("ids", userIds),
                rs -> {
                    out.put(rs.getLong(1), rs.getString(2));
                });
        return out;
    }

    /** chat_messages.deleted_by 가 있는지. 공용 DB 에 V35 가 아직 없으면 false (지운 사람만 안 남겨요) */
    private volatile boolean hasDeleter;

    private boolean hasDeletedBy() {
        if (!hasDeleter) {
            hasDeleter = Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists (select 1 from information_schema.columns
                                   where table_schema = current_schema()
                                     and table_name = 'chat_messages' and column_name = 'deleted_by')""", Boolean.class));
        }
        return hasDeleter;
    }

    /** 남의 메시지를 지운 사람 남기기 */
    public void setDeletedBy(long messageId, long userId) {
        if (hasDeletedBy()) {
            jdbc.update("update chat_messages set deleted_by = ? where id = ?", userId, messageId);
        }
    }

    /** message id → 지운 사람 id (남이 지운 메시지만) */
    public Map<Long, Long> deletedBy(Collection<Long> messageIds) {
        Map<Long, Long> out = new HashMap<>();
        if (messageIds.isEmpty() || !hasDeletedBy()) {
            return out;
        }
        named.query("select id, deleted_by from chat_messages where id in (:ids) and deleted_by is not null",
                new MapSqlParameterSource("ids", messageIds), rs -> {
                    out.put(rs.getLong(1), rs.getLong(2));
                });
        return out;
    }

    /** message id → 멘션된 user id 목록 */
    public Map<Long, List<Long>> mentions(Collection<Long> messageIds) {
        Map<Long, List<Long>> out = new HashMap<>();
        if (messageIds.isEmpty()) {
            return out;
        }
        named.query("select message_id, user_id from message_mentions where message_id in (:ids)",
                new MapSqlParameterSource("ids", messageIds),
                rs -> {
                    out.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
                });
        return out;
    }

    public void removeMentions(long messageId, Collection<Long> userIds) {
        for (Long uid : userIds) {
            jdbc.update("delete from message_mentions where message_id = ? and user_id = ?", messageId, uid);
        }
    }

    /** 읽음 위치는 앞으로만 움직여요 (예전 메시지를 다시 봐도 안 읽음이 늘지 않게) */
    /** @return 그 방의 메시지가 아니면(없는 id 포함) false 이고 아무것도 바꾸지 않아요 */
    public boolean markRead(long roomId, long userId, long messageId) {
        return jdbc.update("""
                insert into chat_read_status (room_id, user_id, last_read_message_id, updated_at)
                select ?, ?, ?, now()
                where exists (select 1 from chat_messages where id = ? and room_id = ?)
                on conflict (room_id, user_id) do update
                set last_read_message_id = greatest(coalesce(chat_read_status.last_read_message_id, 0),
                                                    excluded.last_read_message_id),
                    updated_at = now()""", roomId, userId, messageId, messageId, roomId) > 0;
    }

    /** 방의 사람마다 읽은 위치 (한 번도 안 읽은 사람은 없어요) */
    public List<RoomRead> reads(long roomId) {
        return jdbc.query("select user_id, last_read_message_id from chat_read_status "
                        + "where room_id = ? and last_read_message_id is not null order by user_id",
                (rs, i) -> new RoomRead(rs.getLong(1), rs.getLong(2)), roomId);
    }

    /** 이 사람이 읽은 위치 (없으면 0) */
    public long lastRead(long roomId, long userId) {
        return jdbc.queryForList("select coalesce(last_read_message_id, 0) from chat_read_status "
                + "where room_id = ? and user_id = ?", Long.class, roomId, userId).stream().findFirst().orElse(0L);
    }

    public record RoomStat(long unread, long mentions, Long lastMessageId) {
    }

    /** 방마다 안 읽은 메시지 수, 나를 멘션한 안 읽은 메시지 수 */
    public Map<Long, RoomStat> roomStats(long userId, Collection<Long> roomIds) {
        Map<Long, RoomStat> out = new HashMap<>();
        if (roomIds.isEmpty()) {
            return out;
        }
        MapSqlParameterSource p = new MapSqlParameterSource("ids", roomIds).addValue("uid", userId);
        named.query("""
                select r.id,
                       count(m.id) filter (where m.id > coalesce(s.last_read_message_id, 0)
                                            and m.deleted_at is null
                                            and (m.sender_id is null or m.sender_id <> :uid)) as unread,
                       count(mm.message_id) filter (where m.id > coalesce(s.last_read_message_id, 0)
                                                     and m.deleted_at is null) as mentions,
                       max(m.id) as last_id
                from chat_rooms r
                left join chat_messages m on m.room_id = r.id
                left join chat_read_status s on s.room_id = r.id and s.user_id = :uid
                left join message_mentions mm on mm.message_id = m.id and mm.user_id = :uid
                where r.id in (:ids)
                group by r.id""", p, rs -> {
            long last = rs.getLong("last_id");
            Long lastId = rs.wasNull() ? null : last; // 메시지가 없는 방은 null
            out.put(rs.getLong("id"), new RoomStat(rs.getLong("unread"), rs.getLong("mentions"), lastId));
        });
        return out;
    }

    /** FILE 메시지에 붙일 파일 정보 (파일 이름·크기·종류) */
    public Map<Long, FileBrief> fileBriefs(Collection<Long> fileIds) {
        Map<Long, FileBrief> out = new HashMap<>();
        if (fileIds.isEmpty()) {
            return out;
        }
        named.query("""
                select f.id, f.name, v.size_bytes, v.mime_type, f.deleted_at is not null as deleted
                from files f left join file_versions v on v.id = f.current_version_id
                where f.id in (:ids)""", new MapSqlParameterSource("ids", fileIds), rs -> {
            out.put(rs.getLong(1), new FileBrief(rs.getLong(1), rs.getString(2), rs.getLong(3),
                    rs.getString(4), rs.getBoolean(5)));
        });
        return out;
    }
    // ------------------------------------------------------------------ 모아보기

    public record SharedRow(long messageId, long roomId, String roomName, Long senderId, Long fileId, String content,
                            OffsetDateTime createdAt) {
    }

    private static final RowMapper<SharedRow> SHARED_ROW = (rs, i) -> new SharedRow(rs.getLong("id"),
            rs.getLong("room_id"), rs.getString("room_name"), rs.getObject("sender_id", Long.class),
            rs.getObject("ref_id", Long.class), rs.getString("content"),
            rs.getObject("created_at", OffsetDateTime.class));

    /** 방에 올린 파일 (최신순). 지운 메시지와 휴지통에 있는 파일은 빼고, 같은 파일은 가장 최근 것만 */
    public List<SharedRow> sharedFiles(long roomId, int limit) {
        return jdbc.query("""
                select m.id, m.room_id, null as room_name, m.sender_id, m.ref_id, null as content, m.created_at
                  from (select ref_id as file_id, max(id) as id from chat_messages
                         where room_id = ? and type = 'FILE' and ref_type = 'FILE' and deleted_at is null
                         group by ref_id) last
                  join chat_messages m on m.id = last.id
                  join files f on f.id = last.file_id and f.deleted_at is null
                 order by m.id desc limit ?""", SHARED_ROW, roomId, limit);
    }

    /** 링크가 있는 글 (최신순). 회의 채팅은 빼요 */
    public List<SharedRow> linkMessages(Collection<Long> roomIds, int limit) {
        if (roomIds.isEmpty()) {
            return List.of();
        }
        return named.query("""
                select m.id, m.room_id, r.name as room_name, m.sender_id, null::bigint as ref_id, m.content, m.created_at
                  from chat_messages m join chat_rooms r on r.id = m.room_id
                 where m.room_id in (:ids) and r.type = 'TEAM' and m.type = 'TEXT' and m.deleted_at is null
                   and (m.content like '%http://%' or m.content like '%https://%')
                 order by m.id desc limit :limit""",
                new MapSqlParameterSource("ids", roomIds).addValue("limit", limit), SHARED_ROW);
    }

    // ------------------------------------------------------------------ 채팅방 만든 사람 (V29)

    /** chat_rooms.created_by 가 있는지. 공용 DB 에 V29 가 아직 없으면 false (그때는 팀장·관리자만 지울 수 있어요) */
    private volatile boolean hasCreator;

    public boolean hasRoomCreator() {
        if (!hasCreator) {
            hasCreator = Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists (select 1 from information_schema.columns
                                   where table_schema = current_schema()
                                     and table_name = 'chat_rooms' and column_name = 'created_by')""", Boolean.class));
        }
        return hasCreator;
    }

    public void setRoomCreator(long roomId, long userId) {
        if (hasRoomCreator()) {
            jdbc.update("update chat_rooms set created_by = ? where id = ?", userId, roomId);
        }
    }

    /** 채팅방 지우기. 메시지·투표·읽음 기록은 DB 가 같이 지워요 (on delete cascade) */
    public int deleteRoom(long roomId) {
        return jdbc.update("delete from chat_rooms where id = ?", roomId);
    }

    /** 이 팀의 휴지통에 없는 파일 이름 (없거나 다른 팀 파일이면 null) */
    public String activeFileName(long teamId, long fileId) {
        List<String> names = jdbc.queryForList(
                "select name from files where id = ? and team_id = ? and deleted_at is null", String.class, fileId, teamId);
        return names.isEmpty() ? null : names.getFirst();
    }

    // ------------------------------------------------------------------ 채팅방 멤버 지정 (V59)

    public record RoomMeta(boolean privateRoom, Long createdBy) {
    }

    private boolean roomMembersSchemaReady() {
        return TableCheck.exists(jdbc, "chat_room_members") && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                               where table_schema = current_schema()
                                 and table_name = 'chat_rooms' and column_name = 'is_private')""", Boolean.class));
    }

    /** 비공개방을 가르는 표라서, 확인하다 오류가 나면 "공개방" 으로 넘기지 않고 요청을 실패시켜요 */
    public boolean hasRoomMembersSchema() {
        return roomMembersSchema.readyOrThrow();
    }

    /** 방마다 지정 멤버 전용 여부와 만든 사람 */
    public Map<Long, RoomMeta> roomMeta(Collection<Long> roomIds) {
        Map<Long, RoomMeta> out = new HashMap<>();
        if (roomIds.isEmpty()) {
            return out;
        }
        String privCol = hasRoomMembersSchema() ? "is_private" : "false";
        String creatorCol = hasRoomCreator() ? "created_by" : "null::bigint";
        named.query("select id, " + privCol + " as is_private, " + creatorCol + " as created_by from chat_rooms where id in (:ids)",
                new MapSqlParameterSource("ids", roomIds), rs -> {
                    long creator = rs.getLong("created_by");
                    Long createdBy = rs.wasNull() ? null : creator;
                    out.put(rs.getLong("id"), new RoomMeta(rs.getBoolean("is_private"), createdBy));
                });
        return out;
    }

    public boolean isPrivateRoom(long roomId) {
        if (!hasRoomMembersSchema()) {
            return false;
        }
        List<Boolean> list = jdbc.queryForList("select is_private from chat_rooms where id = ?", Boolean.class, roomId);
        return !list.isEmpty() && Boolean.TRUE.equals(list.getFirst());
    }

    public void setRoomPrivate(long roomId, boolean privateRoom) {
        if (hasRoomMembersSchema()) {
            jdbc.update("update chat_rooms set is_private = ? where id = ?", privateRoom, roomId);
        }
    }

    /** 지정 멤버 방이면 참여자인지 확인해요 (팀원 여부는 별도로 확인). V59 가 아직 없으면 모두 통과 */
    public boolean canEnterRoom(long roomId, long userId) {
        if (!hasRoomMembersSchema()) {
            return true;
        }
        Boolean ok = jdbc.queryForObject("""
                select exists (
                    select 1 from chat_rooms r
                     where r.id = ?
                       and (not r.is_private
                            or exists (select 1 from chat_room_members m
                                        where m.room_id = r.id and m.user_id = ?))
                )""", Boolean.class, roomId, userId);
        return Boolean.TRUE.equals(ok);
    }

    /** 이 팀의 방 중 userId 가 들어갈 수 있는 방 id (공개 방 + 참여 중인 지정 멤버 방). V59 가 아직 없으면 전부 */
    public Set<Long> enterableRoomIds(long teamId, long userId) {
        if (!hasRoomMembersSchema()) {
            return new HashSet<>(jdbc.queryForList("select id from chat_rooms where team_id = ?", Long.class, teamId));
        }
        return new HashSet<>(jdbc.queryForList("""
                select r.id
                  from chat_rooms r
                 where r.team_id = ?
                   and (not r.is_private
                        or exists (select 1 from chat_room_members m where m.room_id = r.id and m.user_id = ?))""",
                Long.class, teamId, userId));
    }

    /** 이 팀의 지정 멤버 방 중 userId 가 참여 중인 방 id */
    public Set<Long> privateRoomIdsOfUser(long teamId, long userId) {
        if (!hasRoomMembersSchema()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList("""
                select m.room_id
                  from chat_room_members m
                  join chat_rooms r on r.id = m.room_id
                 where r.team_id = ? and r.is_private = true and m.user_id = ?""",
                Long.class, teamId, userId));
    }

    /** 지정 멤버 방마다 현재 팀에 남아 있는 참여자 id 집합 (한 번에 조회) */
    public Map<Long, Set<Long>> activePrivateMembersByRoom(long teamId, Collection<Long> roomIds) {
        Map<Long, Set<Long>> out = new HashMap<>();
        if (roomIds.isEmpty() || !hasRoomMembersSchema()) {
            return out;
        }
        named.query("""
                select m.room_id, m.user_id
                  from chat_room_members m
                  join team_members tm on tm.team_id = :teamId and tm.user_id = m.user_id
                 where m.room_id in (:ids)""",
                new MapSqlParameterSource("teamId", teamId).addValue("ids", roomIds), rs -> {
                    out.computeIfAbsent(rs.getLong(1), k -> new HashSet<>()).add(rs.getLong(2));
                });
        return out;
    }

    /** 지정 멤버 방 하나에 현재 팀에 남아 있는 참여자 id */
    public Set<Long> activeRoomMemberIds(long teamId, long roomId) {
        if (!hasRoomMembersSchema()) {
            return Set.of();
        }
        return new LinkedHashSet<>(jdbc.queryForList("""
                select m.user_id
                  from chat_room_members m
                  join team_members tm on tm.team_id = ? and tm.user_id = m.user_id
                 where m.room_id = ?""", Long.class, teamId, roomId));
    }

    /** 지정 멤버 방의 참여 팀원 목록 (이름순) */
    public List<UserBrief> roomMembers(long roomId, long teamId) {
        if (!hasRoomMembersSchema()) {
            return List.of();
        }
        return jdbc.query("""
                select u.id, member_name(tm.team_id, u.id) as shown_name, member_avatar(tm.team_id, u.id) as avatar_url
                  from chat_room_members m
                  join team_members tm on tm.team_id = ? and tm.user_id = m.user_id
                  join users u on u.id = m.user_id
                 where m.room_id = ?
                 order by shown_name""",
                (rs, i) -> new UserBrief(rs.getLong(1), rs.getString(2), UserAvatars.shown(rs.getString(3))),
                teamId, roomId);
    }

    public void addRoomMembers(long roomId, Collection<Long> userIds) {
        if (!hasRoomMembersSchema()) {
            return;
        }
        // 그사이 팀에서 나간 사람은 넣지 않아요. 남아 있으면 다시 가입했을 때 옛 비공개방이 열려요.
        // 팀원 줄을 잠가서, 나가는 중이면 끝나기를 기다렸다가 다시 봐요 (먼저 넣었으면 나가는 쪽이 지워요)
        for (Long uid : new TreeSet<>(userIds)) {
            jdbc.update("""
                    insert into chat_room_members (room_id, user_id)
                    select r.id, tm.user_id from chat_rooms r join team_members tm on tm.team_id = r.team_id
                     where r.id = ? and tm.user_id = ? for share of tm
                    on conflict do nothing""", roomId, uid);
        }
    }

    /** 지정 멤버 목록을 userIds 로 맞춰요 (기존 멤버의 added_at 은 유지해요) */
    public void replaceRoomMembers(long roomId, Collection<Long> userIds) {
        if (!hasRoomMembersSchema()) {
            return;
        }
        if (userIds.isEmpty()) {
            jdbc.update("delete from chat_room_members where room_id = ?", roomId);
            return;
        }
        named.update("delete from chat_room_members where room_id = :room and user_id not in (:ids)",
                new MapSqlParameterSource("room", roomId).addValue("ids", userIds));
        addRoomMembers(roomId, userIds);
    }

    public int removeRoomMember(long roomId, long userId) {
        if (!hasRoomMembersSchema()) {
            return 0;
        }
        return jdbc.update("delete from chat_room_members where room_id = ? and user_id = ?", roomId, userId);
    }

    /** 팀에서 빠진 사람이 이 팀의 지정 멤버 방에 남아 있지 않게 정리해요 */
    public void removeUserFromTeamRooms(long teamId, long userId) {
        if (!hasRoomMembersSchema()) {
            return;
        }
        jdbc.update("""
                delete from chat_room_members m
                 using chat_rooms r
                 where m.room_id = r.id and r.team_id = ? and m.user_id = ?""", teamId, userId);
    }

    /** 참여자가 아무도 남지 않은 지정 멤버 방. 참여자는 activeRoomMemberIds 처럼 지금 팀원만 세요. V59 가 없으면 빈 목록 */
    public List<AbandonedRoom> abandonedRooms(long teamId) {
        if (!hasRoomMembersSchema()) {
            return List.of();
        }
        return jdbc.query("""
                select r.id, r.name from chat_rooms r
                 where r.team_id = ? and r.type = 'TEAM' and r.is_private
                   and not exists (select 1 from chat_room_members m
                                     join team_members tm on tm.team_id = r.team_id and tm.user_id = m.user_id
                                    where m.room_id = r.id)
                 order by r.id""", (rs, i) -> new AbandonedRoom(rs.getLong(1), rs.getString(2)), teamId);
    }

    /** 기본 방을 만드는 쪽끼리 줄을 서요 (트랜잭션 안에서 호출) */
    public void lockTeam(long teamId) {
        jdbc.queryForList("select id from teams where id = ? for no key update", Long.class, teamId);
    }

    /**
     * 이 방에 글을 남기는 쪽끼리 줄을 서요. 글 번호를 받기 전에, 트랜잭션 안에서 불러요.
     * 번호를 먼저 받은 글이 나중에 저장되면, 그사이 뒤 번호까지 읽은 사람에게는 이미 읽은 글로 세어져요
     */
    public void lockMessageOrder(long roomId) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) rs -> { },
                "chat-order:" + roomId);
    }

    /** 멤버 변경·삭제가 겹치지 않게 방 행을 잠가요 (트랜잭션 안에서 호출). 방이 없으면 false */
    public boolean lockRoom(long roomId) {
        return !jdbc.queryForList("select id from chat_rooms where id = ? for update", Long.class, roomId).isEmpty();
    }
}

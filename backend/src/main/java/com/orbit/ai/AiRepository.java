package com.orbit.ai;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.json.JsonMapper;

/** ai_summaries / ai_task_suggestions 읽고 쓰기 (V9 에서 만든 테이블) */
@Repository
public class AiRepository {

    public static final String PENDING = "PENDING";
    public static final String ACCEPTED = "ACCEPTED";
    public static final String REJECTED = "REJECTED";

    private static final String SENDER_NAME = "coalesce(member_name(r.team_id, u.id), '알 수 없음')";

    /** 요약할 채팅 메시지 한 줄 */
    public record Message(long id, String sender, String content, OffsetDateTime sentAt) {
    }

    /** 수락·거절할 때 읽는 제안. originRoomId 는 제안이 나온 방 (알 수 없으면 null) */
    public record Suggestion(long id, long teamId, String status, AiDtos.SuggestionPayload payload,
                             Long originRoomId) {
    }

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public AiRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ── 요약할 메시지 ──

    /** 이 방에서 마지막으로 요약한 메시지 id. 요약한 적이 없으면 빈 값 */
    public Optional<Long> lastSummarizedMessageId(long roomId) {
        return Optional.ofNullable(jdbc.queryForObject(
                "select max(to_message_id) from ai_summaries where room_id = ?", Long.class, roomId));
    }

    /** afterId 다음의 글 메시지 중 최근 limit 개 (오래된 → 최신). 지운 메시지·시스템 메시지는 빼요 */
    public List<Message> textMessagesAfter(long roomId, long afterId, int limit) {
        List<Message> list = new ArrayList<>(jdbc.query("""
                select m.id, %s as sender, m.content, m.created_at
                  from chat_messages m
                  join chat_rooms r on r.id = m.room_id
                  left join users u on u.id = m.sender_id
                 where m.room_id = ? and m.id > ? and m.type = 'TEXT' and m.deleted_at is null
                 order by m.id desc
                 limit ?
                """.formatted(SENDER_NAME),
                (rs, i) -> new Message(rs.getLong("id"), rs.getString("sender"), rs.getString("content"),
                        rs.getObject("created_at", OffsetDateTime.class)),
                roomId, afterId, limit));
        Collections.reverse(list);
        return list;
    }

    // ── 요약 ──

    public long insertSummary(long roomId, long userId, long fromMessageId, long toMessageId,
                              AiDtos.SummaryContent content, String model) {
        return jdbc.queryForObject("""
                insert into ai_summaries (room_id, user_id, from_message_id, to_message_id, content, model)
                values (?, ?, ?, ?, ?::jsonb, ?)
                returning id
                """, Long.class, roomId, userId, fromMessageId, toMessageId, json.writeValueAsString(content), model);
    }

    /** 요약을 저장하는 동안 같은 방의 다른 저장을 기다리게 해요 (트랜잭션 안에서). 메시지 보내기는 막지 않아요 */
    public void lockRoom(long roomId) {
        jdbc.queryForList("select id from chat_rooms where id = ? for no key update", Long.class, roomId);
    }

    public Optional<AiDtos.SummaryView> findSummary(long summaryId, long teamId) {
        return jdbc.query("""
                select id, room_id, from_message_id, to_message_id, content, model, created_at
                  from ai_summaries
                 where id = ?
                """, (rs, i) -> toSummaryView(rs, teamId), summaryId).stream().findFirst();
    }

    /** 이 방의 가장 최근 요약 */
    public Optional<AiDtos.SummaryView> findLatestSummary(long roomId, long teamId) {
        return jdbc.query("""
                select id, room_id, from_message_id, to_message_id, content, model, created_at
                  from ai_summaries
                 where room_id = ?
                 order by id desc
                 limit 1
                """, (rs, i) -> toSummaryView(rs, teamId), roomId).stream().findFirst();
    }

    private AiDtos.SummaryView toSummaryView(ResultSet rs, long teamId) throws SQLException {
        AiDtos.SummaryContent c = json.readValue(rs.getString("content"), AiDtos.SummaryContent.class);
        OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
        return new AiDtos.SummaryView(rs.getLong("id"), rs.getLong("room_id"),
                (Long) rs.getObject("from_message_id"), (Long) rs.getObject("to_message_id"), c.messageCount(),
                c.decided(), c.discussing(), c.requests(),
                suggestionsCreatedAt(teamId, rs.getLong("room_id"), createdAt),
                rs.getString("model"), createdAt);
    }

    // ── 할 일 제안 ──

    public long insertSuggestion(long teamId, Long sourceMessageId, AiDtos.SuggestionPayload payload) {
        return jdbc.queryForObject("""
                insert into ai_task_suggestions (team_id, source_message_id, payload)
                values (?, ?, ?::jsonb)
                returning id
                """, Long.class, teamId, sourceMessageId, json.writeValueAsString(payload));
    }

    /**
     * 요약과 같은 트랜잭션에서 만든 제안들.
     * now() 는 트랜잭션 안에서 늘 같은 시각이라, 요약과 그때 만든 제안의 created_at 이 똑같아요.
     * 시각이 겹친 다른 방의 제안은 방으로 걸러요.
     */
    private List<AiDtos.SuggestionView> suggestionsCreatedAt(long teamId, long roomId, OffsetDateTime createdAt) {
        return jdbc.query(SUGGESTION_SELECT + " where s.team_id = ? and s.created_at = ? and " + ORIGIN_ROOM
                        + " = ? order by s.id",
                (rs, i) -> toSuggestionView(rs), teamId, createdAt, roomId);
    }

    /** 팀의 제안 중 roomIds 의 방에서 나온 것 (status 가 null 이면 전부). 방은 100개를 자르기 전에 걸러요 */
    public List<AiDtos.SuggestionView> findSuggestions(long teamId, String status, Collection<Long> roomIds) {
        if (roomIds.isEmpty()) {
            return List.of();
        }
        List<Object> args = new ArrayList<>();
        args.add(teamId);
        String sql = SUGGESTION_SELECT + " where s.team_id = ?";
        if (status != null) {
            sql += " and s.status = ?";
            args.add(status);
        }
        sql += " and " + ORIGIN_ROOM + " in (" + String.join(", ", Collections.nCopies(roomIds.size(), "?"))
                + ") order by s.id desc limit 100";
        args.addAll(roomIds);
        return jdbc.query(sql, (rs, i) -> toSuggestionView(rs), args.toArray());
    }

    public Optional<AiDtos.SuggestionView> findSuggestionView(long suggestionId) {
        return jdbc.query(SUGGESTION_SELECT + " where s.id = ?", (rs, i) -> toSuggestionView(rs), suggestionId)
                .stream().findFirst();
    }

    /** 수락·거절 전에 읽어요. 행을 잠가서 두 사람이 동시에 수락해도 카드가 하나만 생겨요 (트랜잭션 안에서) */
    public Optional<Suggestion> lockSuggestion(long suggestionId) {
        return jdbc.query("select s.id, s.team_id, s.status, s.payload, " + ORIGIN_ROOM
                        + " as origin_room_id from ai_task_suggestions s where s.id = ? for update",
                (rs, i) -> new Suggestion(rs.getLong("id"), rs.getLong("team_id"), rs.getString("status"),
                        json.readValue(rs.getString("payload"), AiDtos.SuggestionPayload.class),
                        (Long) rs.getObject("origin_room_id")),
                suggestionId).stream().findFirst();
    }

    public void decide(long suggestionId, String status, Long taskId, long userId) {
        jdbc.update("update ai_task_suggestions set status = ?, task_id = ?, decided_by = ? where id = ?",
                status, taskId, userId, suggestionId);
    }

    private static final String SUGGESTION_SELECT =
            "select s.id, s.source_message_id, s.payload, s.status, s.task_id from ai_task_suggestions s";

    /**
     * 제안(s)이 나온 방. 앞에서부터 먼저 있는 값: payload 의 방 → 근거 메시지의 방 → 같은 트랜잭션에서 만든 요약의 방.
     * 뒤의 둘은 payload 에 방이 없는 예전 행이에요. 방이 지워졌으면 null 이거나 없는 방 번호예요.
     * 시각이 같은 요약이 여러 방에 있으면 어느 방인지 몰라서 null 이에요 (비공개 방 제안이 공개 방 것이 되지 않게).
     */
    private static final String ORIGIN_ROOM = """
            coalesce((s.payload ->> 'roomId')::bigint,
                     (select m.room_id from chat_messages m where m.id = s.source_message_id),
                     (select case when count(distinct a.room_id) = 1 then min(a.room_id) end
                        from ai_summaries a join chat_rooms r on r.id = a.room_id
                       where r.team_id = s.team_id and a.created_at = s.created_at))""";

    private AiDtos.SuggestionView toSuggestionView(ResultSet rs) throws SQLException {
        AiDtos.SuggestionPayload p = json.readValue(rs.getString("payload"), AiDtos.SuggestionPayload.class);
        return new AiDtos.SuggestionView(rs.getLong("id"), p.title(), p.assigneeId(), p.assigneeName(),
                p.dueDate(), (Long) rs.getObject("source_message_id"), p.reason(), rs.getString("status"),
                (Long) rs.getObject("task_id"));
    }
}

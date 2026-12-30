package com.orbit.trip;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.TableCheck;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** trip_chat_messages 표 (여행 도우미 대화, 사람마다 따로, V60) */
@Repository
public class TripChatRepository {

    private static final Logger log = LoggerFactory.getLogger(TripChatRepository.class);
    private static final TypeReference<List<TripChatService.ChatPlace>> PLACES = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final TableCheck table;
    private final JsonMapper json = JsonMapper.builder().build();

    public TripChatRepository(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.table = new TableCheck("trip_chat_messages", "여행 도우미",
                () -> TableCheck.exists(jdbc, "trip_chat_messages"), clock);
    }

    public boolean ready() {
        return table.ready();
    }

    public record Row(long id, String role, String content, List<TripChatService.ChatPlace> places, String model,
                      Instant createdAt) {
    }

    /** 내 대화 중 최근 limit 개 (오래된 것부터) */
    public List<Row> recent(long teamId, long userId, int limit) {
        List<Row> rows = new ArrayList<>(jdbc.query("""
                select id, role, content, places::text as places, model, created_at
                  from trip_chat_messages where team_id = ? and user_id = ?
                 order by id desc limit ?""", (rs, i) -> new Row(rs.getLong("id"), rs.getString("role"),
                rs.getString("content"), readPlaces(rs.getString("places")), rs.getString("model"),
                rs.getTimestamp("created_at").toInstant()), teamId, userId, limit));
        Collections.reverse(rows);
        return rows;
    }

    public long insert(long teamId, long userId, String role, String content, List<TripChatService.ChatPlace> places,
                       String model) {
        Long id = jdbc.queryForObject("""
                insert into trip_chat_messages (team_id, user_id, role, content, places, model)
                values (?, ?, ?, ?, cast(? as jsonb), ?) returning id""", Long.class,
                teamId, userId, role, content, places == null || places.isEmpty() ? null : json.writeValueAsString(places),
                model);
        return id == null ? 0 : id;
    }

    public record Exchange(long questionId, long answerId) {
    }

    /** 질문과 답을 함께 저장해요 (한쪽만 남지 않게) */
    @Transactional
    public Exchange insertExchange(long teamId, long userId, String question, String answer,
                                   List<TripChatService.ChatPlace> places, String model) {
        long questionId = insert(teamId, userId, "user", question, null, null);
        long answerId = insert(teamId, userId, "assistant", answer, places, model);
        return new Exchange(questionId, answerId);
    }

    /** 내 대화 지우기 (새 대화) */
    public int clear(long teamId, long userId) {
        return jdbc.update("delete from trip_chat_messages where team_id = ? and user_id = ?", teamId, userId);
    }

    private List<TripChatService.ChatPlace> readPlaces(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(text, PLACES);
        } catch (JacksonException e) {
            log.warn("여행 도우미 장소 기록을 읽지 못했어요: {}", e.getOriginalMessage());
            return List.of();
        }
    }
}

package com.orbit.meeting.minutes;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** AI 회의록 DB 읽기·쓰기 */
@Repository
public class MinutesRepository {

    public record MeetingInfo(long id, long teamId, Long roomId, String title, OffsetDateTime startedAt,
                              OffsetDateTime endedAt) {
    }

    public record ChatLine(Long senderId, String content, OffsetDateTime createdAt) {
    }

    public record MinutesRow(long meetingId, String status, String summaryJson, String model, boolean truncated,
                             Integer limitMinutes, String error, int attempts, OffsetDateTime updatedAt) {
    }

    private final JdbcTemplate jdbc;

    public MinutesRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** V45 마이그레이션이 적용됐는지 (트랜잭션 안에서 불러도 안전해요) */
    public boolean schemaReady() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                                where table_schema = current_schema()
                                  and table_name = 'meeting_minutes'
                                  and column_name = 'status')""", Boolean.class));
    }

    public Optional<MeetingInfo> meeting(long meetingId) {
        return jdbc.query("select id, team_id, room_id, title, started_at, ended_at from meetings where id = ?",
                (rs, i) -> new MeetingInfo(rs.getLong(1), rs.getLong(2), (Long) rs.getObject(3), rs.getString(4),
                        rs.getObject(5, OffsetDateTime.class), rs.getObject(6, OffsetDateTime.class)),
                meetingId).stream().findFirst();
    }

    public List<Long> attendeeIds(long meetingId) {
        return jdbc.queryForList("""
                select user_id from meeting_participants where meeting_id = ?
                 group by user_id order by min(joined_at)""", Long.class, meetingId);
    }

    /**
     * 회의 채팅방의 글 (오래된 순). from 이 있으면 그 시각부터만 읽어요: 회의가 시작되기 전 글이 상한(limit)을
     * 차지하지 않게 SQL 에서 걸러요. from 이 null 이면 전부예요.
     */
    public List<ChatLine> chatMessages(long roomId, OffsetDateTime from, int limit) {
        RowMapper<ChatLine> mapper = (rs, i) -> new ChatLine((Long) rs.getObject(1), rs.getString(2),
                rs.getObject(3, OffsetDateTime.class));
        if (from == null) {
            return jdbc.query("""
                    select sender_id, content, created_at from chat_messages
                     where room_id = ? and deleted_at is null and type = 'TEXT' and content is not null
                     order by id asc limit ?""", mapper, roomId, limit);
        }
        return jdbc.query("""
                select sender_id, content, created_at from chat_messages
                 where room_id = ? and created_at >= ? and deleted_at is null and type = 'TEXT'
                   and content is not null
                 order by id asc limit ?""", mapper, roomId, from, limit);
    }

    public Optional<MinutesRow> find(long meetingId) {
        return jdbc.query("""
                select meeting_id, status, summary::text as summary, model, truncated, limit_minutes,
                       error, attempts, updated_at
                  from meeting_minutes where meeting_id = ?""",
                (rs, i) -> new MinutesRow(rs.getLong("meeting_id"), rs.getString("status"),
                        rs.getString("summary"), rs.getString("model"), rs.getBoolean("truncated"),
                        (Integer) rs.getObject("limit_minutes"), rs.getString("error"),
                        rs.getInt("attempts"), rs.getObject("updated_at", OffsetDateTime.class)),
                meetingId).stream().findFirst();
    }

    /**
     * 회의록 작성 대기열에 등록해요.
     * 이미 대기·작성 중이면 false (둘이 동시에 눌러도 한 번만 실행돼요).
     * 기존 summary 는 새 회의록이 완성될 때까지 남겨 둬요.
     */
    public boolean enqueue(long meetingId, long userId, Integer limitMinutes) {
        return jdbc.update("""
                insert into meeting_minutes (meeting_id, status, requested_by, attempts, error, claimed_at,
                                             limit_minutes, updated_at)
                values (?, 'PENDING', ?, 0, null, null, ?, now())
                on conflict (meeting_id) do update
                   set status = 'PENDING',
                       requested_by = excluded.requested_by,
                       attempts = 0,
                       error = null,
                       claimed_at = null,
                       limit_minutes = excluded.limit_minutes,
                       updated_at = now()
                 where meeting_minutes.status not in ('PENDING', 'RUNNING')""",
                meetingId, userId, limitMinutes) == 1;
    }

    /** 대기 → 작성 중. 이번이 몇 번째 시도인지 돌려줘요. 다른 서버가 먼저 가져갔으면 빈 값 */
    public Optional<Integer> claim(long meetingId) {
        return jdbc.queryForList("""
                update meeting_minutes
                   set status = 'RUNNING', claimed_at = now(), attempts = attempts + 1, updated_at = now()
                 where meeting_id = ? and status = 'PENDING'
                returning attempts""", Integer.class, meetingId).stream().findFirst();
    }

    public boolean done(long meetingId, String summaryJson, String model, boolean truncated, Integer limitMinutes) {
        return jdbc.update("""
                update meeting_minutes
                   set status = 'DONE', summary = ?::jsonb, model = ?, truncated = ?, limit_minutes = ?,
                       error = null, updated_at = now()
                 where meeting_id = ? and status = 'RUNNING'""",
                summaryJson, model, truncated, limitMinutes, meetingId) == 1;
    }

    public void fail(long meetingId, String error, boolean retry) {
        jdbc.update("""
                update meeting_minutes
                   set status = ?, error = ?, updated_at = now()
                 where meeting_id = ? and status = 'RUNNING'""",
                retry ? "PENDING" : "FAILED", cut(error), meetingId);
    }

    public List<Long> dueIds(int limit) {
        return jdbc.queryForList("""
                select meeting_id from meeting_minutes
                 where status = 'PENDING' and (claimed_at is null or claimed_at < now() - interval '1 minute')
                 order by claimed_at nulls first, updated_at asc limit ?""", Long.class, limit);
    }

    public int resetStuck(Duration olderThan, int maxAttempts) {
        return jdbc.update("""
                update meeting_minutes
                   set status = case when attempts >= ? then 'FAILED' else 'PENDING' end,
                       error = '회의록을 작성하다가 멈췄어요', updated_at = now()
                 where status = 'RUNNING' and claimed_at < now() - make_interval(secs => ?)""",
                maxAttempts, (double) olderThan.toSeconds());
    }

    private static String cut(String s) {
        return s != null && s.length() > 300 ? s.substring(0, 300) : s;
    }
}

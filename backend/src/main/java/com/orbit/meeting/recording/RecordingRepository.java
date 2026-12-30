package com.orbit.meeting.recording;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/** 회의 녹음에서 쓰는 DB 읽기·쓰기 */
@Repository
public class RecordingRepository {

    /** createdBy: 회의를 만든(주최한) 사람. 녹음은 이 사람만 켜고 끌 수 있어요 */
    public record Meeting(long id, long teamId, OffsetDateTime endedAt, Long createdBy) {
    }

    /** endedSecondsAgo: 멈춘 지 몇 초 (DB 시계). 녹음 중이면 null */
    public record Session(long id, long meetingId, Long startedBy, OffsetDateTime startedAt, long elapsedMs,
                          Double endedSecondsAgo) {
    }

    /** 녹음 한 조각 */
    public record Part(long id, long sessionId, long userId, OffsetDateTime sessionStartedAt, long offsetMs,
                       String status, String error, String segments, boolean audioDeleted) {
    }

    /** 변환할 조각. untilStopMs: 조각의 처음부터 녹음을 멈춘 때까지 (아직 녹음 중이면 null) */
    public record Job(long id, long meetingId, long teamId, String storageKey, int attempts, Long untilStopMs) {
    }

    /** 음성 파일을 지울 조각 */
    public record Audio(long id, String storageKey) {
    }

    private static final RowMapper<Session> SESSION = (rs, i) -> new Session(rs.getLong("id"),
            rs.getLong("meeting_id"), (Long) rs.getObject("started_by"),
            rs.getObject("started_at", OffsetDateTime.class), rs.getLong("elapsed_ms"),
            (Double) rs.getObject("ended_seconds"));

    /** 회의가 끝났으면 녹음도 그때 끝난 거예요 (회의 쪽 코드는 녹음을 몰라도 돼요) */
    private static final String SESSION_SELECT = """
            select s.id, s.meeting_id, s.started_by, s.started_at,
                   greatest(0, (extract(epoch from coalesce(s.ended_at, m.ended_at, now()) - s.started_at) * 1000)::bigint)
                       as elapsed_ms,
                   extract(epoch from now() - coalesce(s.ended_at, m.ended_at))::float8 as ended_seconds
              from meeting_recording_sessions s join meetings m on m.id = s.meeting_id
            """;

    private final JdbcTemplate jdbc;

    public RecordingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean tableExists() {
        return TableCheck.exists(jdbc, "meeting_recording_sessions");
    }

    // ── 회의 ──

    public Optional<Meeting> meeting(long meetingId) {
        return jdbc.query("select id, team_id, ended_at, created_by from meetings where id = ?",
                (rs, i) -> new Meeting(rs.getLong(1), rs.getLong(2), rs.getObject(3, OffsetDateTime.class),
                        (Long) rs.getObject(4)), meetingId)
                .stream().findFirst();
    }

    public boolean inMeeting(long meetingId, long userId) {
        return exists("select exists (select 1 from meeting_participants "
                + "where meeting_id = ? and user_id = ? and left_at is null)", meetingId, userId);
    }

    /** 이 녹음이 켜져 있는 동안 회의에 들어와 있던 적이 있는지 */
    public boolean attendedSession(long sessionId, long userId) {
        return exists("""
                select exists (select 1 from meeting_recording_sessions s
                                join meeting_participants p on p.meeting_id = s.meeting_id
                               where s.id = ? and p.user_id = ?
                                 and (p.left_at is null or p.left_at >= s.started_at)
                                 and (s.ended_at is null or p.joined_at <= s.ended_at))""", sessionId, userId);
    }

    // ── 녹음 켜고 끄기 ──

    public Optional<Session> activeSession(long meetingId) {
        return jdbc.query(SESSION_SELECT + " where s.meeting_id = ? and s.ended_at is null and m.ended_at is null",
                SESSION, meetingId).stream().findFirst();
    }

    public Optional<Session> session(long sessionId) {
        return jdbc.query(SESSION_SELECT + " where s.id = ?", SESSION, sessionId).stream().findFirst();
    }

    public boolean recorded(long meetingId) {
        return exists("select exists (select 1 from meeting_recording_sessions where meeting_id = ?)", meetingId);
    }

    /** 이미 녹음 중이거나 끝난 회의면 false. 둘이 동시에 눌러도 하나만 만들어져요 */
    public boolean start(long meetingId, long userId) {
        return jdbc.update("""
                insert into meeting_recording_sessions (meeting_id, started_by)
                select m.id, ? from meetings m where m.id = ? and m.ended_at is null
                on conflict do nothing""", userId, meetingId) == 1;
    }

    public boolean stop(long meetingId, long userId) {
        return jdbc.update("update meeting_recording_sessions set ended_at = now(), ended_by = ? "
                + "where meeting_id = ? and ended_at is null", userId, meetingId) == 1;
    }

    /** 끝난 회의에 켜진 채 남은 녹음을 닫아요 */
    public int closeEnded() {
        return jdbc.update("""
                update meeting_recording_sessions s set ended_at = m.ended_at
                  from meetings m where m.id = s.meeting_id and s.ended_at is null and m.ended_at is not null""");
    }

    // ── 조각 ──

    public boolean partExists(long sessionId, long userId, String clientKey) {
        return exists("select exists (select 1 from meeting_recordings "
                + "where session_id = ? and user_id = ? and client_key = ?)", sessionId, userId, clientKey);
    }

    public int countParts(long sessionId, long userId) {
        Integer n = jdbc.queryForObject("select count(*) from meeting_recordings where session_id = ? and user_id = ?",
                Integer.class, sessionId, userId);
        return n == null ? 0 : n;
    }

    /** 한 사람이 한 녹음에 올리는 것을 트랜잭션이 끝날 때까지 한 번에 하나씩만 (개수 상한을 세고 넣는 사이) */
    public void lockParts(long sessionId, long userId) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) rs -> { },
                "meeting_recordings:" + sessionId + ":" + userId);
    }

    /** 같은 조각이 이미 있으면 빈 값 */
    public Optional<Long> addPart(long meetingId, long sessionId, long userId, String clientKey, long offsetMs,
                                  int durationSec, String mimeType, String storageKey) {
        return jdbc.queryForList("""
                insert into meeting_recordings (meeting_id, session_id, user_id, client_key, offset_ms, duration_sec,
                                                mime_type, storage_key, status)
                values (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')
                on conflict do nothing returning id""",
                Long.class, meetingId, sessionId, userId, clientKey, offsetMs, durationSec, mimeType, storageKey)
                .stream().findFirst();
    }

    public List<Part> parts(long meetingId) {
        return jdbc.query("""
                select r.id, r.session_id, r.user_id, s.started_at, r.offset_ms, r.status, r.error,
                       r.segments::text as segments, r.audio_deleted_at is not null as audio_deleted
                  from meeting_recordings r join meeting_recording_sessions s on s.id = r.session_id
                 where r.meeting_id = ? order by s.started_at, r.offset_ms, r.id""",
                (rs, i) -> new Part(rs.getLong("id"), rs.getLong("session_id"), rs.getLong("user_id"),
                        rs.getObject("started_at", OffsetDateTime.class), rs.getLong("offset_ms"),
                        rs.getString("status"), rs.getString("error"), rs.getString("segments"),
                        rs.getBoolean("audio_deleted")), meetingId);
    }

    // ── 변환 ──

    /** 변환할 차례인 조각 (방금 실패한 것은 1분 쉬었다가) */
    public List<Long> dueIds(int limit) {
        return jdbc.queryForList("""
                select id from meeting_recordings
                 where status = 'PENDING' and (claimed_at is null or claimed_at < now() - interval '1 minute')
                 order by claimed_at nulls first, id limit ?""", Long.class, limit);
    }

    public Optional<Job> job(long id) {
        return jdbc.query("""
                select r.id, r.meeting_id, m.team_id, r.storage_key, r.attempts,
                       (extract(epoch from coalesce(s.ended_at, m.ended_at) - s.started_at) * 1000)::bigint - r.offset_ms
                  from meeting_recordings r join meetings m on m.id = r.meeting_id
                  left join meeting_recording_sessions s on s.id = r.session_id
                 where r.id = ? and r.status = 'PENDING' and r.audio_deleted_at is null""",
                (rs, i) -> new Job(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getInt(5),
                        (Long) rs.getObject(6)), id)
                .stream().findFirst();
    }

    /** 대기 → 변환 중. 이번이 몇 번째 시도인지 돌려줘요. 다른 서버가 먼저 가져갔으면 빈 값 */
    public Optional<Integer> claim(long id) {
        return jdbc.queryForList("update meeting_recordings set status = 'RUNNING', claimed_at = now(), "
                + "attempts = attempts + 1, updated_at = now() where id = ? and status = 'PENDING' returning attempts",
                Integer.class, id).stream().findFirst();
    }

    /**
     * 이 서버에서 못 읽는 조각: 차례만 뒤로. 파일이 다른 팀원 PC 의 서버 디스크에 있을 수 있어서 대기는 그대로 둬요.
     * 다만 처음 못 읽은 때부터 giveUpAfter 가 지나도 아무 서버도 못 읽으면 FAILED 로 끝내요 (영원히 PENDING 방지).
     * 시계는 새 칸 없이 error(같은 문구) + updated_at 으로 만들어요: 같은 문구면 updated_at 을 그대로 두고,
     * 다른 문구(또는 없음)면 문구를 넣으면서 updated_at 을 지금으로 바꿔 시계를 새로 시작해요.
     *
     * @return 이번에 FAILED 가 됐으면 true
     */
    public boolean postpone(long id, String error, Duration giveUpAfter) {
        String text = cut(error);
        double secs = (double) giveUpAfter.toSeconds();
        List<String> status = jdbc.queryForList("""
                update meeting_recordings
                   set status = case when error = ? and updated_at < now() - make_interval(secs => ?)
                                     then 'FAILED' else status end,
                       updated_at = case when error = ? and updated_at >= now() - make_interval(secs => ?)
                                         then updated_at else now() end,
                       error = ?,
                       claimed_at = now()
                 where id = ? and status = 'PENDING'
                returning status""", String.class, text, secs, text, secs, text, id);
        return status.size() == 1 && "FAILED".equals(status.get(0));
    }

    /** AI 서버가 준비되지 않음: 시도 횟수에 넣지 않고 다시 대기로 */
    public void release(long id) {
        jdbc.update("update meeting_recordings set status = 'PENDING', attempts = greatest(attempts - 1, 0), "
                + "updated_at = now() where id = ? and status = 'RUNNING'", id);
    }

    /** 그 사이 지워졌으면 false */
    public boolean done(long id, String status, String segmentsJson, String model) {
        return jdbc.update("update meeting_recordings set status = ?, segments = ?::jsonb, model = ?, error = null, "
                + "updated_at = now() where id = ? and status = 'RUNNING'", status, segmentsJson, model, id) == 1;
    }

    public void fail(long id, String error, boolean retry) {
        jdbc.update("update meeting_recordings set status = ?, error = ?, updated_at = now() "
                + "where id = ? and status = 'RUNNING'", retry ? "PENDING" : "FAILED", cut(error), id);
    }

    /** 변환 중에 서버가 꺼져 남은 것 */
    public int resetStuck(Duration olderThan, int maxAttempts) {
        return jdbc.update("""
                update meeting_recordings
                   set status = case when attempts >= ? then 'FAILED' else 'PENDING' end,
                       error = '변환하다가 멈췄어요', updated_at = now()
                 where status = 'RUNNING' and claimed_at < now() - make_interval(secs => ?)""",
                maxAttempts, (double) olderThan.toSeconds());
    }

    public int retryFailed(long meetingId) {
        return jdbc.update("update meeting_recordings set status = 'PENDING', attempts = 0, error = null, "
                + "claimed_at = null, updated_at = now() "
                + "where meeting_id = ? and status = 'FAILED' and audio_deleted_at is null", meetingId);
    }

    // ── 음성 파일 정리 ──

    /** 변환이 끝났거나, 실패한 지 오래된 것 */
    public List<Audio> audioToDelete(int failedDays, int limit) {
        return jdbc.query("""
                select id, storage_key from meeting_recordings
                 where audio_deleted_at is null
                   and (status in ('DONE', 'EMPTY')
                        or (status = 'FAILED' and updated_at < now() - make_interval(days => ?)))
                 order by id limit ?""", (rs, i) -> new Audio(rs.getLong(1), rs.getString(2)), failedDays, limit);
    }

    /** 그 사이 다시 시도를 눌렀으면 false */
    public boolean markAudioDeleted(long id) {
        return jdbc.update("update meeting_recordings set audio_deleted_at = now() "
                + "where id = ? and audio_deleted_at is null and status in ('DONE', 'EMPTY', 'FAILED')", id) == 1;
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }

    private static String cut(String s) {
        return s != null && s.length() > 300 ? s.substring(0, 300) : s;
    }
}

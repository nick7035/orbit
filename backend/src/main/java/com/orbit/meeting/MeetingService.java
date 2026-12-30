package com.orbit.meeting;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.ApiException;
import com.orbit.common.TableCheck;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.meeting.MeetingDtos.JoinedMeeting;
import com.orbit.meeting.MeetingDtos.MeetingDto;
import com.orbit.meeting.MeetingDtos.MeetingEvent;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;

/**
 * 회의실: 회의 만들기·입장·퇴장·종료와, 음성·화면 공유(WebRTC) 연결 정보 전달.
 *
 * <p>소리와 화면은 서버를 거치지 않고 참여자끼리 바로 주고받아요(P2P). 서버는 "누가 들어와 있는지"와
 * 연결에 필요한 정보(offer/answer/candidate)만 전달해요. 회의 중 채팅은 회의마다 만든 채팅방(type=MEETING)을 써요.
 */
@Service
public class MeetingService {

    static final String QUEUE = "/queue/meetings";
    /** 회의 화면의 신호가 이만큼 없으면 나간 것으로 봐요 */
    static final double SEEN_TTL_SECONDS = 150;
    /** 회의 상태를 바꾸는 쪽끼리 줄을 서요. 참여·녹음 표의 FK 검사(KEY SHARE)와는 부딪히지 않아요 */
    private static final String LOCK = " for no key update";
    /** 행을 지울 때 */
    private static final String LOCK_FOR_DELETE = " for update";

    private record Row(long id, long teamId, Long roomId, String title, OffsetDateTime scheduledAt,
                       OffsetDateTime startedAt, OffsetDateTime endedAt, Long createdBy) {
    }

    private static final RowMapper<Row> ROW = (rs, i) -> new Row(
            rs.getLong("id"), rs.getLong("team_id"), (Long) rs.getObject("room_id"), rs.getString("title"),
            rs.getObject("scheduled_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
            rs.getObject("ended_at", OffsetDateTime.class), (Long) rs.getObject("created_by"));

    private static final String COLUMNS =
            "id, team_id, room_id, title, scheduled_at, started_at, ended_at, created_by";

    /** 정리할 참여자 */
    record Participant(long meetingId, long userId) {
    }

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TeamLookup teamAccess;
    private final RealtimeRelay realtime;
    private final NotificationService notifications;
    /** meeting_participants.last_seen_at (V61). 없으면 끊긴 연결로만 정리해요 */
    private final TableCheck seenSchema;

    public MeetingService(JdbcTemplate jdbc, NamedParameterJdbcTemplate named, TeamLookup teamAccess,
                          RealtimeRelay realtime, NotificationService notifications) {
        this.jdbc = jdbc;
        this.named = named;
        this.teamAccess = teamAccess;
        this.realtime = realtime;
        this.notifications = notifications;
        this.seenSchema = new TableCheck("meeting_participants.last_seen_at", "회의 참여 확인",
                this::seenColumnExists, Clock.systemUTC());
    }

    private boolean seenColumnExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                                where table_schema = current_schema()
                                  and table_name = 'meeting_participants'
                                  and column_name = 'last_seen_at')""", Boolean.class));
    }

    boolean seenReady() {
        return seenSchema.ready();
    }

    // ------------------------------------------------------------------ 조회

    /** 끝난 회의를 한 번에 이만큼씩 보내요 (회의 내역 "더 보기") */
    static final int ENDED_PAGE = 50;

    /**
     * 팀의 회의 목록 (최신순). before 가 없으면 안 끝난 회의(진행 중·예정) 전부와 끝난 회의 최근 50개,
     * before 가 있으면 그 id 보다 오래된 끝난 회의 50개만. 끝난 회의가 50개면 더 있을 수 있어요
     */
    @Transactional(readOnly = true)
    public List<MeetingDto> list(long teamId, long userId, Long before) {
        teamAccess.requireMember(teamId, userId);
        List<Row> rows = new ArrayList<>();
        if (before == null) {
            rows.addAll(jdbc.query("select " + COLUMNS
                    + " from meetings where team_id = ? and ended_at is null order by id desc", ROW, teamId));
            rows.addAll(jdbc.query("select " + COLUMNS
                    + " from meetings where team_id = ? and ended_at is not null order by id desc limit ?",
                    ROW, teamId, ENDED_PAGE));
        } else {
            rows.addAll(jdbc.query("select " + COLUMNS
                    + " from meetings where team_id = ? and ended_at is not null and id < ? order by id desc limit ?",
                    ROW, teamId, before, ENDED_PAGE));
        }
        rows.sort(Comparator.comparingLong(Row::id).reversed());
        return toDtos(rows);
    }


    @Transactional(readOnly = true)
    public MeetingDto get(long meetingId, long userId) {
        Row row = requireMeeting(meetingId);
        teamAccess.requireMember(row.teamId(), userId);
        return toDtos(List.of(row)).getFirst();
    }

    // ------------------------------------------------------------------ 만들기·입장·퇴장·종료

    @Transactional
    public MeetingDto create(long teamId, long userId, String title, OffsetDateTime scheduledAt) {
        teamAccess.requireMember(teamId, userId);
        String name = title.strip();
        Long roomId = jdbc.queryForObject(
                "insert into chat_rooms (team_id, type, name) values (?, 'MEETING', ?) returning id",
                Long.class, teamId, name);
        Long id = jdbc.queryForObject(
                "insert into meetings (team_id, room_id, title, scheduled_at, created_by) values (?, ?, ?, ?, ?) returning id",
                Long.class, teamId, roomId, name, scheduledAt, userId);

        if (scheduledAt != null) {
            String when = whenText(scheduledAt);
            notifications.send(Notice.of(NotificationType.MEETING, teamId, "'" + name + "' 회의가 예약됐어요")
                    .push("회의가 예약됐어요")
                    .body(when).link(link(teamId, id)).from(userId), memberIds(teamId));
        }
        notifyTeamChanged(teamId, id, userId);
        return get(id, userId);
    }

    /** 알림에 적는 예약 시각. 화면이 UTC(Z)로 보내서 한국 시간으로 바꿔요 */
    static String whenText(OffsetDateTime scheduledAt) {
        return scheduledAt.atZoneSameInstant(ZoneId.of("Asia/Seoul"))
                .format(DateTimeFormatter.ofPattern("M월 d일 a h:mm", Locale.KOREA));
    }

    @Transactional
    public JoinedMeeting join(long meetingId, long userId) {
        teamAccess.requireMember(requireMeeting(meetingId).teamId(), userId); // 남의 팀 회의는 잠그지 않아요
        Row row = requireLocked(meetingId, LOCK);
        teamAccess.requireMember(row.teamId(), userId); // 기다리는 사이 팀에서 빠졌을 수 있어요
        if (row.endedAt() != null) {
            throw ApiException.conflict("이미 끝난 회의예요.");
        }

        boolean firstEntry = row.startedAt() == null;
        if (firstEntry) {
            jdbc.update("update meetings set started_at = now() where id = ? and started_at is null", meetingId);
        }
        Integer open = jdbc.queryForObject(
                "select count(*) from meeting_participants where meeting_id = ? and user_id = ? and left_at is null",
                Integer.class, meetingId, userId);
        boolean newlyJoined = open == null || open == 0;
        // 이미 들어와 있어도 행을 새로 만들어요. 예전 접속이 끊긴 서버가 30초 뒤 예전 행을 닫아도 이번 입장은 남게요
        if (!newlyJoined) {
            jdbc.update("update meeting_participants set left_at = now() where meeting_id = ? and user_id = ? and left_at is null",
                    meetingId, userId);
        }
        Long participationId = jdbc.queryForObject(
                "insert into meeting_participants (meeting_id, user_id) values (?, ?) returning id",
                Long.class, meetingId, userId);

        UserBrief me = teamAccess.user(row.teamId(), userId);
        if (newlyJoined) {
            for (long uid : activeUserIds(meetingId)) {
                if (uid != userId) {
                    emit(uid, new MeetingEvent("PARTICIPANT_JOINED", meetingId, row.teamId(), me, null, null));
                }
            }
        }
        if (firstEntry) {
            notifications.send(Notice.of(NotificationType.MEETING, row.teamId(), "'" + row.title() + "' 회의가 시작됐어요")
                    .push("회의가 시작됐어요")
                    .body(me.name() + "님이 들어와 있어요").link(link(row.teamId(), meetingId)).from(userId),
                    memberIds(row.teamId()));
        }
        notifyTeamChanged(row.teamId(), meetingId, userId);
        return new JoinedMeeting(toDtos(List.of(requireMeeting(meetingId))).getFirst(), participationId);
    }

    /** participationId: 입장할 때 받은 번호. 같은 사람이 다른 탭으로 또 들어왔으면 그 참여는 닫지 않아요. null 이면(예전 화면) 모두 닫아요 */
    @Transactional
    public void leave(long meetingId, long userId, Long participationId) {
        teamAccess.requireMember(requireMeeting(meetingId).teamId(), userId);
        Row row = requireLocked(meetingId, LOCK);
        if (participationId == null) {
            removeParticipant(row, userId, "");
        } else {
            removeParticipant(row, userId, " and id = ?", participationId);
        }
    }

    /**
     * 팀에서 빠진 사람을 그 팀의 진행 중 회의에서 내보내요.
     * 참여자로 먼저 거르지 않고 안 끝난 회의를 모두 잠가요. 마침 들어오는 중인 입장까지 보고 내보내게요
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void removeFromTeamMeetings(long teamId, long userId) {
        jdbc.queryForList("select id from meetings where team_id = ? and ended_at is null order by id",
                Long.class, teamId)
                .forEach(id -> lockMeeting(id, LOCK).ifPresent(row -> removeParticipant(row, userId, "")));
    }

    /**
     * 접속이 끊긴 채 돌아오지 않는 사람을 진행 중 회의에서 내보내요. 끊긴 뒤에 다시 들어온 것은 남겨요.
     * 회의 화면의 신호를 받은 적 있는 참여는 여기서 건드리지 않아요 ({@link #removeUnseen})
     */
    @Transactional
    public void removeFromActiveMeetings(long userId, Instant disconnectedAt) {
        // 서버 PC 와 DB 의 시계가 다를 수 있어서, 시각이 아니라 "끊긴 지 몇 초" 를 DB 시계에서 빼요
        double secondsAgo = Duration.between(disconnectedAt, Instant.now()).toMillis() / 1000.0;
        boolean seen = seenSchema.ready();
        jdbc.queryForList("""
                select distinct m.id from meetings m join meeting_participants p on p.meeting_id = m.id
                 where m.ended_at is null and p.user_id = ? and p.left_at is null
                   and p.joined_at < now() - make_interval(secs => ?)"""
                        + (seen ? " and p.last_seen_at is null" : "") + " order by m.id",
                Long.class, userId, secondsAgo)
                .forEach(id -> lockMeeting(id, LOCK).ifPresent(row -> removeParticipant(row, userId,
                        " and joined_at < now() - make_interval(secs => ?)"
                                + (seen ? " and last_seen_at is null" : ""), secondsAgo)));
    }

    // ------------------------------------------------------------------ 회의 화면 신호 (V61. 부르는 쪽: MeetingPresence)

    /** 회의 화면이 살아 있어요. 열린 참여이고 지금도 그 팀의 팀원일 때만 */
    public void touch(long meetingId, long userId) {
        if (!seenSchema.ready()) {
            return;
        }
        jdbc.update("""
                update meeting_participants p set last_seen_at = now()
                  from meetings m
                 where m.id = p.meeting_id and p.meeting_id = ? and p.user_id = ? and p.left_at is null
                   and exists (select 1 from team_members t where t.team_id = m.team_id and t.user_id = p.user_id)""",
                meetingId, userId);
    }

    /** 신호가 끊긴 지 오래된 참여 */
    List<Participant> unseenParticipants() {
        return participants("""
                select distinct meeting_id, user_id from meeting_participants
                 where left_at is null and last_seen_at < now() - make_interval(secs => ?)
                 order by meeting_id, user_id""", SEEN_TTL_SECONDS);
    }

    /** 신호가 끊긴 사람 한 명 내보내기. 여러 서버가 같이 해도 잠근 뒤 조건을 다시 봐서 한 번만 바뀌어요 */
    @Transactional
    public void removeUnseen(long meetingId, long userId) {
        lockMeeting(meetingId, LOCK).ifPresent(row -> removeParticipant(row, userId,
                " and last_seen_at < now() - make_interval(secs => ?)", SEEN_TTL_SECONDS));
    }

    /** 끝난 회의에 열린 채 남은 참여를 닫아요 */
    public void closeRowsOfEndedMeetings() {
        jdbc.update("""
                update meeting_participants p set left_at = greatest(p.joined_at, m.ended_at)
                  from meetings m
                 where m.id = p.meeting_id and m.ended_at is not null and p.left_at is null""");
    }

    /** 신호를 받은 적 없이 12시간 넘게 열려 있는 참여 */
    List<Participant> expiredParticipants() {
        return participants("""
                select distinct p.meeting_id, p.user_id from meeting_participants p
                  join meetings m on m.id = p.meeting_id
                 where m.ended_at is null and p.left_at is null and p.last_seen_at is null
                   and p.joined_at < now() - interval '12 hours'
                 order by p.meeting_id, p.user_id""");
    }

    /** 12시간 뒤에 나간 것으로 적어요. 아무도 안 남은 회의는 {@link #endIfEmpty} 가 끝내요 */
    @Transactional
    public void closeExpired(long meetingId, long userId) {
        lockMeeting(meetingId, LOCK).ifPresent(row -> {
            int changed = jdbc.update("""
                    update meeting_participants set left_at = joined_at + interval '12 hours'
                     where meeting_id = ? and user_id = ? and left_at is null and last_seen_at is null
                       and joined_at < now() - interval '12 hours'""", meetingId, userId);
            if (changed > 0) {
                notifyTeamChanged(row.teamId(), meetingId, userId);
            }
        });
    }

    /** 시작한 지 10분이 지났는데 아무도 없는 채 안 끝난 회의 */
    List<Long> emptyMeetings() {
        return jdbc.queryForList("""
                select m.id from meetings m
                 where m.ended_at is null and m.started_at < now() - interval '10 minutes'
                   and not exists (select 1 from meeting_participants p
                                    where p.meeting_id = m.id and p.left_at is null)
                 order by m.id""", Long.class);
    }

    @Transactional
    public void endIfEmpty(long meetingId) {
        lockMeeting(meetingId, LOCK).ifPresent(row -> {
            // greatest 는 null 을 빼고 골라서, 참여 기록이 없으면 시작 시각이에요
            int changed = jdbc.update("""
                    update meetings m
                       set ended_at = greatest(m.started_at,
                                (select max(p.left_at) from meeting_participants p where p.meeting_id = m.id))
                     where m.id = ? and m.ended_at is null and m.started_at < now() - interval '10 minutes'
                       and not exists (select 1 from meeting_participants p
                                        where p.meeting_id = m.id and p.left_at is null)""", meetingId);
            if (changed > 0) {
                notifyTeamChanged(row.teamId(), meetingId, 0);
            }
        });
    }

    private List<Participant> participants(String sql, Object... args) {
        return jdbc.query(sql, (rs, i) -> new Participant(rs.getLong(1), rs.getLong(2)), args);
    }

    /** @param condition 닫을 행을 더 좁히는 SQL. row 는 잠그고 읽은 회의예요 */
    private void removeParticipant(Row row, long userId, String condition, Object... conditionArgs) {
        long meetingId = row.id();
        List<Object> args = new ArrayList<>(List.of(meetingId, userId));
        args.addAll(List.of(conditionArgs));
        int changed = jdbc.update("update meeting_participants set left_at = now() "
                + "where meeting_id = ? and user_id = ? and left_at is null" + condition, args.toArray());
        if (changed == 0) {
            return;
        }
        List<Long> remaining = activeUserIds(meetingId);
        if (remaining.contains(userId)) {
            return; // 더 새로 들어온 행이 남아 있으면 나간 게 아니에요
        }
        UserBrief me = teamAccess.user(row.teamId(), userId);
        for (long uid : remaining) {
            emit(uid, new MeetingEvent("PARTICIPANT_LEFT", meetingId, row.teamId(), me, null, null));
        }
        // 마지막 사람이 나가면 회의 종료
        if (remaining.isEmpty() && row.endedAt() == null && row.startedAt() != null) {
            jdbc.update("update meetings set ended_at = now() where id = ? and ended_at is null", meetingId);
        }
        notifyTeamChanged(row.teamId(), meetingId, userId);
    }

    @Transactional
    public void end(long meetingId, long userId) {
        String denied = "회의를 만든 사람이나 팀장만 모두를 내보내고 끝낼 수 있어요.";
        requireOwnerOrLeader(requireMeeting(meetingId), userId, denied);
        Row row = requireLocked(meetingId, LOCK);
        requireOwnerOrLeader(row, userId, denied);
        if (row.endedAt() != null) {
            return;
        }
        List<Long> active = activeUserIds(meetingId);
        jdbc.update("update meeting_participants set left_at = now() where meeting_id = ? and left_at is null", meetingId);
        jdbc.update("update meetings set ended_at = now(), started_at = coalesce(started_at, now()) where id = ?", meetingId);
        UserBrief me = teamAccess.user(row.teamId(), userId);
        for (long uid : active) {
            emit(uid, new MeetingEvent("MEETING_ENDED", meetingId, row.teamId(), me, null, null));
        }
        notifyTeamChanged(row.teamId(), meetingId, userId);
    }

    /**
     * 시작 전 회의 취소 (예약했거나, "지금 시작" 으로 만들고 아무도 안 들어간 것). 만든 사람 또는 팀장만.
     * 회의 행과 회의 채팅방을 지워요. 딸린 참여자·녹음·회의록은 FK on delete cascade 로 함께 지워지고,
     * 채팅방을 지우면 방의 메시지도 cascade 로 지워져요 (시작 전 회의라 보통 비어 있어요).
     */
    @Transactional
    public void cancel(long meetingId, long userId) {
        String denied = "회의를 만든 사람이나 팀장만 예약을 취소할 수 있어요.";
        requireOwnerOrLeader(requireMeeting(meetingId), userId, denied);
        Row row = requireLocked(meetingId, LOCK_FOR_DELETE);
        requireOwnerOrLeader(row, userId, denied);
        if (row.startedAt() != null || row.endedAt() != null) {
            throw ApiException.conflict("이미 시작한 회의는 취소할 수 없어요.");
        }
        // 잠그지 않는 예전 서버가 같은 DB 에서 그 사이 시작했을 수 있어요: 시작 전일 때만 지우고, 못 지웠으면 거절해요
        int removed = jdbc.update("delete from meetings where id = ? and started_at is null and ended_at is null", meetingId);
        if (removed == 0) {
            throw ApiException.conflict("이미 시작한 회의는 취소할 수 없어요.");
        }
        if (row.roomId() != null) {
            jdbc.update("delete from chat_rooms where id = ? and team_id = ? and type = 'MEETING'", row.roomId(), row.teamId());
        }
        if (row.scheduledAt() != null) { // 시간 없이 만든 회의는 만들 때도 알리지 않았어요
            notifications.send(Notice.of(NotificationType.MEETING, row.teamId(), "'" + row.title() + "' 회의 예약이 취소됐어요")
                    .push("회의가 취소됐어요")
                    .body(whenText(row.scheduledAt())).from(userId), memberIds(row.teamId()));
        }
        notifyTeamChanged(row.teamId(), meetingId, userId);
    }

    /**
     * 끝난 회의의 내역 삭제. 만든 사람 또는 팀장만.
     * 회의 행과 회의 채팅방을 지워요. 참여 기록·녹음·회의록은 FK on delete cascade 로 함께 지워지고,
     * 채팅방을 지우면 방의 메시지도 cascade 로 지워져요.
     *
     * @return 함께 지워야 할 녹음 파일의 저장 키. DB 에서 지운 게 확정된 뒤(commit) 지우도록 부른 쪽에 넘겨요
     */
    @Transactional
    public List<String> deleteHistory(long meetingId, long userId) {
        String denied = "회의를 만든 사람이나 팀장만 회의 내역을 지울 수 있어요.";
        requireOwnerOrLeader(requireMeeting(meetingId), userId, denied);
        Row row = requireLocked(meetingId, LOCK_FOR_DELETE);
        requireOwnerOrLeader(row, userId, denied);
        if (row.endedAt() == null) {
            throw ApiException.conflict("끝난 회의만 지울 수 있어요.");
        }
        List<String> audio = jdbc.queryForList(
                "select storage_key from meeting_recordings where meeting_id = ? and audio_deleted_at is null and storage_key is not null",
                String.class, meetingId);
        jdbc.update("delete from meetings where id = ?", meetingId);
        if (row.roomId() != null) {
            jdbc.update("delete from chat_rooms where id = ? and team_id = ? and type = 'MEETING'", row.roomId(), row.teamId());
        }
        notifyTeamChanged(row.teamId(), meetingId, userId);
        return audio;
    }

    // ------------------------------------------------------------------ 연결 정보 전달

    /** 같은 회의에 들어와 있는 사람끼리만 주고받을 수 있어요 */
    public void signal(long meetingId, long fromUserId, long toUserId, String kind, Object data) {
        Row row = requireMeeting(meetingId);
        if (row.endedAt() != null) {
            throw ApiException.conflict("이미 끝난 회의예요.");
        }
        // 회의 중에 팀에서 빠진 사람은 더 주고받을 수 없어요
        if (!teamAccess.isMember(row.teamId(), fromUserId) || !teamAccess.isMember(row.teamId(), toUserId)) {
            throw ApiException.forbidden("이 팀의 팀원끼리만 보낼 수 있어요.");
        }
        Set<Long> active = new LinkedHashSet<>(activeUserIds(meetingId));
        if (!active.contains(fromUserId) || !active.contains(toUserId) || fromUserId == toUserId) {
            throw ApiException.forbidden("같은 회의에 있는 사람에게만 보낼 수 있어요.");
        }
        UserBrief from = teamAccess.user(row.teamId(), fromUserId);
        emit(toUserId, new MeetingEvent("SIGNAL", meetingId, row.teamId(), from, kind, data));
    }

    // ------------------------------------------------------------------ 내부

    private Row requireMeeting(long meetingId) {
        List<Row> rows = jdbc.query("select " + COLUMNS + " from meetings where id = ?", ROW, meetingId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("회의");
        }
        return rows.getFirst();
    }

    /** 회의 행을 잠그고 지금 값을 읽어요 (트랜잭션 안에서). 그 사이 지워졌으면 빈 값 */
    private Optional<Row> lockMeeting(long meetingId, String lock) {
        return jdbc.query("select " + COLUMNS + " from meetings where id = ?" + lock, ROW, meetingId)
                .stream().findFirst();
    }

    private Row requireLocked(long meetingId, String lock) {
        return lockMeeting(meetingId, lock).orElseThrow(() -> ApiException.notFound("회의"));
    }

    private void requireOwnerOrLeader(Row row, long userId, String denied) {
        teamAccess.requireMember(row.teamId(), userId);
        boolean owner = row.createdBy() != null && row.createdBy() == userId;
        if (!owner && !teamAccess.isLeader(row.teamId(), userId)) {
            throw ApiException.forbidden(denied);
        }
    }

    private List<Long> activeUserIds(long meetingId) {
        return jdbc.queryForList(
                "select distinct user_id from meeting_participants where meeting_id = ? and left_at is null",
                Long.class, meetingId);
    }

    private List<Long> memberIds(long teamId) {
        return teamAccess.members(teamId).stream().map(UserBrief::id).toList();
    }

    private static String link(long teamId, long meetingId) {
        return "/teams/" + teamId + "/meeting?meeting=" + meetingId;
    }

    private void emit(long userId, MeetingEvent event) {
        realtime.toUser(userId, QUEUE, event);
    }

    /** 팀원 모두에게 "목록을 새로 불러와요" 신호 */
    private void notifyTeamChanged(long teamId, long meetingId, long actorId) {
        Set<Long> receivers = new LinkedHashSet<>(memberIds(teamId));
        // 팀에서 빠져서 회의에서도 나가게 된 사람: 이제 팀원이 아니지만, 알려야 그 화면이 마이크를 끄고 회의를 닫아요
        if (actorId > 0) {
            receivers.add(actorId);
        }
        for (long uid : receivers) {
            emit(uid, new MeetingEvent("MEETING_CHANGED", meetingId, teamId, null, null, null));
        }
    }

    private List<MeetingDto> toDtos(List<Row> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> ids = rows.stream().map(Row::id).toList();
        Map<Long, List<Long>> activeByMeeting = new LinkedHashMap<>();
        named.query("select distinct meeting_id, user_id from meeting_participants where meeting_id in (:ids) and left_at is null",
                new MapSqlParameterSource("ids", ids),
                rs -> {
                    activeByMeeting.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
                });
        Map<Long, List<Long>> everByMeeting = new LinkedHashMap<>();
        named.query("""
                select meeting_id, user_id from meeting_participants where meeting_id in (:ids)
                group by meeting_id, user_id order by meeting_id, min(joined_at)""",
                new MapSqlParameterSource("ids", ids),
                rs -> {
                    everByMeeting.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
                });
        Set<Long> userIds = new LinkedHashSet<>();
        activeByMeeting.values().forEach(userIds::addAll);
        everByMeeting.values().forEach(userIds::addAll);
        rows.stream().map(Row::createdBy).filter(java.util.Objects::nonNull).forEach(userIds::add);
        Map<Long, UserBrief> users = teamAccess.users(rows.getFirst().teamId(), userIds);

        return rows.stream().map(r -> {
            String status = r.endedAt() != null ? "ENDED" : r.startedAt() != null ? "LIVE" : "SCHEDULED";
            List<UserBrief> people = activeByMeeting.getOrDefault(r.id(), List.of()).stream()
                    .map(users::get).filter(java.util.Objects::nonNull).collect(Collectors.toList());
            List<UserBrief> attendees = everByMeeting.getOrDefault(r.id(), List.of()).stream()
                    .map(users::get).filter(java.util.Objects::nonNull).collect(Collectors.toList());
            return new MeetingDto(r.id(), r.teamId(), r.roomId(), r.title(), status, r.scheduledAt(),
                    r.startedAt(), r.endedAt(), r.createdBy() == null ? null : users.get(r.createdBy()), people,
                    attendees);
        }).toList();
    }
}

package com.orbit.notification;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 알림을 눌렀을 때 가려는 곳이 아직 있는지 봐요.
 * 끝난 회의·지운 할 일·휴지통에 간 파일처럼 이미 없어진 것이면 화면을 옮기지 않고 이유를 알려 줘요.
 *
 * <p>알림의 link_url 을 읽어서 판단해요 (알림을 만드는 곳마다 링크 모양이 정해져 있어요):
 * <ul>
 *   <li>/teams/{팀} … — 그 팀의 팀원인지</li>
 *   <li>…/meeting?meeting={회의} — 회의가 있는지, 끝났는지</li>
 *   <li>…/board?task={할 일} — 할 일이 있는지</li>
 *   <li>…/cloud?file={파일} — 파일이 있는지, 휴지통에 있는지</li>
 *   <li>…/cloud?folder={폴더} — 폴더가 이 팀에 있는지</li>
 *   <li>…/chat?room={방}&amp;message={메시지} — 방·메시지가 있는지, 지운 메시지인지</li>
 *   <li>…/chat?notice={공지} — 공지가 있는지</li>
 * </ul>
 * 모르는 모양의 링크(외주 계약 등)는 그대로 열어요.
 */
@Component
public class NotificationTargetCheck {

    /** ok=false 면 message 를 보여 주고 화면은 옮기지 않아요 */
    public record Result(boolean ok, String message, String link, Long teamId, boolean meetingRoom) {
        Result(boolean ok, String message) {
            this(ok, message, null, null, false);
        }
        static final Result OK = new Result(true, null);

        static Result gone(String message) {
            return new Result(false, message);
        }
    }

    private static final Pattern TEAM = Pattern.compile("^/teams/(\\d+)(?:[/?#].*)?$");

    private final JdbcTemplate jdbc;

    public NotificationTargetCheck(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 내 알림 하나의 갈 곳 확인. 내 알림이 아니거나 없으면 null */
    public Result checkNotification(long userId, long notificationId) {
        var rows = jdbc.query("select link_url, team_id from notifications where id = ? and user_id = ?",
                (rs, i) -> new Result(true, null, rs.getString(1), rs.getObject(2, Long.class), false),
                notificationId, userId);
        if (rows.isEmpty()) {
            return null;
        }
        Result row = rows.getFirst();
        Result target = check(userId, row.link());
        Long room = row.link() == null ? null : id(query(row.link()), "room");
        boolean meeting = target.ok() && room != null && exists(
                "select exists(select 1 from chat_rooms where id = ? and team_id = ? and type = 'MEETING')",
                room, row.teamId());
        return new Result(target.ok(), target.message(), row.link(), row.teamId(), meeting);
    }

    Result check(long userId, String link) {
        if (link == null || link.isBlank()) {
            return Result.OK;
        }
        Matcher team = TEAM.matcher(link);
        if (!team.matches()) {
            return Result.OK;
        }
        long teamId = Long.parseLong(team.group(1));
        if (!exists("select exists(select 1 from team_members where team_id = ? and user_id = ?)", teamId, userId)) {
            return Result.gone("이 팀의 팀원이 아니거나 없어진 팀이에요.");
        }
        Map<String, String> q = query(link);

        Long meeting = id(q, "meeting");
        if (meeting != null) {
            List<OffsetDateTime> ended = jdbc.query("select ended_at from meetings where id = ? and team_id = ?",
                    (rs, i) -> rs.getObject(1, OffsetDateTime.class), meeting, teamId);
            if (ended.isEmpty()) {
                return Result.gone("취소됐거나 지워진 회의예요.");
            }
            if (ended.getFirst() != null) {
                return Result.gone("이미 종료된 회의예요.");
            }
        }
        Long task = id(q, "task");
        if (task != null && !exists("select exists(select 1 from tasks where id = ? and team_id = ?)", task, teamId)) {
            return Result.gone("지워진 할 일이에요.");
        }
        Long file = id(q, "file");
        if (file != null) {
            List<OffsetDateTime> deleted = jdbc.query("select deleted_at from files where id = ? and team_id = ?",
                    (rs, i) -> rs.getObject(1, OffsetDateTime.class), file, teamId);
            if (deleted.isEmpty()) {
                return Result.gone("영구 삭제된 파일이에요.");
            }
            if (deleted.getFirst() != null) {
                return Result.gone("휴지통으로 옮겨진 파일이에요.");
            }
        }
        Long folder = id(q, "folder");
        if (folder != null && !exists("select exists(select 1 from folders where id = ? and team_id = ?)", folder, teamId)) {
            return Result.gone("지워진 폴더예요.");
        }
        if (folder != null && exists("select exists(select 1 from folders where id = ? and deleted_at is not null)", folder)) {
            return Result.gone("휴지통으로 옮겨진 폴더예요.");
        }
        Long room = id(q, "room");
        if (room != null && !exists("select exists(select 1 from chat_rooms where id = ? and team_id = ?)", room, teamId)) {
            return Result.gone("없어진 채팅방이에요.");
        }
        Long message = id(q, "message");
        if (message != null) {
            List<OffsetDateTime> deleted = jdbc.query(
                    "select m.deleted_at from chat_messages m join chat_rooms r on r.id = m.room_id where m.id = ? and r.team_id = ?",
                    (rs, i) -> rs.getObject(1, OffsetDateTime.class), message, teamId);
            if (deleted.isEmpty() || deleted.getFirst() != null) {
                return Result.gone("지워진 메시지예요.");
            }
        }
        Long notice = id(q, "notice");
        if (notice != null && !exists("select exists(select 1 from team_notices where id = ? and team_id = ?)", notice, teamId)) {
            return Result.gone("지워진 공지예요.");
        }
        return Result.OK;
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }

    /** "?a=1&b=2" → {a=1, b=2} (# 뒤는 빼요) */
    static Map<String, String> query(String link) {
        int at = link.indexOf('?');
        if (at < 0) {
            return Map.of();
        }
        String qs = link.substring(at + 1);
        int hash = qs.indexOf('#');
        if (hash >= 0) {
            qs = qs.substring(0, hash);
        }
        Map<String, String> out = new java.util.HashMap<>();
        for (String part : qs.split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                out.putIfAbsent(part.substring(0, eq), part.substring(eq + 1));
            }
        }
        return out;
    }

    private static Long id(Map<String, String> q, String key) {
        String v = q.get(key);
        if (v == null || !v.matches("\\d{1,18}")) {
            return null;
        }
        return Long.parseLong(v);
    }
}

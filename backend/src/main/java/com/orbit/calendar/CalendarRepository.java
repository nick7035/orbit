package com.orbit.calendar;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** calendar_events 와 예약 회의(meetings) 를 기간으로 읽고, 일정을 쓰고 지워요 */
@Repository
public class CalendarRepository {

    /** 끝 시각이 없는 회의는 1시간짜리로 그려요 */
    private static final String MEETING_LENGTH = "interval '1 hour'";

    /** 일정 내용의 지문. 제목·종류·시각·장소·메모 가운데 하나라도 바뀌면 달라져요 (%s = calendar_events 별칭) */
    private static final String VERSION = """
            md5(row(%1$s.title, %1$s.type, extract(epoch from %1$s.starts_at), extract(epoch from %1$s.ends_at),
                    %1$s.all_day, %1$s.location, %1$s.description)::text)""";

    /** SQL 에서 일정 지문을 만드는 조각 */
    public static String versionOf(String alias) {
        return VERSION.formatted(alias);
    }

    private final JdbcTemplate jdbc;

    public CalendarRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 만든 사람 id (없으면 빈 값). 일정이 다른 팀 것이면 못 찾은 것으로 봐요 */
    public record EventOwner(Long createdBy, String version) {
    }

    /**
     * from ~ to (서울 날짜, 둘 다 포함) 에 걸친 일정과 예약 회의. 시작 시각 순.
     * editable 은 서비스가 정해요.
     */
    public List<CalendarDtos.Item> findBetween(Long teamId, LocalDate from, LocalDate to) {
        return jdbc.query("""
                with r as (select (?::date)::timestamp at time zone 'Asia/Seoul' as s,
                                  ((?::date) + 1)::timestamp at time zone 'Asia/Seoul' as e)
                select x.* from (
                    select 'EVENT' as source, ev.id, ev.type, ev.title, ev.starts_at, ev.ends_at, ev.all_day,
                           ev.location, ev.description, ev.created_by,
                           member_name(ev.team_id, u.id) as created_by_name, %2$s as version
                      from calendar_events ev
                      left join users u on u.id = ev.created_by, r
                     where ev.team_id = ? and ev.starts_at < r.e
                       and (ev.ends_at > r.s or (ev.ends_at = ev.starts_at and ev.starts_at >= r.s))
                    union all
                    select 'MEETING', m.id, 'MEETING', m.title, t.starts_at, t.ends_at, false,
                           null, null, m.created_by, member_name(m.team_id, u.id), null
                      from meetings m
                      left join users u on u.id = m.created_by
                     cross join lateral (
                           -- 예약 시각 전에 끝난 회의는 실제 시간, 안 끝났거나 시작한 때를 모르면 예약 시각부터 한 시간
                           select case when m.ended_at <= m.scheduled_at and m.started_at is not null
                                       then m.started_at else m.scheduled_at end as starts_at,
                                  case when m.ended_at > m.scheduled_at
                                         or (m.ended_at is not null and m.started_at is not null)
                                       then m.ended_at else m.scheduled_at + %1$s end as ends_at
                           ) t, r
                     where m.team_id = ? and m.scheduled_at is not null and t.starts_at < r.e
                       and (t.ends_at > r.s or (t.ends_at = t.starts_at and t.starts_at >= r.s))
                ) x
                 order by x.all_day desc, x.starts_at, x.id
                """.formatted(MEETING_LENGTH, versionOf("ev")), (rs, i) -> new CalendarDtos.Item(
                rs.getString("source"),
                rs.getLong("id"),
                rs.getString("type"),
                rs.getString("title"),
                rs.getObject("starts_at", OffsetDateTime.class),
                rs.getObject("ends_at", OffsetDateTime.class),
                rs.getBoolean("all_day"),
                rs.getString("location"),
                rs.getString("description"),
                rs.getObject("created_by", Long.class),
                rs.getString("created_by_name"),
                false,
                rs.getString("version")), from, to, teamId, teamId);
    }

    /** 고치거나 지우기 전에 잠그고 읽어요 */
    public Optional<EventOwner> findOwner(Long teamId, Long eventId) {
        return jdbc.query("select ev.created_by, " + versionOf("ev") + " as version from calendar_events ev"
                        + " where ev.id = ? and ev.team_id = ? for update",
                (rs, i) -> new EventOwner(rs.getObject("created_by", Long.class), rs.getString("version")), eventId, teamId)
                .stream().findFirst();
    }

    public long insert(Long teamId, Long userId, CalendarDtos.EventRequest req, String type) {
        return jdbc.queryForObject("""
                insert into calendar_events (team_id, title, type, starts_at, ends_at, all_day, location, description, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning id
                """, Long.class, teamId, req.title().strip(), type, req.startsAt(), req.endsAt(), req.isAllDay(),
                blankToNull(req.location()), blankToNull(req.description()), userId);
    }

    public void update(Long teamId, Long eventId, CalendarDtos.EventRequest req, String type) {
        jdbc.update("""
                update calendar_events
                   set title = ?, type = ?, starts_at = ?, ends_at = ?, all_day = ?, location = ?, description = ?
                 where id = ? and team_id = ?
                """, req.title().strip(), type, req.startsAt(), req.endsAt(), req.isAllDay(),
                blankToNull(req.location()), blankToNull(req.description()), eventId, teamId);
    }

    public void delete(Long teamId, Long eventId) {
        jdbc.update("delete from calendar_events where id = ? and team_id = ?", eventId, teamId);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}

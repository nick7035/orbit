package com.orbit.assistant;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.calendar.CalendarRepository;

/** AI 비서에게 보여 줄 팀 맥락을 읽어요 (읽기만 해요) */
@Repository
public class AssistantRepository {

    /** 일정 하나 (캘린더 일정 또는 아직 안 끝난 예약 회의) */
    public record EventRow(long id, boolean meeting, String title, OffsetDateTime startsAt, OffsetDateTime endsAt, boolean allDay,
                           String location, Long createdBy, boolean started, String version) {

        public EventRow(long id, boolean meeting, String title, OffsetDateTime startsAt, OffsetDateTime endsAt, boolean allDay,
                        String location, Long createdBy, boolean started) {
            this(id, meeting, title, startsAt, endsAt, allDay, location, createdBy, started, null);
        }

        /**
         * 마지막 날 (한국 날짜). 정확히 자정에 끝나는 일정은 전날까지예요 (캘린더와 같은 기준).
         * 시작과 끝이 같은 순간이면 그날이에요
         */
        LocalDate lastDay() {
            var end = endsAt.atZoneSameInstant(AssistantSanitizer.SEOUL);
            return endsAt.isAfter(startsAt) && end.toLocalTime().equals(LocalTime.MIDNIGHT)
                    ? end.toLocalDate().minusDays(1) : end.toLocalDate();
        }
    }

    /** 안 끝난 할 일 하나. stage 는 TODO(시작 전)·IN_PROGRESS·REVIEW 예요 */
    public record TaskRow(int number, String title, String columnName, String stage, Long assigneeId, OffsetDateTime dueAt) {
    }

    public record TeamRow(String name, String template, LocalDate startDate, LocalDate finalDeadline) {
    }

    private static final int EVENT_FETCH_LIMIT = 500;
    private static final int TASK_FETCH_LIMIT = 300;

    private final JdbcTemplate jdbc;

    public AssistantRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public TeamRow team(long teamId) {
        return jdbc.queryForObject("""
                select name, template, (created_at at time zone 'Asia/Seoul')::date as start_date, final_deadline
                  from teams where id = ?""",
                (rs, i) -> new TeamRow(rs.getString("name"), rs.getString("template"), rs.getObject("start_date", LocalDate.class),
                        rs.getObject("final_deadline", LocalDate.class)), teamId);
    }

    /** from ~ to (서울 날짜, 둘 다 포함) 에 걸친 일정과 아직 안 끝난 예약 회의. 끝난 회의는 빼요 */
    public List<EventRow> events(long teamId, OffsetDateTime from, OffsetDateTime toExclusive) {
        return jdbc.query("""
                select * from (
                    select ev.id, false as meeting, ev.title, ev.starts_at, ev.ends_at, ev.all_day, ev.location, ev.created_by,
                           false as started, %s as version
                      from calendar_events ev
                     where ev.team_id = ? and ev.starts_at < ?
                       and (ev.ends_at > ? or (ev.ends_at = ev.starts_at and ev.starts_at >= ?))
                    union all
                    select id, true, title, scheduled_at, scheduled_at + interval '1 hour', false, null, created_by, started_at is not null, null
                      from meetings
                     where team_id = ? and scheduled_at is not null and ended_at is null
                       and scheduled_at < ? and scheduled_at + interval '1 hour' > ?
                ) x order by starts_at limit %d""".formatted(CalendarRepository.versionOf("ev"), EVENT_FETCH_LIMIT),
                (rs, i) -> new EventRow(rs.getLong(1), rs.getBoolean(2), rs.getString(3), rs.getObject(4, OffsetDateTime.class),
                        rs.getObject(5, OffsetDateTime.class), rs.getBoolean(6), rs.getString(7), rs.getObject(8, Long.class),
                        rs.getBoolean(9), rs.getString(10)),
                teamId, toExclusive, from, from, teamId, toExclusive, from);
    }

    /** 안 끝난 카드 (최근 번호 순으로 최대 300개). 어떤 것을 보여 줄지는 서비스가 골라요 */
    public List<TaskRow> openTasks(long teamId) {
        return jdbc.query("""
                select t.number, t.title, c.name, c.stage, t.assignee_id, t.due_at
                  from tasks t join task_columns c on c.id = t.column_id
                 where t.team_id = ? and not c.is_done
                 order by t.number desc limit %d""".formatted(TASK_FETCH_LIMIT),
                (rs, i) -> new TaskRow(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, Long.class), rs.getObject(6, OffsetDateTime.class)), teamId);
    }
}

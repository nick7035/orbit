package com.orbit.overview;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 팀 현황에 더하는 읽기 전용 조회 (B 담당). 날짜는 한국 날짜로 세요 */
@Repository
public class OverviewRepository {

    private final JdbcTemplate jdbc;

    public OverviewRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 팀 이름·템플릿·내 역할·최종 마감까지 남은 날 */
    public Optional<OverviewDtos.TeamSummary> findTeam(Long teamId, Long userId) {
        return jdbc.query("""
                select t.id, t.name, t.project_name, tp.name as template_name, m.role as my_role,
                       t.final_deadline,
                       t.final_deadline - (now() at time zone 'Asia/Seoul')::date as days_left,
                       (t.created_at at time zone 'Asia/Seoul')::date as start_date
                  from teams t
                  left join templates tp on tp.code = t.template
                  left join team_members m on m.team_id = t.id and m.user_id = ?
                 where t.id = ?
                """, (rs, i) -> new OverviewDtos.TeamSummary(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("project_name"),
                rs.getString("template_name"),
                rs.getString("my_role"),
                rs.getObject("final_deadline", LocalDate.class),
                rs.getObject("days_left", Integer.class),
                rs.getObject("start_date", LocalDate.class)), userId, teamId).stream().findFirst();
    }

    /** 최근 올라온 파일 limit 개 (휴지통 제외). 새 버전이 올라오면 그 시각 기준 */
    public List<OverviewDtos.RecentFile> findRecentFiles(Long teamId, int limit) {
        return jdbc.query("""
                select f.id, f.name, fo.name as folder_name, v.version_no, v.size_bytes, v.mime_type,
                       member_name(f.team_id, u.id) as uploaded_by_name,
                       coalesce(v.created_at, f.created_at) as updated_at
                  from files f
                  left join file_versions v on v.id = f.current_version_id
                  left join folders fo on fo.id = f.folder_id
                  left join users u on u.id = coalesce(v.uploaded_by, f.uploaded_by)
                 where f.team_id = ?
                   and f.deleted_at is null
                 order by coalesce(v.created_at, f.created_at) desc, f.id desc
                 limit ?
                """, (rs, i) -> new OverviewDtos.RecentFile(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("folder_name"),
                rs.getObject("version_no", Integer.class),
                rs.getObject("size_bytes", Long.class),
                rs.getString("mime_type"),
                rs.getString("uploaded_by_name"),
                rs.getObject("updated_at", OffsetDateTime.class)), teamId, limit);
    }

    /**
     * 오늘부터 days 일 안에 있는 일정 limit 개. 가까운 순.
     *  - calendar_events: 아직 끝나지 않은 일정
     *  - meetings: 아직 시작하지 않은 예약 회의
     *  - teams.final_deadline: 팀 최종 마감
     */
    public List<OverviewDtos.UpcomingEvent> findUpcoming(Long teamId, int days, int limit) {
        return jdbc.query("""
                with today as (select (now() at time zone 'Asia/Seoul')::date as d)
                select x.*,
                       greatest((x.starts_at at time zone 'Asia/Seoul')::date - today.d, 0) as days_left -- 이미 시작한 일정은 0
                  from (
                    select 'EVENT' as kind, e.type, e.title, e.starts_at, e.all_day, e.location
                      from calendar_events e
                     where e.team_id = ? and e.ends_at >= now()
                    union all
                    select 'MEETING', null, m.title, m.scheduled_at, false, null
                      from meetings m
                     where m.team_id = ? and m.scheduled_at >= now() and m.started_at is null
                    union all
                    select 'FINAL_DEADLINE', null, t.name || ' 최종 마감',
                           (t.final_deadline::timestamp + time '23:59:59') at time zone 'Asia/Seoul', true, null
                      from teams t, today
                     where t.id = ? and t.final_deadline >= today.d
                ) x, today
                 where (x.starts_at at time zone 'Asia/Seoul')::date <= today.d + ?
                 order by x.starts_at
                 limit ?
                """, (rs, i) -> {
            OffsetDateTime startsAt = rs.getObject("starts_at", OffsetDateTime.class);
            return new OverviewDtos.UpcomingEvent(
                    rs.getString("kind"),
                    rs.getString("type"),
                    rs.getString("title"),
                    startsAt,
                    rs.getBoolean("all_day"),
                    rs.getString("location"),
                    rs.getInt("days_left"));
        }, teamId, teamId, teamId, days, limit);
    }
}

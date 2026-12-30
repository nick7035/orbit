package com.orbit.dashboard;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 대시보드용 읽기 전용 조회.
 * "완료" = 카드가 완료 칸(task_columns.is_done)에 있는 것. 보드 화면과 같은 기준이에요.
 */
@Repository
public class DashboardRepository {

    private final JdbcTemplate jdbc;

    public DashboardRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<DashboardDtos.TeamInfo> findTeam(Long teamId) {
        return jdbc.query("select id, name from teams where id = ?",
                (rs, i) -> new DashboardDtos.TeamInfo(rs.getLong("id"), rs.getString("name")), teamId)
                .stream().findFirst();
    }

    /** 팀 전체 카드 수와 완료 수 (담당자 없는 카드 포함). [total, done] */
    public int[] countTeam(Long teamId) {
        return jdbc.queryForObject("""
                select count(*) as total,
                       count(*) filter (where c.is_done) as done
                  from tasks t
                  join task_columns c on c.id = t.column_id
                 where t.team_id = ?
                """, (rs, i) -> new int[] {rs.getInt("total"), rs.getInt("done")}, teamId);
    }

    /** 팀원마다 맡은 카드 수와 완료 수. 카드가 없는 팀원도 0 으로 나와요. 이름 순 */
    public List<DashboardDtos.MemberCount> countByMember(Long teamId) {
        return jdbc.query("""
                select u.id, member_name(m.team_id, u.id) as name,
                       count(t.id) as total,
                       count(t.id) filter (where c.is_done) as done
                  from team_members m
                  join users u on u.id = m.user_id
                  left join tasks t on t.team_id = m.team_id and t.assignee_id = m.user_id
                  left join task_columns c on c.id = t.column_id
                 where m.team_id = ?
                 group by m.team_id, u.id
                 order by name, u.id
                """, (rs, i) -> new DashboardDtos.MemberCount(rs.getLong("id"), rs.getString("name"),
                rs.getInt("total"), rs.getInt("done")), teamId);
    }

    /**
     * 아직 완료 안 된 카드 중 마감이 지났거나 days 일 안에 마감인 것. 마감 빠른 순.
     * 남은 날은 한국 날짜로 세요 (마감일은 그날 23:59:59 한국 시간으로 저장돼 있어요).
     */
    public List<DashboardDtos.TaskItem> findDueSoon(Long teamId, int days) {
        return jdbc.query(OPEN_TASK_SELECT + """
                   and t.due_at is not null
                   and (t.due_at at time zone 'Asia/Seoul')::date <= (now() at time zone 'Asia/Seoul')::date + ?
                 order by t.due_at, t.number
                """, (rs, i) -> toItem(rs), teamId, days);
    }

    /** 아직 완료 안 된 내 카드. 마감 빠른 순, 마감 없는 카드는 뒤에 */
    public List<DashboardDtos.TaskItem> findOpenAssignedTo(Long teamId, Long userId) {
        return jdbc.query(OPEN_TASK_SELECT + """
                   and t.assignee_id = ?
                 order by t.due_at nulls last, t.number
                """, (rs, i) -> toItem(rs), teamId, userId);
    }

    private static final String OPEN_TASK_SELECT = """
            select t.id, t.number, t.title, c.name as column_name,
                   t.assignee_id, member_name(t.team_id, a.id) as assignee_name,
                   (t.due_at at time zone 'Asia/Seoul')::date as due_date,
                   (t.due_at at time zone 'Asia/Seoul')::date - (now() at time zone 'Asia/Seoul')::date as days_left,
                   (t.due_at is not null
                    and t.due_at < coalesce(case when c.stage = 'REVIEW' then t.submitted_at end, now())) as overdue
              from tasks t
              join task_columns c on c.id = t.column_id
              left join users a on a.id = t.assignee_id
             where t.team_id = ?
               and not c.is_done
            """;

    private static DashboardDtos.TaskItem toItem(ResultSet rs) throws SQLException {
        return new DashboardDtos.TaskItem(
                rs.getLong("id"),
                rs.getInt("number"),
                rs.getString("title"),
                rs.getString("column_name"),
                rs.getObject("assignee_id", Long.class),
                rs.getString("assignee_name"),
                rs.getObject("due_date", LocalDate.class),
                rs.getObject("days_left", Integer.class),
                rs.getBoolean("overdue"));
    }
}

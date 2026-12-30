package com.orbit.task;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** task_milestones · tasks.milestone_id · task_dependencies */
@Repository
public class TimelineRepository {

    private final JdbcTemplate jdbc;

    public TimelineRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<Long, Long> existingMilestones(List<Long> ids) {
        Long[] unique = ids.stream().filter(Objects::nonNull).distinct().toArray(Long[]::new);
        if (unique.length == 0) {
            return Map.of();
        }
        return jdbc.query("select id, team_id from task_milestones where id = any (?)",
                (rs, i) -> Map.entry(rs.getLong(1), rs.getLong(2)), (Object) unique)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** 카드가 한 장인 마일스톤만 바로 열 수 있어요. */
    public Map<Long, Long> soleTasks(List<Long> milestoneIds) {
        Long[] unique = milestoneIds.stream().filter(Objects::nonNull).distinct().toArray(Long[]::new);
        if (unique.length == 0) {
            return Map.of();
        }
        return jdbc.query("""
                select milestone_id, min(id) from tasks
                where milestone_id = any (?) group by milestone_id having count(*) = 1
                """, (rs, i) -> Map.entry(rs.getLong(1), rs.getLong(2)), (Object) unique)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public List<String> milestoneTitles(long teamId) {
        return jdbc.queryForList("select title from task_milestones where team_id = ?", String.class, teamId);
    }

    public List<TimelineDtos.Milestone> findMilestones(Long teamId) {
        return jdbc.query("""
                select id, title, start_date, end_date, position from task_milestones
                 where team_id = ? order by start_date, position, id
                """, (rs, i) -> new TimelineDtos.Milestone(rs.getLong("id"), rs.getString("title"),
                rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class), rs.getInt("position")), teamId);
    }

    public List<TimelineDtos.TaskMilestone> findTaskMilestones(Long teamId) {
        return jdbc.query("select id, milestone_id from tasks where team_id = ? and milestone_id is not null order by id",
                (rs, i) -> new TimelineDtos.TaskMilestone(rs.getLong("id"), rs.getLong("milestone_id")), teamId);
    }

    public List<TimelineDtos.Link> findLinks(Long teamId) {
        return jdbc.query("""
                select d.task_id, d.depends_on_id from task_dependencies d
                  join tasks t on t.id = d.task_id
                 where t.team_id = ? order by d.task_id, d.depends_on_id
                """, (rs, i) -> new TimelineDtos.Link(rs.getLong("task_id"), rs.getLong("depends_on_id")), teamId);
    }

    public boolean milestoneExists(Long teamId, Long milestoneId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from task_milestones where id = ? and team_id = ?)", Boolean.class, milestoneId, teamId));
    }

    public boolean taskExists(Long teamId, Long taskId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from tasks where id = ? and team_id = ?)", Boolean.class, taskId, teamId));
    }

    public void insertMilestone(Long teamId, Long userId, TimelineDtos.MilestoneRequest req) {
        jdbc.update("""
                insert into task_milestones (team_id, title, start_date, end_date, position, created_by)
                values (?, ?, ?, ?, (select coalesce(max(position), 0) + 1 from task_milestones where team_id = ?), ?)
                """, teamId, req.title().strip(), req.startDate(), req.endDate(), teamId, userId);
    }

    /** 마일스톤을 맨 뒤에 넣고 새 id 를 돌려줘요 (커뮤니티 발사가 써요. 권한 확인은 부르는 쪽에서) */
    public Long insertMilestoneReturningId(Long teamId, Long userId, String title, LocalDate startDate,
                                           LocalDate endDate) {
        return jdbc.queryForObject("""
                insert into task_milestones (team_id, title, start_date, end_date, position, created_by)
                values (?, ?, ?, ?, (select coalesce(max(position), 0) + 1 from task_milestones where team_id = ?), ?)
                returning id
                """, Long.class, teamId, title, startDate, endDate, teamId, userId);
    }

    public int updateMilestone(Long teamId, Long milestoneId, TimelineDtos.MilestoneRequest req) {
        return jdbc.update("update task_milestones set title = ?, start_date = ?, end_date = ? where id = ? and team_id = ?",
                req.title().strip(), req.startDate(), req.endDate(), milestoneId, teamId);
    }

    public int deleteMilestone(Long teamId, Long milestoneId) {
        return jdbc.update("delete from task_milestones where id = ? and team_id = ?", milestoneId, teamId);
    }

    public int setTaskMilestone(Long teamId, Long taskId, Long milestoneId) {
        return jdbc.update("update tasks set milestone_id = ? where id = ? and team_id = ?", milestoneId, taskId, teamId);
    }

    /** 이미 있으면 그대로 둬요 */
    public void insertLink(Long taskId, Long dependsOnId, Long userId) {
        jdbc.update("""
                insert into task_dependencies (task_id, depends_on_id, created_by) values (?, ?, ?)
                on conflict (task_id, depends_on_id) do nothing
                """, taskId, dependsOnId, userId);
    }

    public int deleteLink(Long taskId, Long dependsOnId) {
        return jdbc.update("delete from task_dependencies where task_id = ? and depends_on_id = ?", taskId, dependsOnId);
    }

    /** 같은 팀의 선행 작업을 동시에 넣다가 순환이 생기지 않게, 트랜잭션 동안 팀 단위로 잠가요 */
    public void lockLinks(Long teamId) {
        jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended('task_dependencies', ?))", Object.class, teamId);
    }

    /**
     * from 에서 선행 작업을 따라가면 to 에 닿는지 (to 가 from 의 앞쪽 어딘가에 있는지).
     * 새 화살표 (task ← dependsOn) 를 넣기 전에 dependsOn 에서 출발해 task 에 닿으면 순환이에요.
     */
    public boolean reaches(Long from, Long to) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                with recursive up(id) as (
                    select depends_on_id from task_dependencies where task_id = ?
                    union
                    select d.depends_on_id from task_dependencies d join up on d.task_id = up.id
                )
                select exists (select 1 from up where id = ?)
                """, Boolean.class, from, to));
    }
}

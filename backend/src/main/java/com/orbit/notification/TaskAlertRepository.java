package com.orbit.notification;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.notification.AlertDtos.DueAlert;
import com.orbit.notification.AlertDtos.TaskSummary;

/** 할 일 배정·마감 알림에 필요한 카드 정보와 마감 알림 "보낸 기록"(deadline_alerts_sent) */
@Repository
public class TaskAlertRepository {

    private final JdbcTemplate jdbc;

    public TaskAlertRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<TaskSummary> findTaskSummary(Long taskId) {
        return jdbc.query("""
                select t.id, t.team_id, tm.name as team_name, t.number, t.title,
                       (t.due_at at time zone 'Asia/Seoul')::date as due_date
                  from tasks t
                  join teams tm on tm.id = t.team_id
                 where t.id = ?
                """, (rs, i) -> new TaskSummary(rs.getLong("id"), rs.getLong("team_id"), rs.getString("team_name"),
                rs.getInt("number"), rs.getString("title"), rs.getObject("due_date", LocalDate.class)), taskId)
                .stream().findFirst();
    }

    /** 그 팀에서 보일 이름 (프로젝트 표시 이름 → 별명 → 이름) */
    public String findDisplayName(Long teamId, Long userId) {
        List<String> names = jdbc.query("select member_name(?, id) from users where id = ?",
                (rs, i) -> rs.getString(1), teamId, userId);
        return names.isEmpty() ? "누군가" : names.getFirst();
    }

    /**
     * 마감 알림을 보낼 카드를 찾아 "보낸 기록"을 먼저 남기고, 새로 남긴 것만 돌려줘요.
     * 이미 기록이 있으면(on conflict do nothing) 빠지니, 서버가 여러 대이거나 검사가 겹쳐도 한 번만 가요.
     *
     * 대상: 마감일(한국 날짜)이 오늘(DDAY)·내일(D1)이고, 담당자가 지금 팀원이고, 완료 안 된 카드 (완료 칸에 있지 않음).
     * 이미 제출해서 검토 중인 카드는 빼요 (담당자가 할 일은 끝났어요)
     */
    public List<DueAlert> claimDueAlerts(LocalDate today, OffsetDateTime from, OffsetDateTime until) {
        return jdbc.query("""
                with candidates as (
                    select t.id as task_id, t.assignee_id as user_id,
                           case when (t.due_at at time zone 'Asia/Seoul')::date = ? then 'DDAY' else 'D1' end as kind
                      from tasks t
                      join task_columns c on c.id = t.column_id
                     where t.completed_at is null
                       and not c.is_done
                       and c.stage <> 'REVIEW'
                       and t.assignee_id is not null
                       and exists (select 1 from team_members m
                                    where m.team_id = t.team_id and m.user_id = t.assignee_id)
                       and t.due_at >= ? and t.due_at < ?
                ), claimed as (
                    insert into deadline_alerts_sent (task_id, user_id, kind)
                    select task_id, user_id, kind from candidates
                    on conflict do nothing
                    returning task_id, user_id, kind
                )
                select cl.task_id, cl.user_id, cl.kind, t.team_id, tm.name as team_name, t.number, t.title,
                       (t.due_at at time zone 'Asia/Seoul')::date as due_date
                  from claimed cl
                  join tasks t on t.id = cl.task_id
                  join teams tm on tm.id = t.team_id
                 order by t.due_at, t.id
                """, (rs, i) -> new DueAlert(rs.getLong("task_id"), rs.getLong("user_id"), rs.getString("kind"),
                rs.getLong("team_id"), rs.getString("team_name"), rs.getInt("number"), rs.getString("title"),
                rs.getObject("due_date", LocalDate.class)), today, from, until);
    }

    /**
     * 마감이 지난 할 일 알림: 오늘 기준 "N일 지남"(OD{N}) 기록을 남기고, 새로 남긴 것만 돌려줘요.
     * 그날 몫만 만들어서, 서버가 며칠 꺼져 있었어도 밀린 알림이 한꺼번에 가지 않아요.
     *
     * 대상: 마감일(한국 날짜)이 오늘보다 1 ~ maxDays 일 앞이고, 담당자가 지금 팀원이고, 완료·검토 중이 아닌 카드
     */
    public List<DueAlert> claimOverdueAlerts(LocalDate today, int maxDays) {
        return jdbc.query("""
                with candidates as (
                    select t.id as task_id, t.assignee_id as user_id,
                           'OD' || (?::date - (t.due_at at time zone 'Asia/Seoul')::date) as kind
                      from tasks t
                      join task_columns c on c.id = t.column_id
                     where t.completed_at is null
                       and not c.is_done
                       and c.stage <> 'REVIEW'
                       and t.assignee_id is not null
                       and exists (select 1 from team_members m
                                    where m.team_id = t.team_id and m.user_id = t.assignee_id)
                       and t.due_at is not null
                       and (t.due_at at time zone 'Asia/Seoul')::date < ?::date
                       and (t.due_at at time zone 'Asia/Seoul')::date >= ?::date - ?
                ), claimed as (
                    insert into deadline_alerts_sent (task_id, user_id, kind)
                    select task_id, user_id, kind from candidates
                    on conflict do nothing
                    returning task_id, user_id, kind
                )
                select cl.task_id, cl.user_id, cl.kind, t.team_id, tm.name as team_name, t.number, t.title,
                       (t.due_at at time zone 'Asia/Seoul')::date as due_date
                  from claimed cl
                  join tasks t on t.id = cl.task_id
                  join teams tm on tm.id = t.team_id
                 order by t.due_at, t.id
                """, (rs, i) -> new DueAlert(rs.getLong("task_id"), rs.getLong("user_id"), rs.getString("kind"),
                rs.getLong("team_id"), rs.getString("team_name"), rs.getInt("number"), rs.getString("title"),
                rs.getObject("due_date", LocalDate.class)), today, today, today, maxDays);
    }

    /** 마감일이 바뀌면 그 카드의 "보낸 기록"을 지워서, 새 마감일 기준으로 다시 알림이 가게 해요 */
    public int clearDueAlerts(Long taskId) {
        return jdbc.update("delete from deadline_alerts_sent where task_id = ?", taskId);
    }
}

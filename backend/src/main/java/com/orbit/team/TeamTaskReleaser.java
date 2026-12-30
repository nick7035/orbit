package com.orbit.team;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;

/**
 * 팀을 떠난(내보내졌거나 나간) 사람의 끝나지 않은 할 일에서 담당자·리뷰어를 비워요.
 * 채팅·파일은 그대로 두고, 할 일은 "담당자 없음"이 돼서 팀에서 다시 나눌 수 있어요.
 * 진행 중·검토 중이던 카드는 할 일 칸으로 돌리고(진행 중 이후에는 담당자가 꼭 있어야 해요),
 * 카드 기록을 남기고 팀장·관리자에게 알려요. 팀원 행을 지운 뒤에 불러야 해요.
 * 할 일 보드 담당과 맞출 곳: 완료 기준은 완료 칸(task_columns.stage = 'DONE') 또는 completed_at 이에요.
 */
@Component
public class TeamTaskReleaser {

    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public TeamTaskReleaser(JdbcTemplate jdbc, NotificationService notifications) {
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    /** @return 담당자를 비운 할 일 개수 */
    public int release(Long teamId, Long userId) {
        List<Long> released = jdbc.queryForList("""
                update tasks t
                   set assignee_id = null,
                       submitted_at = null,
                       column_id = case when c.stage in ('IN_PROGRESS', 'REVIEW')
                                        then (select k.id from task_columns k
                                               where k.team_id = t.team_id and k.stage = 'TODO')
                                        else t.column_id end,
                       stage_changed_at = case when c.stage in ('IN_PROGRESS', 'REVIEW') then now()
                                               else t.stage_changed_at end,
                       updated_at = now()
                  from task_columns c
                 where c.id = t.column_id
                   and t.team_id = ? and t.assignee_id = ?
                   and t.completed_at is null and not c.is_done
                returning t.id
                """, Long.class, teamId, userId);
        jdbc.update("""
                update tasks t set reviewer_id = null, review_requested = false, updated_at = now()
                 where t.team_id = ? and t.reviewer_id = ? and t.completed_at is null
                   and not exists (select 1 from task_columns c where c.id = t.column_id and c.is_done)
                """, teamId, userId);
        if (released.isEmpty()) {
            return 0;
        }
        for (Long taskId : released) {
            jdbc.update("insert into task_events (task_id, kind, target_user_id) values (?, 'RELEASED', ?)",
                    taskId, userId);
        }
        notifyReviewers(teamId, userId, released.size());
        return released.size();
    }

    /** 팀장·관리자에게: 누가 나가서 몇 개를 다시 배정해야 하는지 */
    private void notifyReviewers(Long teamId, Long leftUserId, int count) {
        List<Long> reviewers = jdbc.queryForList(
                "select user_id from team_members where team_id = ? and role in ('LEADER', 'MANAGER')",
                Long.class, teamId);
        List<String> names = jdbc.queryForList(
                "select member_name(?, id) from users where id = ?", String.class, teamId, leftUserId);
        String name = names.isEmpty() ? "팀원" : names.getFirst();
        notifications.send(Notice.of(NotificationType.TASK, teamId,
                        "%s님이 팀을 나가 할 일 %d개의 담당자가 비었어요".formatted(name, count))
                .push("담당자가 빈 할 일이 있어요")
                .body("할 일 보드에서 다시 배정해 주세요")
                .link("/teams/%d/board".formatted(teamId)), reviewers);
    }
}

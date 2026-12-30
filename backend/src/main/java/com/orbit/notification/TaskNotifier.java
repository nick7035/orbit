package com.orbit.notification;

import java.util.Collection;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.orbit.common.Josa;
import com.orbit.notification.AlertDtos.TaskSummary;

/**
 * 할 일 보드에서 알림을 보내는 시점. TaskService 가 카드를 만들거나 고칠 때 불러요.
 *
 * - 담당자가 새로 정해지면(만들 때 담당자 지정, 담당자 바꾸기) 새 담당자에게 알림
 * - 스스로를 담당자로 정하면 알림 없음(Notice.from), 담당자에서 빠진 사람에게도 알림 없음
 * - 마감일이 바뀌면 마감 알림 "보낸 기록"을 지워서 새 마감일 기준으로 다시 보내요
 * - 제출하면 팀장·관리자에게, 승인·반려·다시 열기는 담당자에게 (설계: docs/할일검토.md)
 */
@Component
public class TaskNotifier {

    private final NotificationService notifications;
    private final TaskAlertRepository repository;

    public TaskNotifier(NotificationService notifications, TaskAlertRepository repository) {
        this.notifications = notifications;
        this.repository = repository;
    }

    /** 카드를 만든 뒤 (담당자가 있으면 알림) */
    public void created(Long taskId, Long assigneeId, Long actorId) {
        notifyAssignee(taskId, assigneeId, actorId);
    }

    /** 카드를 고친 뒤 (담당자가 바뀌었으면 알림, 마감일이 바뀌었으면 마감 알림 기록 지우기) */
    public void updated(Long taskId, Long oldAssigneeId, Long newAssigneeId, boolean dueDateChanged, Long actorId) {
        if (dueDateChanged) {
            repository.clearDueAlerts(taskId);
        }
        if (!Objects.equals(oldAssigneeId, newAssigneeId)) {
            notifyAssignee(taskId, newAssigneeId, actorId);
        }
    }

    /** 담당자가 제출했을 때 → 검토할 사람(팀장·관리자)에게. 제출한 사람은 빠져요 */
    public void submitted(Long taskId, Long actorId, Collection<Long> reviewerIds) {
        repository.findTaskSummary(taskId).ifPresent(task -> notifications.send(
                Notice.of(NotificationType.TASK, task.teamId(), "검토할 할 일이 있어요")
                        .push("검토할 할 일이 있어요")
                        .body("%s님이 #%d %s 제출했어요".formatted(
                                repository.findDisplayName(task.teamId(), actorId), task.number(), Josa.attach(task.title(), "을", "를")))
                        .link(taskLink(task.teamId(), task.taskId()))
                        .from(actorId),
                reviewerIds));
    }

    /** 승인 → 담당자에게 */
    public void approved(Long taskId, Long assigneeId, Long actorId, String message) {
        notifyResult(taskId, assigneeId, actorId, "할 일이 승인됐어요", "할 일이 승인됐어요", message);
    }

    /** 반려 → 담당자에게 (피드백을 본문에) */
    public void rejected(Long taskId, Long assigneeId, Long actorId, String feedback) {
        notifyResult(taskId, assigneeId, actorId, "할 일이 반려됐어요. 피드백을 확인해 주세요", "할 일이 반려됐어요", feedback);
    }

    /** 완료된 일을 다시 열었을 때 → 담당자에게 */
    public void reopened(Long taskId, Long assigneeId, Long actorId, String reason) {
        notifyResult(taskId, assigneeId, actorId, "완료된 할 일이 다시 열렸어요", "할 일이 다시 열렸어요", reason);
    }

    /** 카드 댓글에서 @로 불렸을 때 → 불린 사람에게 (멘션 알림) */
    public void mentioned(Long taskId, Long actorId, Collection<Long> userIds, String excerpt) {
        if (userIds.isEmpty()) {
            return;
        }
        repository.findTaskSummary(taskId).ifPresent(task -> notifications.send(
                Notice.of(NotificationType.MENTION, task.teamId(),
                                "%s님이 할 일 #%d 에서 회원님을 불렀어요".formatted(repository.findDisplayName(task.teamId(), actorId), task.number()))
                        .push("할 일 댓글에서 회원님을 불렀어요")
                        .body(excerpt)
                        .link(taskLink(task.teamId(), task.taskId()))
                        .from(actorId),
                userIds));
    }

    /** 카드에 새 댓글 → 담당자에게 (멘션으로 이미 알림 받은 사람은 빼고 불러요) */
    public void commented(Long taskId, Long actorId, Long assigneeId, String excerpt) {
        if (assigneeId == null) {
            return;
        }
        repository.findTaskSummary(taskId).ifPresent(task -> notifications.send(
                Notice.of(NotificationType.TASK, task.teamId(), "내 할 일에 댓글이 달렸어요")
                        .push("내 할 일에 댓글이 달렸어요")
                        .body("#%d %s · %s: %s".formatted(task.number(), task.title(),
                                repository.findDisplayName(task.teamId(), actorId), excerpt))
                        .link(taskLink(task.teamId(), task.taskId()))
                        .from(actorId),
                assigneeId));
    }

    private void notifyResult(Long taskId, Long assigneeId, Long actorId, String title, String pushText, String message) {
        if (assigneeId == null) {
            return;
        }
        repository.findTaskSummary(taskId).ifPresent(task -> {
            String body = "#%d %s".formatted(task.number(), task.title());
            if (message != null && !message.isBlank()) {
                body += " · " + message.strip();
            }
            notifications.send(Notice.of(NotificationType.TASK, task.teamId(), title)
                    .push(pushText)
                    .body(body)
                    .link(taskLink(task.teamId(), task.taskId()))
                    .from(actorId), assigneeId);
        });
    }

    private void notifyAssignee(Long taskId, Long assigneeId, Long actorId) {
        if (assigneeId == null || assigneeId.equals(actorId)) {
            return;
        }
        repository.findTaskSummary(taskId).ifPresent(task -> notifications.send(
                Notice.of(NotificationType.TASK, task.teamId(), "할 일이 배정됐어요")
                        .push("할 일이 배정됐어요")
                        .body(assignedBody(task, repository.findDisplayName(task.teamId(), actorId)))
                        .link(taskLink(task.teamId(), task.taskId()))
                        .from(actorId),
                assigneeId));
    }

    static String assignedBody(TaskSummary task, String actorName) {
        String body = "%s님이 #%d %s 맡겼어요".formatted(actorName, task.number(), Josa.attach(task.title(), "을", "를"));
        if (task.dueDate() != null) {
            body += " · 마감 %d월 %d일".formatted(task.dueDate().getMonthValue(), task.dueDate().getDayOfMonth());
        }
        return body;
    }

    /** 누르면 그 팀 보드에서 카드가 열려요 */
    static String taskLink(Long teamId, Long taskId) {
        return "/teams/%d/board?task=%d".formatted(teamId, taskId);
    }
}

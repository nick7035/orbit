package com.orbit.task;

import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.notification.TaskNotifier;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;

/**
 * 할 일 카드의 체크리스트와 댓글 (설계: docs/할일검토.md).
 * - 체크리스트: 담당자와 팀장·관리자가 만들고·체크하고·지워요. 팀원 누구나 볼 수 있어요
 * - 댓글: 팀원 누구나 쓰고 반응해요. 고치기는 쓴 사람만, 지우기는 쓴 사람·팀장·관리자.
 *   @로 부른 팀원에게 멘션 알림, 담당자에게 새 댓글 알림이 가요
 */
@Service
public class TaskDetailService {

    private static final int EXCERPT = 80;

    private final TaskService taskService;
    private final TaskDetailRepository repository;
    private final TeamAccess teamAccess;
    private final TaskNotifier notifier;

    public TaskDetailService(TaskService taskService, TaskDetailRepository repository, TeamAccess teamAccess,
                             TaskNotifier notifier) {
        this.taskService = taskService;
        this.repository = repository;
        this.teamAccess = teamAccess;
        this.notifier = notifier;
    }

    // ── 체크리스트 ──────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<TaskDtos.ChecklistItem> checklist(Long teamId, Long taskId, Long userId) {
        taskService.requireTask(teamId, taskId, userId);
        return repository.findChecklist(teamId, taskId);
    }

    @Transactional
    public List<TaskDtos.ChecklistItem> addChecklistItem(Long teamId, Long taskId, String title, Long userId) {
        requireChecklistEditor(teamId, taskId, userId);
        repository.insertChecklistItem(taskId, title.strip(), userId);
        return repository.findChecklist(teamId, taskId);
    }

    @Transactional
    public List<TaskDtos.ChecklistItem> updateChecklistItem(Long teamId, Long taskId, Long itemId,
                                                            TaskDtos.ChecklistUpdateRequest request, Long userId) {
        requireChecklistEditor(teamId, taskId, userId);
        requireItem(taskId, itemId);
        if (request.title() != null && !request.title().isBlank()) {
            repository.renameChecklistItem(itemId, request.title().strip());
        }
        if (request.done() != null) {
            repository.checkChecklistItem(itemId, request.done(), userId);
        }
        return repository.findChecklist(teamId, taskId);
    }

    @Transactional
    public List<TaskDtos.ChecklistItem> deleteChecklistItem(Long teamId, Long taskId, Long itemId, Long userId) {
        requireChecklistEditor(teamId, taskId, userId);
        requireItem(taskId, itemId);
        repository.deleteChecklistItem(itemId);
        return repository.findChecklist(teamId, taskId);
    }

    private void requireChecklistEditor(Long teamId, Long taskId, Long userId) {
        TaskDtos.Task task = taskService.requireTask(teamId, taskId, userId);
        TeamMember me = teamAccess.requireMember(teamId, userId);
        if (!me.canManage() && !userId.equals(task.assigneeId())) {
            throw new BusinessException(ErrorCode.TASK_CHECKLIST_FORBIDDEN);
        }
    }

    private void requireItem(Long taskId, Long itemId) {
        if (!repository.checklistItemExists(taskId, itemId)) {
            throw new BusinessException(ErrorCode.TASK_CHECKLIST_NOT_FOUND);
        }
    }

    // ── 댓글 ──────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<TaskDtos.Comment> comments(Long teamId, Long taskId, Long userId) {
        taskService.requireTask(teamId, taskId, userId);
        return repository.findComments(teamId, taskId, userId);
    }

    @Transactional
    public List<TaskDtos.Comment> addComment(Long teamId, Long taskId, TaskDtos.CommentRequest request, Long userId) {
        TaskDtos.Task task = taskService.requireTask(teamId, taskId, userId);
        String body = request.body().strip();
        Long commentId = repository.insertComment(taskId, userId, body);
        List<Long> mentioned = repository.replaceMentions(commentId, mentionsOf(teamId, request, userId));
        notifier.mentioned(taskId, userId, mentioned, excerpt(body));
        // 담당자가 팀을 나갔으면 (완료 카드에 이름만 남아 있으면) 알리지 않아요
        if (task.assigneeId() != null && !task.assigneeId().equals(userId) && !mentioned.contains(task.assigneeId())
                && !repository.filterTeamMembers(teamId, List.of(task.assigneeId())).isEmpty()) {
            notifier.commented(taskId, userId, task.assigneeId(), excerpt(body));
        }
        return repository.findComments(teamId, taskId, userId);
    }

    /** 고치기: 쓴 사람만. 새로 부른 사람에게만 멘션 알림 */
    @Transactional
    public List<TaskDtos.Comment> updateComment(Long teamId, Long taskId, Long commentId,
                                                TaskDtos.CommentRequest request, Long userId) {
        taskService.requireTask(teamId, taskId, userId);
        TaskDetailRepository.CommentRow row = requireComment(taskId, commentId);
        if (!userId.equals(row.authorId())) {
            throw new BusinessException(ErrorCode.TASK_COMMENT_FORBIDDEN);
        }
        String body = request.body().strip();
        repository.updateComment(commentId, body);
        notifier.mentioned(taskId, userId, repository.replaceMentions(commentId, mentionsOf(teamId, request, userId)),
                excerpt(body));
        return repository.findComments(teamId, taskId, userId);
    }

    /** 지우기: 쓴 사람이나 팀장·관리자. "삭제된 댓글"로 자리만 남아요 */
    @Transactional
    public List<TaskDtos.Comment> deleteComment(Long teamId, Long taskId, Long commentId, Long userId) {
        taskService.requireTask(teamId, taskId, userId);
        TaskDetailRepository.CommentRow row = requireComment(taskId, commentId);
        TeamMember me = teamAccess.requireMember(teamId, userId);
        if (!userId.equals(row.authorId()) && !me.canManage()) {
            throw new BusinessException(ErrorCode.TASK_COMMENT_FORBIDDEN);
        }
        repository.deleteComment(commentId);
        return repository.findComments(teamId, taskId, userId);
    }

    /** 이모지 반응: 누르면 더하고 한 번 더 누르면 빼요 */
    @Transactional
    public List<TaskDtos.Comment> react(Long teamId, Long taskId, Long commentId, String emoji, Long userId) {
        taskService.requireTask(teamId, taskId, userId);
        requireComment(taskId, commentId);
        repository.toggleReaction(commentId, userId, emoji.strip());
        return repository.findComments(teamId, taskId, userId);
    }

    private TaskDetailRepository.CommentRow requireComment(Long taskId, Long commentId) {
        TaskDetailRepository.CommentRow row = repository.findCommentRow(taskId, commentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TASK_COMMENT_NOT_FOUND));
        if (row.deleted()) {
            throw new BusinessException(ErrorCode.TASK_COMMENT_NOT_FOUND);
        }
        return row;
    }

    /** 부른 사람 중 이 팀 팀원만, 나는 빼요 */
    private List<Long> mentionsOf(Long teamId, TaskDtos.CommentRequest request, Long userId) {
        List<Long> ids = request.mentionUserIds() == null ? List.of()
                : request.mentionUserIds().stream().filter(Objects::nonNull).filter(id -> !id.equals(userId))
                .distinct().toList();
        return repository.filterTeamMembers(teamId, ids);
    }

    private static String excerpt(String body) {
        String flat = body.replaceAll("\\s+", " ").strip();
        return flat.length() <= EXCERPT ? flat : flat.substring(0, EXCERPT) + "…";
    }
}

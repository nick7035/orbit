package com.orbit.task;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.notification.TaskNotifier;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;
import com.orbit.team.TeamRepository;

/**
 * 할 일 보드: 배정 → 제출 → 검토 → 완료 (설계: docs/할일검토.md).
 *
 * - 팀장·관리자: 할 일 만들고 배정하기, 고치기·지우기, 승인·반려·다시 열기
 * - 팀원: 할 일 제안(담당자 없이), 내가 맡은 일 시작·제출·제출 취소
 * - 내가 맡은 일은 다른 팀장·관리자가 검토해요. 팀장·관리자가 나 혼자면 스스로 승인해요
 * - 개인 공간에서는 버튼이나 끌기로 바로 완료할 수 있어요
 */
@Service
public class TaskService {

    /** 링크는 웹 주소나 Orbit 안의 주소만 (javascript: 같은 건 막아요) */
    private static final String LINK_PATTERN = "^(https?://\\S+|/\\S*)$";

    private final TaskRepository taskRepository;
    private final TeamAccess teamAccess;
    private final TaskNotifier taskNotifier;
    private final TeamRepository teamRepository;

    public TaskService(TaskRepository taskRepository, TeamAccess teamAccess, TaskNotifier taskNotifier,
                       TeamRepository teamRepository) {
        this.teamRepository = teamRepository;
        this.taskRepository = taskRepository;
        this.teamAccess = teamAccess;
        this.taskNotifier = taskNotifier;
    }

    @Transactional(readOnly = true)
    public TaskDtos.Board board(Long teamId, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        TaskDtos.TeamInfo team = taskRepository.findTeam(teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));

        // 카드를 칸별로 나눠요. findTasks 가 칸 안 순서(position)대로 주니 그 순서가 그대로 유지돼요
        Map<Long, List<TaskDtos.Task>> tasksByColumn = taskRepository.findTasks(teamId).stream()
                .collect(Collectors.groupingBy(TaskDtos.Task::columnId));

        List<TaskDtos.BoardColumn> columns = taskRepository.findColumns(teamId).stream()
                .map(c -> new TaskDtos.BoardColumn(c.id(), c.name(), c.position(), c.done(), c.stage(),
                        tasksByColumn.getOrDefault(c.id(), List.of())))
                .toList();
        boolean canManage = me.canManage();
        TaskDtos.Me myRights = new TaskDtos.Me(userId, canManage, canManage && isOnlyReviewer(teamId, userId),
                teamRepository.isPersonal(teamId));
        return new TaskDtos.Board(team, columns, taskRepository.findMembers(teamId), myRights,
                taskRepository.findTeamLabels(teamId));
    }

    @Transactional(readOnly = true)
    public TaskDtos.Task get(Long teamId, Long taskId, Long userId) {
        teamAccess.requireMember(teamId, userId);
        return findTask(teamId, taskId);
    }

    @Transactional(readOnly = true)
    public List<TaskDtos.Event> events(Long teamId, Long taskId, Long userId) {
        teamAccess.requireMember(teamId, userId);
        findTask(teamId, taskId);
        return taskRepository.findEvents(teamId, taskId);
    }

    /** 카드 만들기: 번호 발급(#1, #2 ...) → 할 일 칸의 맨 아래에 넣기. 팀원은 담당자 없이 제안만 */
    @Transactional
    public TaskDtos.Task create(Long teamId, TaskDtos.CreateRequest request, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        if (request.assigneeId() != null && !me.canManage()) {
            throw new BusinessException(ErrorCode.TASK_MANAGER_ONLY,
                    "담당자는 팀장·관리자가 정해요. 담당자 없이 할 일을 제안해 주세요");
        }
        requireAssignable(isAssignable(teamId, request.assigneeId()));
        if (request.startDate() != null && request.dueDate() != null && request.startDate().isAfter(request.dueDate())) {
            throw new BusinessException(ErrorCode.TASK_BAD_DATES);
        }

        // 팀 행을 먼저 잠가요. 같은 팀에서 동시에 만드는 요청은 여기서 한 줄로 서요.
        int number = taskRepository.takeNextTaskNumber(teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));
        // 담당자를 정해서 만들면 바로 진행 중, 아니면 할 일 칸 (회의 뒤 할 일 칸에서 배정)
        TaskDtos.Column start = column(teamId, request.assigneeId() == null ? TaskStage.TODO : TaskStage.IN_PROGRESS);

        Long taskId = taskRepository.insertTask(teamId, number, start.id(), taskRepository.nextPosition(start.id()),
                request.title().strip(), blankToNull(request.description()), request.assigneeId(), request.dueDate(),
                userId);
        if (request.startDate() != null) {
            taskRepository.setStartDate(taskId, request.startDate());
        }
        taskRepository.insertEvent(taskId, userId, "CREATED", null, me.canManage() ? null : "제안", null);
        if (request.assigneeId() != null) {
            taskRepository.insertEvent(taskId, userId, "ASSIGNED", request.assigneeId(), null, null);
        }
        taskNotifier.created(taskId, request.assigneeId(), userId); // 담당자에게 배정 알림
        return findTask(teamId, taskId);
    }

    /** 보드 칸 이름 바꾸기 (팀장·관리자). 단계와 순서는 그대로예요 */
    @Transactional
    public TaskDtos.Column renameColumn(Long teamId, Long columnId, String name, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        if (!me.canManage()) {
            throw new BusinessException(ErrorCode.TASK_MANAGER_ONLY, "보드 칸 이름은 팀장·관리자만 바꿀 수 있어요");
        }
        String clean = name == null ? "" : name.strip();
        if (clean.isEmpty() || clean.length() > 50) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "칸 이름은 1~50자로 적어 주세요");
        }
        return taskRepository.renameColumn(teamId, columnId, clean)
                .orElseThrow(() -> new BusinessException(ErrorCode.TASK_COLUMN_NOT_FOUND));
    }

    /**
     * 카드 수정: 제목·설명·담당자·마감일. 팀장·관리자만 (내가 제안한 카드는 담당자가 정해지기 전까지 나도 고쳐요).
     * 담당자가 정해지면 진행 중, 빠지면 할 일 칸으로 가요. 완료된 카드는 그대로.
     * 고치기 창을 연 때의 값(base)이 같이 오면 고친 칸만 바꾸고 담당자는 건드리지 않아요 (오래 열어 둔 창이 남의 변경을 덮지 않게)
     */
    @Transactional
    public TaskDtos.Task update(Long teamId, Long taskId, TaskDtos.UpdateRequest sent, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        // 팀원 행은 카드보다 먼저 잡아요. 담당자를 바꾸는지는 카드를 잠근 뒤에 알 수 있어요
        boolean assignable = sent.base() != null || isAssignable(teamId, sent.assigneeId());
        TaskDtos.Task before = lockedTask(teamId, taskId);
        TaskDtos.UpdateRequest request = sent.base() == null ? sent : merged(before, sent);
        boolean assigneeChanged = !Objects.equals(before.assigneeId(), request.assigneeId());
        if (!me.canManage()) {
            if (!isMyProposal(before, userId)) {
                throw new BusinessException(ErrorCode.TASK_MANAGER_ONLY,
                        "할 일을 고치는 건 팀장·관리자만 할 수 있어요 (내가 제안한 할 일은 배정 전까지 고칠 수 있어요)");
            }
            if (assigneeChanged) {
                throw new BusinessException(ErrorCode.TASK_MANAGER_ONLY, "담당자는 팀장·관리자가 정해요");
            }
        }
        if (assigneeChanged) {
            if (before.stage() == TaskStage.DONE) {
                throw new BusinessException(ErrorCode.TASK_WRONG_STAGE, "완료된 일은 담당자를 바꿀 수 없어요. 먼저 다시 열어 주세요");
            }
            // 담당자를 그대로 두면 확인하지 않아요 (팀을 나간 사람이 담당했던 완료 카드도 고칠 수 있게)
            requireAssignable(assignable);
        }
        if (!Objects.equals(before.dueDate(), request.dueDate()) && before.startDate() != null
                && request.dueDate() != null && before.startDate().isAfter(request.dueDate())) {
            throw new BusinessException(ErrorCode.TASK_BAD_DATES);
        }
        if (taskRepository.updateTask(teamId, taskId, request.title().strip(), blankToNull(request.description()),
                request.assigneeId(), request.dueDate()) == 0) {
            throw new BusinessException(ErrorCode.TASK_NOT_FOUND);
        }
        if (assigneeChanged) {
            afterAssigneeChanged(teamId, taskId, before.assigneeId(), request.assigneeId(), userId);
        }
        // 담당자가 바뀌면 새 담당자에게 알림, 마감일이 바뀌면 마감 알림을 새 날짜 기준으로 다시 보내요
        taskNotifier.updated(taskId, before.assigneeId(), request.assigneeId(),
                !Objects.equals(before.dueDate(), request.dueDate()), userId);
        return findTask(teamId, taskId);
    }

    /** 연 때와 달라진 칸만 새 값으로, 나머지는 지금 카드 값으로. 같은 칸을 다른 사람이 먼저 고쳤으면 409 */
    private static TaskDtos.UpdateRequest merged(TaskDtos.Task now, TaskDtos.UpdateRequest sent) {
        TaskDtos.UpdateBase base = sent.base();
        return new TaskDtos.UpdateRequest(
                merge(blankToNull(base.title()), blankToNull(sent.title()), now.title()),
                merge(blankToNull(base.description()), blankToNull(sent.description()), blankToNull(now.description())),
                now.assigneeId(),
                merge(base.dueDate(), sent.dueDate(), now.dueDate()));
    }

    private static <T> T merge(T opened, T sent, T now) {
        if (Objects.equals(opened, sent) || Objects.equals(sent, now)) {
            return now;
        }
        if (!Objects.equals(opened, now)) {
            throw new BusinessException(ErrorCode.TASK_CHANGED);
        }
        return sent;
    }

    /**
     * 담당자 정하기·바꾸기·빼기 (팀장·관리자). 할 일 칸에서 회의 뒤 팀원에게 일을 나눠 줄 때 써요.
     * 배정하면 바로 진행 중으로 가고 새 담당자에게 알림이 가요. 담당자를 빼면 할 일 칸으로. 완료된 일은 못 바꿔요.
     */
    @Transactional
    public TaskDtos.Task assign(Long teamId, Long taskId, Long assigneeId, Long userId) {
        requireManager(teamAccess.requireMember(teamId, userId));
        boolean assignable = isAssignable(teamId, assigneeId);
        TaskDtos.Task before = lockedTask(teamId, taskId);
        if (before.stage() == TaskStage.DONE) {
            throw new BusinessException(ErrorCode.TASK_WRONG_STAGE, "완료된 일은 담당자를 바꿀 수 없어요. 먼저 다시 열어 주세요");
        }
        if (Objects.equals(before.assigneeId(), assigneeId)) {
            return before;
        }
        requireAssignable(assignable);
        taskRepository.assign(teamId, taskId, assigneeId);
        afterAssigneeChanged(teamId, taskId, before.assigneeId(), assigneeId, userId);
        taskNotifier.updated(taskId, before.assigneeId(), assigneeId, false, userId);
        return findTask(teamId, taskId);
    }

    /** 담당자가 바뀐 뒤: 배정되면 진행 중, 빠지면 할 일 칸으로 (검토 중이던 제출은 지워요). 기록 남기기 */
    private void afterAssigneeChanged(Long teamId, Long taskId, Long oldAssigneeId, Long newAssigneeId, Long userId) {
        TaskStage to = newAssigneeId == null ? TaskStage.TODO : TaskStage.IN_PROGRESS;
        taskRepository.moveForAssignee(teamId, taskId, column(teamId, to).id());
        taskRepository.insertEvent(taskId, userId, newAssigneeId == null ? "UNASSIGNED" : "ASSIGNED",
                newAssigneeId == null ? oldAssigneeId : newAssigneeId, null, null);
    }

    /**
     * 카드 속성: 우선순위·라벨·시작일·마감일. 팀장·관리자만 (내가 제안한 카드는 배정 전까지 나도).
     * 마감일이 바뀌면 마감 알림을 새 날짜 기준으로 다시 보내요
     */
    @Transactional
    public TaskDtos.Task updateProperties(Long teamId, Long taskId, TaskDtos.PropertiesRequest request, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        TaskDtos.Task before = lockedTask(teamId, taskId);
        if (!me.canManage() && !isMyProposal(before, userId)) {
            throw new BusinessException(ErrorCode.TASK_MANAGER_ONLY,
                    "우선순위·라벨·날짜는 팀장·관리자가 정해요 (내가 제안한 할 일은 배정 전까지 고칠 수 있어요)");
        }
        if (request.startDate() != null && request.dueDate() != null && request.startDate().isAfter(request.dueDate())) {
            throw new BusinessException(ErrorCode.TASK_BAD_DATES);
        }
        List<String> labels = request.labels() == null ? List.of() : request.labels().stream()
                .filter(Objects::nonNull).map(String::strip).filter(l -> !l.isEmpty()).distinct().toList();
        TaskPriority priority = request.priority() == null ? TaskPriority.NONE : request.priority();
        if (taskRepository.updateProperties(teamId, taskId, priority, request.startDate(), request.dueDate(), labels) == 0) {
            throw new BusinessException(ErrorCode.TASK_NOT_FOUND);
        }
        taskNotifier.updated(taskId, before.assigneeId(), before.assigneeId(),
                !Objects.equals(before.dueDate(), request.dueDate()), userId);
        return findTask(teamId, taskId);
    }

    /** 체크리스트·댓글 서비스가 쓰는 확인: 팀원이고 카드가 이 팀 것인지 */
    TaskDtos.Task requireTask(Long teamId, Long taskId, Long userId) {
        teamAccess.requireMember(teamId, userId);
        return findTask(teamId, taskId);
    }

    @Transactional
    public void delete(Long teamId, Long taskId, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        TaskDtos.Task task = lockedTask(teamId, taskId);
        if (!me.canManage() && !isMyProposal(task, userId)) {
            throw new BusinessException(ErrorCode.TASK_MANAGER_ONLY,
                    "할 일을 지우는 건 팀장·관리자만 할 수 있어요 (내가 제안한 할 일은 배정 전까지 지울 수 있어요)");
        }
        if (taskRepository.deleteTask(teamId, taskId) == 0) {
            throw new BusinessException(ErrorCode.TASK_NOT_FOUND);
        }
    }

    // ── 담당자: 시작·제출·제출 취소 ──────────────────────────────────────

    /** 할 일 → 진행 중. 담당자만 */
    @Transactional
    public TaskDtos.Task start(Long teamId, Long taskId, Long userId) {
        TaskDtos.Task task = requireAssignee(teamId, taskId, userId);
        requireStage(task, TaskStage.TODO);
        changed(taskRepository.start(teamId, taskId, task.columnId(), column(teamId, TaskStage.IN_PROGRESS).id()));
        taskRepository.insertEvent(taskId, userId, "STARTED", null, null, null);
        return findTask(teamId, taskId);
    }

    /** 할 일·진행 중 → 검토 중. 담당자만. 한 일 설명(필수)·첨부 파일·브랜치·링크를 남기고 팀장·관리자에게 알려요 */
    @Transactional
    public TaskDtos.Task submit(Long teamId, Long taskId, TaskDtos.SubmitRequest request, Long userId) {
        TaskDtos.Task task = requireAssignee(teamId, taskId, userId);
        requireStage(task, TaskStage.TODO, TaskStage.IN_PROGRESS);
        List<String> links = cleanLinks(request.links());
        List<Long> fileIds = request.fileIds() == null ? List.of()
                : request.fileIds().stream().filter(Objects::nonNull).distinct().toList();
        if (taskRepository.countTeamFiles(teamId, fileIds) != fileIds.size()) {
            throw new BusinessException(ErrorCode.TASK_BAD_FILE);
        }
        changed(taskRepository.submit(teamId, taskId, task.columnId(), column(teamId, TaskStage.REVIEW).id()));
        Long eventId = taskRepository.insertEvent(taskId, userId, "SUBMITTED", null, request.note().strip(), links,
                blankToNull(request.branch()));
        taskRepository.attachFiles(eventId, fileIds);
        taskNotifier.submitted(taskId, userId, taskRepository.findReviewerIds(teamId));
        return findTask(teamId, taskId);
    }

    /** 검토 중 → 진행 중. 담당자가 검토 전에 고치고 싶을 때 */
    @Transactional
    public TaskDtos.Task cancelSubmit(Long teamId, Long taskId, Long userId) {
        TaskDtos.Task task = requireAssignee(teamId, taskId, userId);
        requireStage(task, TaskStage.REVIEW);
        changed(taskRepository.cancelSubmit(teamId, taskId, task.columnId(),
                column(teamId, TaskStage.IN_PROGRESS).id()));
        taskRepository.insertEvent(taskId, userId, "CANCELED", null, null, null);
        return findTask(teamId, taskId);
    }

    /** 개인 공간에서는 제출하지 않아도 바로 완료해요. */
    @Transactional
    public TaskDtos.Task complete(Long teamId, Long taskId, Long userId) {
        requireManager(teamAccess.requireMember(teamId, userId));
        if (!teamRepository.isPersonal(teamId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "개인 공간에서만 바로 완료할 수 있어요");
        }
        requireAssignable(isAssignable(teamId, userId));
        TaskDtos.Task task = lockedTask(teamId, taskId);
        requireStage(task, TaskStage.TODO, TaskStage.IN_PROGRESS, TaskStage.REVIEW);
        changed(taskRepository.approve(teamId, taskId, task.columnId(), column(teamId, TaskStage.DONE).id(), userId));
        recordCompletion(teamId, task, userId, null, null);
        return findTask(teamId, taskId);
    }

    private void recordCompletion(Long teamId, TaskDtos.Task task, Long userId, String message, List<String> links) {
        if (task.assigneeId() == null) {
            taskRepository.assign(teamId, task.id(), userId);
        }
        taskRepository.insertEvent(task.id(), userId, "APPROVED", null, message, links);
    }

    /**
     * 커밋 메시지의 "closes #N" → 제출, 개인 공간은 바로 완료. 이미 검토 중·완료면 건너뛰어요.
     * 내가 맡았거나 담당자가 없는 카드만 돼요. 담당자가 없으면 커밋한 사람이 담당자가 되고, 커밋 주소를 링크로 남겨요.
     * 다른 사람이 맡은 카드는 그 사람이 직접 제출해요 (남의 카드를 대신 내고 내가 승인하는 일이 없게).
     *
     * @return 처리했으면 true
     */
    @Transactional
    public boolean submitFromCommit(Long teamId, Long taskId, Long userId, String commitUrl, String commitMessage) {
        boolean member = isAssignable(teamId, userId);
        TaskDtos.Task task = lockedTask(teamId, taskId);
        if (!member || task.stage() == TaskStage.REVIEW || task.stage() == TaskStage.DONE
                || (task.assigneeId() != null && !userId.equals(task.assigneeId()))) {
            return false;
        }
        String firstLine = commitMessage == null ? "" : commitMessage.strip().lines().findFirst().orElse("");
        List<String> links = commitUrl == null ? null : List.of(commitUrl);
        if (teamRepository.isPersonal(teamId)) {
            // 이미 올라간 커밋 기록은 카드가 바뀌어도 남겨요.
            if (taskRepository.approve(teamId, taskId, task.columnId(),
                    column(teamId, TaskStage.DONE).id(), userId) == 0) {
                return false;
            }
            recordCompletion(teamId, task, userId, "커밋으로 완료: " + firstLine, links);
            return true;
        }
        // 제출이 된 뒤에 담당자와 기록을 남겨요 (제출이 안 되면 아무것도 안 남아요)
        if (taskRepository.submit(teamId, taskId, task.columnId(), column(teamId, TaskStage.REVIEW).id()) == 0) {
            return false;
        }
        if (task.assigneeId() == null) {
            taskRepository.assign(teamId, taskId, userId);
            taskRepository.insertEvent(taskId, userId, "ASSIGNED", userId, null, null);
        }
        taskRepository.insertEvent(taskId, userId, "SUBMITTED", null, "커밋으로 제출: " + firstLine, links);
        taskNotifier.submitted(taskId, userId, taskRepository.findReviewerIds(teamId));
        return true;
    }

    /**
     * 커밋 하나가 여러 카드를 가리킬 때 먼저 불러요. 팀원 → 카드(id 순) 차례로 미리 잠가서,
     * 두 사람이 같은 카드들을 다른 순서로 적어 동시에 커밋해도 서로 기다리다 멈추지 않아요.
     */
    @Transactional
    public void lockForCommit(Long teamId, Long userId, List<Long> taskIds) {
        taskRepository.holdMember(teamId, userId);
        taskIds.stream().distinct().sorted().forEach(id -> taskRepository.lockTask(teamId, id));
    }

    // ── 팀장·관리자: 승인·반려·다시 열기 ──────────────────────────────────────

    /** 검토 중 → 완료. 완료 시각은 제출한 시각으로 남아요 */
    @Transactional
    public TaskDtos.Task approve(Long teamId, Long taskId, TaskDtos.ReviewRequest request, Long userId) {
        TaskDtos.Task task = requireReviewer(teamId, taskId, userId);
        requireStage(task, TaskStage.REVIEW);
        requireSameSubmission(task, request == null ? null : request.submissionId());
        String message = request == null ? null : blankToNull(request.message());
        changed(taskRepository.approve(teamId, taskId, task.columnId(), column(teamId, TaskStage.DONE).id(), userId));
        taskRepository.insertEvent(taskId, userId, "APPROVED", null, message, null);
        taskNotifier.approved(taskId, task.assigneeId(), userId, message);
        return findTask(teamId, taskId);
    }

    /** 검토 중 → 진행 중. 피드백을 꼭 남겨요 */
    @Transactional
    public TaskDtos.Task reject(Long teamId, Long taskId, TaskDtos.RejectRequest request, Long userId) {
        TaskDtos.Task task = requireReviewer(teamId, taskId, userId);
        requireStage(task, TaskStage.REVIEW);
        requireSameSubmission(task, request.submissionId());
        String feedback = request.message().strip();
        changed(taskRepository.reject(teamId, taskId, task.columnId(),
                column(teamId, TaskStage.IN_PROGRESS).id(), userId));
        taskRepository.insertEvent(taskId, userId, "REJECTED", null, feedback, null);
        taskNotifier.rejected(taskId, task.assigneeId(), userId, feedback);
        return findTask(teamId, taskId);
    }

    /** 완료 → 진행 중 (담당자가 없거나 팀을 나갔으면 할 일). 나중에 문제가 보였을 때 */
    @Transactional
    public TaskDtos.Task reopen(Long teamId, Long taskId, TaskDtos.ReviewRequest request, Long userId) {
        TeamMember me = teamAccess.requireMember(teamId, userId);
        requireManager(me);
        // 담당자의 팀원 행을 카드보다 먼저 잡아야 해서, 누구인지 먼저 읽어요
        Long assigneeId = findTask(teamId, taskId).assigneeId();
        boolean stillMember = assigneeId != null && taskRepository.holdMember(teamId, assigneeId);
        TaskDtos.Task task = lockedTask(teamId, taskId);
        requireStage(task, TaskStage.DONE);
        if (!Objects.equals(task.assigneeId(), assigneeId)) {
            throw new BusinessException(ErrorCode.TASK_WRONG_STAGE);
        }
        String reason = request == null ? null : blankToNull(request.message());
        TaskStage to = stillMember ? TaskStage.IN_PROGRESS : TaskStage.TODO;
        changed(taskRepository.reopen(teamId, taskId, task.columnId(), column(teamId, to).id()));
        taskRepository.insertEvent(taskId, userId, "REOPENED", null, reason, null);
        if (assigneeId != null && !stillMember) {
            taskRepository.assign(teamId, taskId, null);
            taskRepository.insertEvent(taskId, userId, "UNASSIGNED", assigneeId, null, null);
        }
        taskNotifier.reopened(taskId, stillMember ? assigneeId : null, userId, reason);
        return findTask(teamId, taskId);
    }

    // ── 확인 ──────────────────────────────────────────

    private TaskDtos.Task requireAssignee(Long teamId, Long taskId, Long userId) {
        teamAccess.requireMember(teamId, userId);
        TaskDtos.Task task = lockedTask(teamId, taskId);
        if (!userId.equals(task.assigneeId())) {
            throw new BusinessException(ErrorCode.TASK_ASSIGNEE_ONLY);
        }
        return task;
    }

    /** 팀장·관리자여야 하고, 내가 맡은 일이면 검토할 다른 팀장·관리자가 없어야 해요 */
    private TaskDtos.Task requireReviewer(Long teamId, Long taskId, Long userId) {
        requireManager(teamAccess.requireMember(teamId, userId));
        TaskDtos.Task task = lockedTask(teamId, taskId);
        if (userId.equals(task.assigneeId()) && !isOnlyReviewer(teamId, userId)) {
            throw new BusinessException(ErrorCode.TASK_SELF_REVIEW);
        }
        return task;
    }

    private static void requireManager(TeamMember me) {
        if (!me.canManage()) {
            throw new BusinessException(ErrorCode.TASK_MANAGER_ONLY);
        }
    }

    /** 팀장·관리자가 나 혼자인가 */
    private boolean isOnlyReviewer(Long teamId, Long userId) {
        return taskRepository.findReviewerIds(teamId).stream().allMatch(userId::equals);
    }

    /**
     * 내가 제안했고 아직 한 번도 배정하지 않은 카드. 팀장·관리자였을 때 만든 정식 카드나,
     * 담당자가 있다가 비워진 카드(제출·댓글 기록이 있어요)는 아니에요
     */
    private static boolean isMyProposal(TaskDtos.Task task, Long userId) {
        return task.proposal() && userId.equals(task.createdBy()) && task.assigneeId() == null
                && task.stage() == TaskStage.TODO;
    }

    /** 검토하던 사람이 본 제출이 지금 제출과 같은지. 번호가 없으면(예전 화면) 확인하지 않아요 */
    private static void requireSameSubmission(TaskDtos.Task task, Long seenId) {
        if (seenId != null && !seenId.equals(task.submissionId())) {
            throw new BusinessException(ErrorCode.TASK_SUBMISSION_CHANGED);
        }
    }

    private static void requireStage(TaskDtos.Task task, TaskStage... allowed) {
        for (TaskStage stage : allowed) {
            if (task.stage() == stage) {
                return;
            }
        }
        throw new BusinessException(ErrorCode.TASK_WRONG_STAGE,
                "지금은 '" + task.stage().label() + "' 단계라 할 수 없어요. 새로고침해 주세요");
    }

    /** 단계를 바꾸는 사이 다른 사람이 먼저 바꿨으면 0 이에요 */
    private static void changed(int rows) {
        if (rows == 0) {
            throw new BusinessException(ErrorCode.TASK_WRONG_STAGE);
        }
    }

    private TaskDtos.Column column(Long teamId, TaskStage stage) {
        return taskRepository.findColumn(teamId, stage)
                .orElseThrow(() -> new BusinessException(ErrorCode.TASK_COLUMN_NOT_FOUND,
                        "이 팀 보드에 '" + stage.label() + "' 칸이 없어요"));
    }

    /** 빈 링크는 빼고, 웹 주소·Orbit 주소가 아니면 막아요 */
    private static List<String> cleanLinks(List<String> links) {
        if (links == null) {
            return List.of();
        }
        List<String> cleaned = links.stream().filter(Objects::nonNull).map(String::strip)
                .filter(l -> !l.isEmpty()).toList();
        if (cleaned.stream().anyMatch(l -> !l.matches(LINK_PATTERN) || l.startsWith("//") || l.startsWith("/\\"))) {
            throw new BusinessException(ErrorCode.TASK_BAD_LINK);
        }
        return cleaned;
    }

    /** 담당자는 비워 두거나, 이 팀의 팀원이어야 해요. 팀원 행을 잡아 두니 카드·팀 행보다 먼저 불러요 */
    private boolean isAssignable(Long teamId, Long assigneeId) {
        return assigneeId == null || taskRepository.holdMember(teamId, assigneeId);
    }

    private static void requireAssignable(boolean assignable) {
        if (!assignable) {
            throw new BusinessException(ErrorCode.ASSIGNEE_NOT_TEAM_MEMBER);
        }
    }

    /** 바꾸기 전에 카드를 잠그고 읽어요 */
    private TaskDtos.Task lockedTask(Long teamId, Long taskId) {
        taskRepository.lockTask(teamId, taskId);
        return findTask(teamId, taskId);
    }

    private TaskDtos.Task findTask(Long teamId, Long taskId) {
        return taskRepository.findTask(teamId, taskId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TASK_NOT_FOUND));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}

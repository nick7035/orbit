package com.orbit.task;

import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;

/**
 * 할 일 타임라인 (설계: docs/타임라인.md)
 *  - 보기: 팀원 누구나
 *  - 마일스톤 만들기·고치기·지우기, 할 일을 마일스톤에 넣기, 선행 작업 잇기·끊기: 팀장·관리자
 *  - 할 일 막대의 날짜(시작일·마감일)는 기존 속성 API(PATCH /tasks/{id}/properties) 로 바꿔요
 * 바꾸는 요청은 모두 바뀐 타임라인 전체를 돌려줘요.
 */
@Service
public class TimelineService {

    /** 마일스톤 하나의 최대 길이 (한 학기 넉넉히) */
    static final long MAX_MILESTONE_DAYS = 366;

    private final TimelineRepository repository;
    private final TeamAccess access;

    public TimelineService(TimelineRepository repository, TeamAccess access) {
        this.repository = repository;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public TimelineDtos.Timeline timeline(Long teamId, Long userId) {
        TeamMember me = access.requireMember(teamId, userId);
        return new TimelineDtos.Timeline(
                repository.findMilestones(teamId),
                repository.findTaskMilestones(teamId),
                repository.findLinks(teamId),
                me.canManage());
    }

    @Transactional
    public TimelineDtos.Timeline createMilestone(Long teamId, Long userId, TimelineDtos.MilestoneRequest req) {
        requireManager(teamId, userId);
        checkDates(req);
        repository.insertMilestone(teamId, userId, req);
        return timeline(teamId, userId);
    }

    @Transactional
    public TimelineDtos.Timeline updateMilestone(Long teamId, Long userId, Long milestoneId, TimelineDtos.MilestoneRequest req) {
        requireManager(teamId, userId);
        checkDates(req);
        if (repository.updateMilestone(teamId, milestoneId, req) == 0) {
            throw new BusinessException(ErrorCode.TIMELINE_MILESTONE_NOT_FOUND);
        }
        return timeline(teamId, userId);
    }

    @Transactional
    public TimelineDtos.Timeline deleteMilestone(Long teamId, Long userId, Long milestoneId) {
        requireManager(teamId, userId);
        if (repository.deleteMilestone(teamId, milestoneId) == 0) {
            throw new BusinessException(ErrorCode.TIMELINE_MILESTONE_NOT_FOUND);
        }
        return timeline(teamId, userId);
    }

    @Transactional
    public TimelineDtos.Timeline setTaskMilestone(Long teamId, Long userId, Long taskId, Long milestoneId) {
        requireManager(teamId, userId);
        if (milestoneId != null && !repository.milestoneExists(teamId, milestoneId)) {
            throw new BusinessException(ErrorCode.TIMELINE_MILESTONE_NOT_FOUND);
        }
        if (repository.setTaskMilestone(teamId, taskId, milestoneId) == 0) {
            throw new BusinessException(ErrorCode.TASK_NOT_FOUND);
        }
        return timeline(teamId, userId);
    }

    /** taskId 는 dependsOnId 가 끝나야 시작해요. 자기 자신·다른 팀 할 일·순환은 막아요 */
    @Transactional
    public TimelineDtos.Timeline addLink(Long teamId, Long userId, Long taskId, Long dependsOnId) {
        requireManager(teamId, userId);
        if (taskId.equals(dependsOnId)) {
            throw new BusinessException(ErrorCode.TIMELINE_LINK_CYCLE, "자기 자신을 선행 작업으로 고를 수 없어요");
        }
        if (!repository.taskExists(teamId, taskId) || !repository.taskExists(teamId, dependsOnId)) {
            throw new BusinessException(ErrorCode.TASK_NOT_FOUND);
        }
        repository.lockLinks(teamId);
        if (repository.reaches(dependsOnId, taskId)) {
            throw new BusinessException(ErrorCode.TIMELINE_LINK_CYCLE);
        }
        repository.insertLink(taskId, dependsOnId, userId);
        return timeline(teamId, userId);
    }

    @Transactional
    public TimelineDtos.Timeline removeLink(Long teamId, Long userId, Long taskId, Long dependsOnId) {
        requireManager(teamId, userId);
        if (!repository.taskExists(teamId, taskId)) {
            throw new BusinessException(ErrorCode.TASK_NOT_FOUND);
        }
        repository.deleteLink(taskId, dependsOnId);
        return timeline(teamId, userId);
    }

    private void requireManager(Long teamId, Long userId) {
        if (!access.requireMember(teamId, userId).canManage()) {
            throw new BusinessException(ErrorCode.TASK_MANAGER_ONLY, "타임라인의 마일스톤·선행 작업은 팀장·관리자만 바꿀 수 있어요");
        }
    }

    private static void checkDates(TimelineDtos.MilestoneRequest req) {
        if (req.endDate().isBefore(req.startDate())
                || ChronoUnit.DAYS.between(req.startDate(), req.endDate()) > MAX_MILESTONE_DAYS) {
            throw new BusinessException(ErrorCode.TASK_BAD_DATES, "끝나는 날은 시작일보다 같거나 뒤여야 하고, 마일스톤은 1년까지예요");
        }
    }
}

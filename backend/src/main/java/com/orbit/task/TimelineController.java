package com.orbit.task;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/** 할 일 타임라인(간트 차트): 마일스톤 · 할 일의 마일스톤 · 선행 작업 */
@Tag(name = "할 일 타임라인", description = "마일스톤(큰 단계)과 선행 작업(화살표). 보기는 팀원, 바꾸기는 팀장·관리자")
@RestController
@RequestMapping("/api/teams/{teamId}")
public class TimelineController {

    private final TimelineService service;

    public TimelineController(TimelineService service) {
        this.service = service;
    }

    @Operation(summary = "타임라인 정보", description = "마일스톤, 할 일별 마일스톤, 선행 작업. 할 일 막대 날짜는 /board 에 있어요")
    @GetMapping("/timeline")
    public ApiResponse<TimelineDtos.Timeline> timeline(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.timeline(teamId, userId));
    }

    @Operation(summary = "마일스톤 만들기", description = "팀장·관리자")
    @PostMapping("/timeline/milestones")
    public ApiResponse<TimelineDtos.Timeline> createMilestone(@PathVariable Long teamId, @LoginUser Long userId,
                                                             @Valid @RequestBody TimelineDtos.MilestoneRequest req) {
        return ApiResponse.ok(service.createMilestone(teamId, userId, req));
    }

    @Operation(summary = "마일스톤 고치기", description = "팀장·관리자")
    @PatchMapping("/timeline/milestones/{milestoneId}")
    public ApiResponse<TimelineDtos.Timeline> updateMilestone(@PathVariable Long teamId, @PathVariable Long milestoneId,
                                                             @LoginUser Long userId,
                                                             @Valid @RequestBody TimelineDtos.MilestoneRequest req) {
        return ApiResponse.ok(service.updateMilestone(teamId, userId, milestoneId, req));
    }

    @Operation(summary = "마일스톤 지우기", description = "팀장·관리자. 속해 있던 할 일은 '마일스톤 없음' 이 돼요")
    @DeleteMapping("/timeline/milestones/{milestoneId}")
    public ApiResponse<TimelineDtos.Timeline> deleteMilestone(@PathVariable Long teamId, @PathVariable Long milestoneId,
                                                             @LoginUser Long userId) {
        return ApiResponse.ok(service.deleteMilestone(teamId, userId, milestoneId));
    }

    @Operation(summary = "할 일을 마일스톤에 넣기·빼기", description = "팀장·관리자. milestoneId 가 null 이면 빼요")
    @PutMapping("/tasks/{taskId}/milestone")
    public ApiResponse<TimelineDtos.Timeline> setTaskMilestone(@PathVariable Long teamId, @PathVariable Long taskId,
                                                              @LoginUser Long userId,
                                                              @RequestBody TimelineDtos.TaskMilestoneRequest req) {
        return ApiResponse.ok(service.setTaskMilestone(teamId, userId, taskId, req.milestoneId()));
    }

    @Operation(summary = "선행 작업 잇기", description = "팀장·관리자. dependsOnId 가 끝나야 이 할 일을 시작해요. 순환은 409")
    @PostMapping("/tasks/{taskId}/dependencies")
    public ApiResponse<TimelineDtos.Timeline> addLink(@PathVariable Long teamId, @PathVariable Long taskId,
                                                     @LoginUser Long userId,
                                                     @Valid @RequestBody TimelineDtos.LinkRequest req) {
        return ApiResponse.ok(service.addLink(teamId, userId, taskId, req.dependsOnId()));
    }

    @Operation(summary = "선행 작업 끊기", description = "팀장·관리자")
    @DeleteMapping("/tasks/{taskId}/dependencies/{dependsOnId}")
    public ApiResponse<TimelineDtos.Timeline> removeLink(@PathVariable Long teamId, @PathVariable Long taskId,
                                                        @PathVariable Long dependsOnId, @LoginUser Long userId) {
        return ApiResponse.ok(service.removeLink(teamId, userId, taskId, dependsOnId));
    }
}

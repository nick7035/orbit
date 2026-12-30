package com.orbit.task;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "할 일 보드", description = "칸·카드 조회, 만들기·배정, 시작·제출·검토(승인·반려)·개인 공간 바로 완료·다시 열기 (팀원만)")
@RestController
@RequestMapping("/api/teams/{teamId}")
public class TaskController {

    private final TaskService taskService;

    public TaskController(TaskService taskService) {
        this.taskService = taskService;
    }

    @Operation(summary = "보드 보기", description = "팀 이름과 4칸(할 일·진행 중·검토 중·완료)을 한 번에 줘요. 칸마다 카드가 순서대로 들어 있어요. me 에 내가 할 수 있는 일(배정·검토)이 있어요")
    @GetMapping("/board")
    public ApiResponse<TaskDtos.Board> board(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(taskService.board(teamId, userId));
    }

    @Operation(summary = "보드 칸 이름 바꾸기", description = "팀장·관리자만. 이름만 바뀌고 칸의 단계(할 일·진행 중·검토 중·완료)와 순서는 그대로예요")
    @PatchMapping("/columns/{columnId}")
    public ApiResponse<TaskDtos.Column> renameColumn(@PathVariable Long teamId, @PathVariable Long columnId,
                                                     @Valid @RequestBody TaskDtos.RenameColumnRequest request,
                                                     @LoginUser Long userId) {
        return ApiResponse.ok(taskService.renameColumn(teamId, columnId, request.name(), userId));
    }

    @Operation(summary = "카드 하나 보기")
    @GetMapping("/tasks/{taskId}")
    public ApiResponse<TaskDtos.Task> get(@PathVariable Long teamId, @PathVariable Long taskId,
                                          @LoginUser Long userId) {
        return ApiResponse.ok(taskService.get(teamId, taskId, userId));
    }

    @Operation(summary = "카드 기록", description = "만들기·배정·제출(메모·링크)·반려(피드백)·승인 등을 오래된 것부터")
    @GetMapping("/tasks/{taskId}/events")
    public ApiResponse<List<TaskDtos.Event>> events(@PathVariable Long teamId, @PathVariable Long taskId,
                                                    @LoginUser Long userId) {
        return ApiResponse.ok(taskService.events(teamId, taskId, userId));
    }

    @Operation(summary = "카드 만들기", description = "번호(#1, #2 ...)를 붙여 할 일 칸에 넣어요. 담당자는 팀장·관리자만 정할 수 있고, 팀원은 담당자 없이 제안해요 (아니면 403 TASK_MANAGER_ONLY)")
    @PostMapping("/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TaskDtos.Task> create(@PathVariable Long teamId,
                                             @Valid @RequestBody TaskDtos.CreateRequest request,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(taskService.create(teamId, request, userId));
    }

    @Operation(summary = "카드 수정", description = "제목·설명·담당자·마감일을 바꿔요. 네 값을 모두 보내고, 비우거나 null 이면 지워져요. 팀장·관리자만 (내가 제안한 카드는 배정 전까지 나도). 담당자가 정해지면 진행 중, 빠지면 할 일 칸")
    @PatchMapping("/tasks/{taskId}")
    public ApiResponse<TaskDtos.Task> update(@PathVariable Long teamId, @PathVariable Long taskId,
                                             @Valid @RequestBody TaskDtos.UpdateRequest request,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(taskService.update(teamId, taskId, request, userId));
    }

    @Operation(summary = "담당자 정하기", description = "팀장·관리자만. assigneeId 가 null 이면 담당자를 빼요. 배정하면 바로 진행 중(새 담당자에게 알림), 빼면 할 일 칸. 완료된 일은 409")
    @PatchMapping("/tasks/{taskId}/assignee")
    public ApiResponse<TaskDtos.Task> assign(@PathVariable Long teamId, @PathVariable Long taskId,
                                             @RequestBody TaskDtos.AssignRequest request,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(taskService.assign(teamId, taskId, request.assigneeId(), userId));
    }

    @Operation(summary = "카드 속성", description = "우선순위·라벨(5개까지)·시작일·마감일. 네 값을 모두 보내요. 팀장·관리자만 (내가 제안한 카드는 배정 전까지 나도). 시작일이 마감일보다 늦으면 400")
    @PatchMapping("/tasks/{taskId}/properties")
    public ApiResponse<TaskDtos.Task> properties(@PathVariable Long teamId, @PathVariable Long taskId,
                                                 @Valid @RequestBody TaskDtos.PropertiesRequest request,
                                                 @LoginUser Long userId) {
        return ApiResponse.ok(taskService.updateProperties(teamId, taskId, request, userId));
    }

    @Operation(summary = "시작", description = "할 일 → 진행 중. 담당자만")
    @PostMapping("/tasks/{taskId}/start")
    public ApiResponse<TaskDtos.Task> start(@PathVariable Long teamId, @PathVariable Long taskId,
                                            @LoginUser Long userId) {
        return ApiResponse.ok(taskService.start(teamId, taskId, userId));
    }

    @Operation(summary = "제출", description = "할 일·진행 중 → 검토 중. 담당자만. 메모와 링크(5개까지)를 남기고 팀장·관리자에게 알려요")
    @PostMapping("/tasks/{taskId}/submit")
    public ApiResponse<TaskDtos.Task> submit(@PathVariable Long teamId, @PathVariable Long taskId,
                                             @Valid @RequestBody TaskDtos.SubmitRequest request,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(taskService.submit(teamId, taskId, request, userId));
    }

    @Operation(summary = "제출 취소", description = "검토 중 → 진행 중. 담당자만")
    @PostMapping("/tasks/{taskId}/cancel-submit")
    public ApiResponse<TaskDtos.Task> cancelSubmit(@PathVariable Long teamId, @PathVariable Long taskId,
                                                   @LoginUser Long userId) {
        return ApiResponse.ok(taskService.cancelSubmit(teamId, taskId, userId));
    }

    @Operation(summary = "바로 완료", description = "개인 공간의 팀장·관리자만 할 일·진행 중·검토 중 카드를 바로 완료해요")
    @PostMapping("/tasks/{taskId}/complete")
    public ApiResponse<TaskDtos.Task> complete(@PathVariable Long teamId, @PathVariable Long taskId,
                                               @LoginUser Long userId) {
        return ApiResponse.ok(taskService.complete(teamId, taskId, userId));
    }

    @Operation(summary = "승인", description = "검토 중 → 완료. 팀장·관리자만. 내가 맡은 일은 다른 팀장·관리자가 승인해요 (나 혼자면 가능). 완료 시각은 제출한 시각")
    @PostMapping("/tasks/{taskId}/approve")
    public ApiResponse<TaskDtos.Task> approve(@PathVariable Long teamId, @PathVariable Long taskId,
                                              @Valid @RequestBody(required = false) TaskDtos.ReviewRequest request,
                                              @LoginUser Long userId) {
        return ApiResponse.ok(taskService.approve(teamId, taskId, request, userId));
    }

    @Operation(summary = "반려", description = "검토 중 → 진행 중. 팀장·관리자만. 피드백을 꼭 써야 해요. 담당자에게 알림이 가요")
    @PostMapping("/tasks/{taskId}/reject")
    public ApiResponse<TaskDtos.Task> reject(@PathVariable Long teamId, @PathVariable Long taskId,
                                             @Valid @RequestBody TaskDtos.RejectRequest request,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(taskService.reject(teamId, taskId, request, userId));
    }

    @Operation(summary = "다시 열기", description = "완료 → 진행 중 (담당자가 없으면 할 일). 팀장·관리자만")
    @PostMapping("/tasks/{taskId}/reopen")
    public ApiResponse<TaskDtos.Task> reopen(@PathVariable Long teamId, @PathVariable Long taskId,
                                             @Valid @RequestBody(required = false) TaskDtos.ReviewRequest request,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(taskService.reopen(teamId, taskId, request, userId));
    }

    @Operation(summary = "카드 삭제", description = "팀장·관리자만 (내가 제안한 카드는 배정 전까지 나도)")
    @DeleteMapping("/tasks/{taskId}")
    public ApiResponse<Void> delete(@PathVariable Long teamId, @PathVariable Long taskId, @LoginUser Long userId) {
        taskService.delete(teamId, taskId, userId);
        return ApiResponse.ok();
    }
}

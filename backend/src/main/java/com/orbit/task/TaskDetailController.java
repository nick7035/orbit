package com.orbit.task;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "할 일 상세", description = "카드 체크리스트(하위 할 일)와 댓글(@멘션·이모지 반응). 팀원만")
@RestController
@RequestMapping("/api/teams/{teamId}/tasks/{taskId}")
public class TaskDetailController {

    private final TaskDetailService service;

    public TaskDetailController(TaskDetailService service) {
        this.service = service;
    }

    @Operation(summary = "체크리스트 보기")
    @GetMapping("/checklist")
    public ApiResponse<List<TaskDtos.ChecklistItem>> checklist(@PathVariable Long teamId, @PathVariable Long taskId,
                                                               @LoginUser Long userId) {
        return ApiResponse.ok(service.checklist(teamId, taskId, userId));
    }

    @Operation(summary = "체크리스트 항목 추가", description = "담당자와 팀장·관리자만. 바뀐 체크리스트 전체를 돌려줘요")
    @PostMapping("/checklist")
    public ApiResponse<List<TaskDtos.ChecklistItem>> addChecklistItem(@PathVariable Long teamId, @PathVariable Long taskId,
                                                                      @Valid @RequestBody TaskDtos.ChecklistCreateRequest request,
                                                                      @LoginUser Long userId) {
        return ApiResponse.ok(service.addChecklistItem(teamId, taskId, request.title(), userId));
    }

    @Operation(summary = "체크리스트 항목 고치기·체크", description = "title·done 중 바꿀 값만. 담당자와 팀장·관리자만")
    @PatchMapping("/checklist/{itemId}")
    public ApiResponse<List<TaskDtos.ChecklistItem>> updateChecklistItem(@PathVariable Long teamId, @PathVariable Long taskId,
                                                                         @PathVariable Long itemId,
                                                                         @Valid @RequestBody TaskDtos.ChecklistUpdateRequest request,
                                                                         @LoginUser Long userId) {
        return ApiResponse.ok(service.updateChecklistItem(teamId, taskId, itemId, request, userId));
    }

    @Operation(summary = "체크리스트 항목 지우기", description = "담당자와 팀장·관리자만")
    @DeleteMapping("/checklist/{itemId}")
    public ApiResponse<List<TaskDtos.ChecklistItem>> deleteChecklistItem(@PathVariable Long teamId, @PathVariable Long taskId,
                                                                         @PathVariable Long itemId, @LoginUser Long userId) {
        return ApiResponse.ok(service.deleteChecklistItem(teamId, taskId, itemId, userId));
    }

    @Operation(summary = "댓글 보기", description = "오래된 것부터. 지운 댓글은 deleted=true, 내용 없이 자리만")
    @GetMapping("/comments")
    public ApiResponse<List<TaskDtos.Comment>> comments(@PathVariable Long teamId, @PathVariable Long taskId,
                                                        @LoginUser Long userId) {
        return ApiResponse.ok(service.comments(teamId, taskId, userId));
    }

    @Operation(summary = "댓글 쓰기", description = "mentionUserIds 로 부른 팀원에게 멘션 알림, 담당자에게 새 댓글 알림. 바뀐 댓글 전체를 돌려줘요")
    @PostMapping("/comments")
    public ApiResponse<List<TaskDtos.Comment>> addComment(@PathVariable Long teamId, @PathVariable Long taskId,
                                                          @Valid @RequestBody TaskDtos.CommentRequest request,
                                                          @LoginUser Long userId) {
        return ApiResponse.ok(service.addComment(teamId, taskId, request, userId));
    }

    @Operation(summary = "댓글 고치기", description = "쓴 사람만. 새로 부른 사람에게만 멘션 알림")
    @PatchMapping("/comments/{commentId}")
    public ApiResponse<List<TaskDtos.Comment>> updateComment(@PathVariable Long teamId, @PathVariable Long taskId,
                                                             @PathVariable Long commentId,
                                                             @Valid @RequestBody TaskDtos.CommentRequest request,
                                                             @LoginUser Long userId) {
        return ApiResponse.ok(service.updateComment(teamId, taskId, commentId, request, userId));
    }

    @Operation(summary = "댓글 지우기", description = "쓴 사람이나 팀장·관리자")
    @DeleteMapping("/comments/{commentId}")
    public ApiResponse<List<TaskDtos.Comment>> deleteComment(@PathVariable Long teamId, @PathVariable Long taskId,
                                                             @PathVariable Long commentId, @LoginUser Long userId) {
        return ApiResponse.ok(service.deleteComment(teamId, taskId, commentId, userId));
    }

    @Operation(summary = "이모지 반응", description = "누르면 더하고, 한 번 더 누르면 빼요")
    @PostMapping("/comments/{commentId}/reactions")
    public ApiResponse<List<TaskDtos.Comment>> react(@PathVariable Long teamId, @PathVariable Long taskId,
                                                     @PathVariable Long commentId,
                                                     @Valid @RequestBody TaskDtos.ReactionRequest request,
                                                     @LoginUser Long userId) {
        return ApiResponse.ok(service.react(teamId, taskId, commentId, request.emoji(), userId));
    }
}

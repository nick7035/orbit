package com.orbit.community;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 알림", description = "Launchpad 머리말의 종. 모두 로그인이 필요하고 내 것만 봐요")
@RestController
@RequestMapping("/api/community/me/notifications")
public class CommunityNotificationController {

    private final CommunityNotificationService service;

    public CommunityNotificationController(CommunityNotificationService service) {
        this.service = service;
    }

    @Operation(summary = "내 알림", description = "20개씩 번호 큰 순. before 보다 작은 번호부터")
    @GetMapping
    public ApiResponse<CommunityNotificationService.Page> list(@RequestParam(required = false) Long before,
                                                               @LoginUser Long userId) {
        return ApiResponse.ok(service.list(userId, before));
    }

    @Operation(summary = "안 읽은 알림 수")
    @GetMapping("/unread")
    public ApiResponse<CommunityNotificationService.Unread> unread(@LoginUser Long userId) {
        return ApiResponse.ok(service.unread(userId));
    }

    @Operation(summary = "알림 하나 읽음")
    @PutMapping("/{id}/read")
    public ApiResponse<Void> read(@PathVariable long id, @LoginUser Long userId) {
        service.read(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "그 번호까지 모두 읽음")
    @PutMapping("/read")
    public ApiResponse<Void> readUpTo(@RequestParam(required = false) Long upTo, @LoginUser Long userId) {
        service.readUpTo(userId, upTo);
        return ApiResponse.ok();
    }
}

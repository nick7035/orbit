package com.orbit.notification;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.notification.NotificationDtos.NotificationPage;
import com.orbit.notification.NotificationDtos.ReadAllResult;
import com.orbit.notification.NotificationDtos.UnreadCount;
import com.orbit.notification.NotificationType.Area;
import com.orbit.notification.NotificationType.Tab;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "알림", description = """
        내 알림 목록, 안 읽은 개수, 읽음 처리.
        새 알림은 웹소켓 /user/queue/notifications 로도 바로 와요 (목록의 알림 하나와 같은 모양)""")
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService service;
    private final NotificationTargetCheck targetCheck;

    public NotificationController(NotificationService service, NotificationTargetCheck targetCheck) {
        this.service = service;
        this.targetCheck = targetCheck;
    }

    @Operation(summary = "내 알림 목록", description = """
            최신순. tab: ALL(전체), MENTION(나를 부름), TASK(할 일·마감), COMMIT(커밋), FILE(파일),
            마켓은 REQUEST(새 의뢰), QUOTE(견적), CONTRACT(외주).
            다음 쪽은 응답의 nextBefore 를 before 로 넘겨요""")
    @GetMapping
    public ApiResponse<NotificationPage> list(
            @LoginUser Long userId,
            @Parameter(description = "ORBIT(Orbit 알림만) / MARKET(마켓 알림만). 비우면 모두") @RequestParam(required = false) Area area,
            @RequestParam(defaultValue = "ALL") Tab tab,
            @Parameter(description = "이 id 보다 오래된 알림부터") @RequestParam(required = false) Long before,
            @Parameter(description = "한 번에 가져올 개수 (1~50)") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "true 면 안 읽은 알림만") @RequestParam(defaultValue = "false") boolean unread) {
        return ApiResponse.ok(service.list(userId, area, tab, before, size, unread));
    }

    @Operation(summary = "안 읽은 알림 개수", description = "전체 개수와 탭별 개수")
    @GetMapping("/unread-count")
    public ApiResponse<UnreadCount> unreadCount(
            @LoginUser Long userId,
            @Parameter(description = "ORBIT(Orbit 알림만) / MARKET(마켓 알림만). 비우면 모두") @RequestParam(required = false) Area area) {
        return ApiResponse.ok(service.unreadCount(userId, area));
    }

    @Operation(summary = "알림이 가리키는 곳 확인",
            description = "누르기 전에 확인해요. ok=false 면 끝난 회의·지운 할 일처럼 이미 없어진 곳이라 message 를 보여 줘요")
    @GetMapping("/{notificationId}/target")
    public ApiResponse<NotificationTargetCheck.Result> target(@LoginUser Long userId, @PathVariable long notificationId) {
        NotificationTargetCheck.Result r = targetCheck.checkNotification(userId, notificationId);
        if (r == null) {
            throw com.orbit.common.ApiException.notFound("알림");
        }
        return ApiResponse.ok(r);
    }

    @Operation(summary = "알림 하나 읽음")
    @PatchMapping("/{notificationId}/read")
    public ApiResponse<Void> read(@LoginUser Long userId, @PathVariable long notificationId) {
        service.markRead(userId, notificationId);
        return ApiResponse.ok();
    }

    @Operation(summary = "모두 읽음", description = "tab 을 주면 그 탭의 알림만 읽음으로 바꿔요")
    @PostMapping("/read-all")
    public ApiResponse<ReadAllResult> readAll(
            @LoginUser Long userId,
            @Parameter(description = "ORBIT(Orbit 알림만) / MARKET(마켓 알림만). 비우면 모두") @RequestParam(required = false) Area area,
            @RequestParam(defaultValue = "ALL") Tab tab) {
        return ApiResponse.ok(new ReadAllResult(service.markAllRead(userId, area, tab)));
    }
}

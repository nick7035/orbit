package com.orbit.notification;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.notification.AlertDtos.Settings;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "알림 설정", description = "종류별 사이트 알림 켜기·끄기, 방해 금지 시간 (모든 팀에 똑같이 적용)")
@RestController
@RequestMapping("/api/users/me/notification-settings")
public class NotificationSettingsController {

    private final NotificationSettingsService service;

    public NotificationSettingsController(NotificationSettingsService service) {
        this.service = service;
    }

    @Operation(summary = "내 알림 설정")
    @GetMapping
    public ApiResponse<Settings> get(@LoginUser Long userId) {
        return ApiResponse.ok(service.get(userId, NotificationType.Area.ORBIT));
    }

    @Operation(summary = "내 알림 설정 저장", description = """
            방해 금지: enabled=true 면 start·end(예: "23:00")와 days(MONDAY ... SUNDAY, 하나 이상)가 필요해요.
            23:00 ~ 07:00 처럼 밤을 넘겨도 되고, 요일은 시작하는 날 기준이에요.
            방해 금지 중에 온 알림은 목록에만 남고 화면에 바로 뜨지 않아요 (allowMention 이면 나를 부른 알림은 떠요).""")
    @PutMapping
    public ApiResponse<Settings> save(@Valid @RequestBody Settings request, @LoginUser Long userId) {
        return ApiResponse.ok(service.update(userId, NotificationType.Area.ORBIT, request));
    }

    @Operation(summary = "내 마켓 알림 설정", description = "Orbit 알림 설정과 따로예요. 모양은 같고 allowMention 은 쓰지 않아요")
    @GetMapping("/market")
    public ApiResponse<Settings> getMarket(@LoginUser Long userId) {
        return ApiResponse.ok(service.get(userId, NotificationType.Area.MARKET));
    }

    @Operation(summary = "내 마켓 알림 설정 저장")
    @PutMapping("/market")
    public ApiResponse<Settings> saveMarket(@Valid @RequestBody Settings request, @LoginUser Long userId) {
        return ApiResponse.ok(service.update(userId, NotificationType.Area.MARKET, request));
    }
}

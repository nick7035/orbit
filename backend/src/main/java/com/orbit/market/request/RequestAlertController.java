package com.orbit.market.request;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "새 의뢰 알림", description = "내 분야에 새 의뢰가 올라오면 알림 받기")
@RestController
@RequestMapping("/api/market/request-alerts")
public class RequestAlertController {

    private final RequestAlertService service;

    public RequestAlertController(RequestAlertService service) {
        this.service = service;
    }

    public record SettingForm(boolean enabled) {
    }

    @Operation(summary = "내 새 의뢰 알림", description = "categories 는 의뢰를 받는 중인 내 전문가 프로필들의 분야예요")
    @GetMapping
    public ApiResponse<RequestAlertService.Setting> setting(@LoginUser Long userId) {
        return ApiResponse.ok(service.setting(userId));
    }

    @Operation(summary = "새 의뢰 알림 켜고 끄기")
    @PutMapping
    public ApiResponse<RequestAlertService.Setting> change(@RequestBody SettingForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.change(userId, form.enabled()));
    }
}

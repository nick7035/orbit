package com.orbit.market.contract;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "외주 스튜디오", description = "작업자 쪽 한곳: 메뉴 숫자, 정산")
@RestController
@RequestMapping("/api/market/studio")
public class StudioMoneyController {

    private final StudioMoneyService service;

    public StudioMoneyController(StudioMoneyService service) {
        this.service = service;
    }

    @Operation(summary = "외주 스튜디오 메뉴 숫자", description = "새 의뢰 · 진행 중 외주 · 받았는지 확인할 돈")
    @GetMapping("/summary")
    public ApiResponse<StudioMoneyService.Summary> summary(@LoginUser Long userId) {
        return ApiResponse.ok(service.summary(userId));
    }

    @Operation(summary = "정산", description = "내가 맡은 외주(진행 중·완료)의 계약금·잔금 흐름과 내가 받은 돈")
    @GetMapping("/money")
    public ApiResponse<StudioMoneyService.Money> money(@LoginUser Long userId) {
        return ApiResponse.ok(service.money(userId));
    }
}

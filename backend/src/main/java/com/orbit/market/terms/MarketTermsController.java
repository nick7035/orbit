package com.orbit.market.terms;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.terms.MarketTermsService.AgreeRequest;
import com.orbit.market.terms.MarketTermsService.Status;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "마켓 약관", description = "마켓 약관 동의 (Orbit 가입과 따로)")
@RestController
@RequestMapping("/api/market/terms")
public class MarketTermsController {

    private final MarketTermsService service;

    public MarketTermsController(MarketTermsService service) {
        this.service = service;
    }

    public record MarketingRequest(boolean on) {
    }

    @Operation(summary = "내 약관 동의 상태", description = "ready 가 false 면 이 DB 에서는 아직 동의를 받지 않아요")
    @GetMapping("/me")
    public ApiResponse<Status> me(@LoginUser Long userId) {
        return ApiResponse.ok(service.status(userId));
    }

    @Operation(summary = "약관 동의", description = "필수(age·service·trade·privacy)가 하나라도 빠지거나 약관 버전이 다르면 400")
    @PostMapping("/agree")
    public ApiResponse<Status> agree(@RequestBody AgreeRequest request, @LoginUser Long userId) {
        return ApiResponse.ok(service.agree(userId, request));
    }

    @Operation(summary = "혜택·소식 받기 바꾸기 (선택 동의)")
    @PutMapping("/marketing")
    public ApiResponse<Status> marketing(@RequestBody MarketingRequest request, @LoginUser Long userId) {
        return ApiResponse.ok(service.marketing(userId, request.on()));
    }
}

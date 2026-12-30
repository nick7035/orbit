package com.orbit.auth;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.auth.dto.LoginResponse;
import com.orbit.common.auth.BearerToken;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "로그인", description = "웹 로그인을 데스크톱 앱으로 넘기기")
@RestController
@RequestMapping("/api/auth/app-code")
public class AppLoginController {

    public record CodeResponse(String code) {
    }

    public record ExchangeRequest(String code) {
    }

    private final AppLoginService service;
    private final UserTokens tokens;

    public AppLoginController(AppLoginService service, UserTokens tokens) {
        this.service = service;
        this.tokens = tokens;
    }

    @Operation(summary = "앱 로그인 코드 받기", description = "로그인한 웹이 앱을 열기 직전에 불러요. 1분 안에 한 번만 쓸 수 있어요")
    @PostMapping
    public ApiResponse<CodeResponse> create(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        // 웹 로그인이 끝나는 때를 알아야 해서 @LoginUser 대신 출입증을 직접 봐요
        UserTokens.Session session = BearerToken.from(authorization).flatMap(tokens::verify)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        return ApiResponse.ok(new CodeResponse(service.create(session)));
    }

    @Operation(summary = "앱 로그인 코드를 출입증으로 바꾸기", description = "로그인 없이 불러요. 앱 로그인은 웹 로그인이 끝나는 때에 같이 끝나요")
    @PostMapping("/exchange")
    public ApiResponse<LoginResponse> exchange(@RequestBody ExchangeRequest request) {
        return ApiResponse.ok(service.exchange(request.code()));
    }
}

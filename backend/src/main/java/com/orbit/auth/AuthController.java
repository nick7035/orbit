package com.orbit.auth;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.auth.dto.LoginRequest;
import com.orbit.auth.dto.LoginResponse;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@Tag(name = "로그인", description = "이메일 로그인 (출입증 = JWT 발급)")
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final LoginAttempts attempts;

    public AuthController(AuthService authService, LoginAttempts attempts) {
        this.authService = authService;
        this.attempts = attempts;
    }

    @Operation(summary = "로그인",
            description = "성공하면 출입증(accessToken)을 줘요. 이메일이나 비밀번호가 틀리면 401 LOGIN_FAILED. "
                    + "10분에 10번 넘게 틀리면 429 LOGIN_RATE_LIMITED. "
                    + "remember 를 true 로 보내면 출입증이 30일, 아니면 24시간이에요")
    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        attempts.check(http.getRemoteAddr(), request.email());
        LoginResponse response = authService.login(request);
        attempts.succeeded(http.getRemoteAddr(), request.email());
        return ApiResponse.ok(response);
    }
}

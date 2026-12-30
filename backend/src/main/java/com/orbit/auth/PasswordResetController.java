package com.orbit.auth;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.auth.dto.EmailCodeRequest;
import com.orbit.auth.dto.PasswordResetRequest;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@Tag(name = "비밀번호 찾기", description = "메일 코드로 비밀번호를 다시 설정해요 (로그인 없이 불러요)")
@RestController
@RequestMapping("/api/auth/password-reset")
public class PasswordResetController {

    private final PasswordService passwords;
    private final LoginAttempts attempts;
    private final MailCodeLimit mailLimit;

    public PasswordResetController(PasswordService passwords, LoginAttempts attempts, MailCodeLimit mailLimit) {
        this.mailLimit = mailLimit;
        this.passwords = passwords;
        this.attempts = attempts;
    }

    @Operation(summary = "재설정 코드 보내기", description = "가입된 이메일이 아니어도 똑같이 성공해요. 60초에 1번, 같은 주소(IP)에서 10분에 20번까지 (429)")
    @PostMapping("/code")
    public ApiResponse<Void> sendCode(@Valid @RequestBody EmailCodeRequest request, HttpServletRequest http) {
        mailLimit.count(http.getRemoteAddr());
        passwords.sendResetCode(request.email());
        return ApiResponse.ok();
    }

    @Operation(summary = "비밀번호 다시 설정", description = "성공하면 다른 로그인이 모두 끊겨요. 자동 로그인은 하지 않아요")
    @PostMapping
    public ApiResponse<Void> reset(@Valid @RequestBody PasswordResetRequest request, HttpServletRequest http) {
        passwords.reset(request.email(), request.code(), request.newPassword(),
                Boolean.TRUE.equals(request.unlinkSocial()));
        // 비밀번호를 잊어 여러 번 틀린 사람이 바로 로그인할 수 있게
        attempts.reset(http.getRemoteAddr(), request.email());
        return ApiResponse.ok();
    }
}

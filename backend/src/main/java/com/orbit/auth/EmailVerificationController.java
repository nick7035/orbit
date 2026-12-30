package com.orbit.auth;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.auth.dto.EmailCodeRequest;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse;
import com.orbit.user.UserService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@Tag(name = "이메일 인증", description = "회원가입에 쓰는 인증 코드 (로그인 없이 불러요)")
@RestController
@RequestMapping("/api/auth")
public class EmailVerificationController {

    public record Status(boolean enabled) {
    }

    private final EmailVerificationService verification;
    private final UserService users;
    private final MailCodeLimit mailLimit;

    public EmailVerificationController(EmailVerificationService verification, UserService users,
                                       MailCodeLimit mailLimit) {
        this.mailLimit = mailLimit;
        this.verification = verification;
        this.users = users;
    }

    @Operation(summary = "이메일 인증 켜짐 여부", description = "false 면 DB 에 V38 가 아직 없어서 코드 없이 가입해요")
    @GetMapping("/email-verification")
    public ApiResponse<Status> status() {
        return ApiResponse.ok(new Status(verification.enabled()));
    }

    @Operation(summary = "가입 인증 코드 보내기",
            description = "이미 가입된 이메일이면 409. 60초에 1번, 이메일당 하루 10번, 같은 주소(IP)에서 10분에 20번까지 (429)")
    @PostMapping("/email-code")
    public ApiResponse<Void> sendSignupCode(@Valid @RequestBody EmailCodeRequest request, HttpServletRequest http) {
        verification.requireEnabled();
        mailLimit.count(http.getRemoteAddr());
        if (UserService.isPlaceholderEmail(UserService.normalizeEmail(request.email()))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "메일을 받을 수 있는 이메일을 입력해 주세요");
        }
        if (!users.isEmailAvailable(request.email())) {
            throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
        }
        verification.send(request.email(), EmailVerificationService.Purpose.SIGNUP, null);
        return ApiResponse.ok();
    }
}

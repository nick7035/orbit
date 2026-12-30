package com.orbit.user;

import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.auth.PasswordService;
import com.orbit.auth.SocialLoginController;
import com.orbit.auth.dto.PasswordChangeResponse;
import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.phonepass.PhonePassService;
import com.orbit.user.dto.ChangePasswordRequest;
import com.orbit.user.dto.CheckPasswordRequest;
import com.orbit.user.dto.EmailCheckResponse;
import com.orbit.user.dto.EmailVerifyRequest;
import com.orbit.user.dto.SignupRequest;
import com.orbit.user.dto.UpdateProfileRequest;
import com.orbit.user.dto.UserResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

@Tag(name = "회원", description = "회원가입·내 정보")
@Validated
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    private final PasswordService passwords;

    public UserController(UserService userService, PasswordService passwords) {
        this.userService = userService;
        this.passwords = passwords;
    }

    @Operation(summary = "회원가입", description = "이메일 중복이면 409 EMAIL_DUPLICATED, 입력값이 틀리면 400 INVALID_INPUT")
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UserResponse> signUp(@Valid @RequestBody SignupRequest request) {
        return ApiResponse.ok(userService.signUp(request));
    }

    @Operation(summary = "이메일 중복 확인", description = "available 이 true 면 가입할 수 있어요")
    @GetMapping("/check-email")
    public ApiResponse<EmailCheckResponse> checkEmail(
            @RequestParam @NotBlank(message = "이메일을 입력해 주세요") @Email(message = "이메일 형식이 아니에요") String email) {
        return ApiResponse.ok(new EmailCheckResponse(email, userService.isEmailAvailable(email)));
    }

    @Operation(summary = "내 정보 보기")
    @GetMapping("/me")
    public ApiResponse<UserResponse> me(@LoginUser Long userId) {
        return ApiResponse.ok(userService.me(userId));
    }

    @Operation(summary = "내 정보 수정", description = "이름과 별명을 바꿔요. 별명을 비우면 이름이 보여요")
    @PatchMapping("/me")
    public ApiResponse<UserResponse> updateMe(@Valid @RequestBody UpdateProfileRequest request, @LoginUser Long userId) {
        return ApiResponse.ok(userService.updateProfile(userId, request));
    }

    @Operation(summary = "내 이메일 인증 코드 보내기", description = "이미 인증했거나 대체 이메일이면 400. 60초에 1번 (429)")
    @PostMapping("/me/email-code")
    public ApiResponse<Void> sendMyEmailCode(@LoginUser Long userId) {
        userService.sendMyEmailCode(userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "내 이메일 인증", description = "코드가 틀리면 400 EMAIL_CODE_WRONG, 5번 틀리면 EMAIL_CODE_LOCKED")
    @PostMapping("/me/email-verify")
    public ApiResponse<Void> verifyMyEmail(@Valid @RequestBody EmailVerifyRequest request, @LoginUser Long userId) {
        userService.verifyMyEmail(userId, request.code());
        return ApiResponse.ok();
    }

    @Operation(summary = "현재 비밀번호 확인",
            description = "바꾸기 전에 지금 비밀번호만 확인해요. 틀리면 400 WRONG_PASSWORD, 10분에 10번까지(429)")
    @PostMapping("/me/password/check")
    public ApiResponse<Void> checkPassword(@Valid @RequestBody CheckPasswordRequest request, @LoginUser Long userId) {
        passwords.checkCurrent(userId, request.currentPassword());
        return ApiResponse.ok();
    }

    @Operation(summary = "비밀번호 변경",
            description = "현재 비밀번호가 틀리면 400 WRONG_PASSWORD, 새 비밀번호가 같으면 400 SAME_PASSWORD, 10분에 5번까지(429). "
                    + "다른 로그인은 끊기고, 이 기기가 쓸 새 출입증을 줘요 (remember 가 true 면 30일짜리)")
    @PatchMapping("/me/password")
    public ApiResponse<PasswordChangeResponse> changePassword(@Valid @RequestBody ChangePasswordRequest request,
                                                              @LoginUser Long userId,
                                                              HttpServletRequest http) {
        // @CookieValue 는 % 가 섞인 값에서 500 이 나서 원본을 읽어요
        return ApiResponse.ok(passwords.change(userId, request,
                SocialLoginController.rawCookie(http, PhonePassService.COOKIE)));
    }
}

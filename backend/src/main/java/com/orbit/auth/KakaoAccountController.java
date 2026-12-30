package com.orbit.auth;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.auth.dto.LoginResponse;
import com.orbit.common.auth.BearerToken;
import com.orbit.common.auth.LoginUser;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "카카오 계정", description = "내 카카오 계정 연결·해제, 처음 보는 카카오 로그인 처리")
@RestController
@RequestMapping("/api/auth/oauth/kakao")
public class KakaoAccountController {

    public record StartRequest(String origin, String returnTo) {
    }

    public record StartResponse(String url) {
    }

    public record SignupRequest(Boolean remember) {
    }

    /** 연결을 시작한 브라우저를 알아보는 쿠키 (로그인 쿠키와 따로) */
    static final String LINK_COOKIE = "orbit_kakao_link";

    private final KakaoAccountService accounts;
    private final SocialLoginService social;
    private final UserTokens tokens;

    public KakaoAccountController(KakaoAccountService accounts, SocialLoginService social, UserTokens tokens) {
        this.accounts = accounts;
        this.social = social;
        this.tokens = tokens;
    }

    @Operation(summary = "내 카카오 연결 상태", description = "configured=false 면 서버 .env 에 카카오 설정이 아직 없어요")
    @GetMapping("/account")
    public ApiResponse<KakaoAccountService.Status> status(@LoginUser Long userId) {
        return ApiResponse.ok(accounts.status(userId));
    }

    @Operation(summary = "카카오 연결 시작", description = "돌려준 url 로 이동하면 카카오 화면이 나와요. 끝나면 returnTo 화면으로 돌아와요")
    @PostMapping("/link/start")
    public ApiResponse<StartResponse> start(@RequestBody StartRequest request, @LoginUser Long userId,
                                            HttpServletRequest http, HttpServletResponse response) {
        KakaoAccountService.Start start = accounts.start(userId, request.origin(), request.returnTo());
        response.addHeader(HttpHeaders.SET_COOKIE,
                linkCookie(http, start.nonce(), KakaoAccountService.STATE_TTL_SECONDS).toString());
        return ApiResponse.ok(new StartResponse(start.url()));
    }

    @Operation(summary = "카카오 연결 끊기")
    @DeleteMapping("/account")
    public ApiResponse<Void> disconnect(@LoginUser Long userId) {
        accounts.disconnect(userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "처음 보는 카카오 정보", description = "로그인 콜백이 심은 쿠키의 닉네임·사진. 로그인 없이 불러요")
    @GetMapping("/pending")
    public ApiResponse<SocialLoginService.PendingInfo> pending(HttpServletRequest http) {
        return ApiResponse.ok(social.pendingInfo(pendingValue(http)));
    }

    @Operation(summary = "처음 보는 카카오로 새 계정 만들기", description = "로그인 없이 불러요. 쿠키는 성공·실패와 상관없이 지워요")
    @PostMapping("/pending/signup")
    public ApiResponse<LoginResponse> signup(@RequestBody(required = false) SignupRequest request,
                                             HttpServletRequest http, HttpServletResponse response) {
        clearPending(http, response);
        boolean remember = request != null && Boolean.TRUE.equals(request.remember());
        return ApiResponse.ok(social.pendingSignup(pendingValue(http), remember));
    }

    @Operation(summary = "처음 보는 카카오를 내 계정에 연결", description = "로그인해서 불러요. 쿠키는 성공·실패와 상관없이 지워요")
    @PostMapping("/pending/link")
    public ApiResponse<Void> link(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                  HttpServletRequest http, HttpServletResponse response) {
        // @LoginUser 로 받으면 401 일 때 쿠키가 남아서 직접 확인해요. 출입증 버전도 필요해요
        clearPending(http, response);
        UserTokens.Session session = BearerToken.from(authorization).flatMap(tokens::verify)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        social.pendingLink(session.userId(), session.version(), pendingValue(http));
        return ApiResponse.ok();
    }

    @Operation(summary = "처음 보는 카카오 취소", description = "쿠키만 지워요. 로그인 없이 불러요")
    @DeleteMapping("/pending")
    public ApiResponse<Void> cancel(HttpServletRequest http, HttpServletResponse response) {
        clearPending(http, response);
        return ApiResponse.ok();
    }

    private static String pendingValue(HttpServletRequest http) {
        return SocialLoginController.rawCookie(http, SocialLoginController.PENDING_COOKIE);
    }

    private static void clearPending(HttpServletRequest http, HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, SocialLoginController.pendingCookie(http, "", 0).toString());
    }

    static ResponseCookie linkCookie(HttpServletRequest http, String value, long maxAgeSeconds) {
        return SocialLoginController.cookie(http, LINK_COOKIE, value, "/api/auth/oauth/kakao", maxAgeSeconds);
    }
}

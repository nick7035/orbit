package com.orbit.auth;

import java.net.URI;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

import com.orbit.auth.dto.LoginResponse;
import com.orbit.common.response.ApiResponse;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "로그인", description = "소셜 로그인 (GitHub · 카카오)")
@RestController
public class SocialLoginController {

    public record StartRequest(String origin, String redirect) {
    }

    public record StartResponse(String url) {
    }

    public record ExchangeRequest(Boolean remember) {
    }

    /** 로그인을 시작한 브라우저를 알아보는 쿠키. 콜백 주소가 두 곳이라 Path 는 /api */
    public static final String LOGIN_COOKIE = "orbit_login_oauth";

    /** 콜백에서 화면으로 출입증 교환권을 넘기는 쿠키. 교환 주소에만 실려요 */
    public static final String TICKET_COOKIE = "orbit_oauth_ticket";
    private static final String EXCHANGE_PATH = "/api/auth/oauth/exchange";

    /** 처음 보는 카카오를 고를 때까지 들고 있는 쿠키. 선택 화면이 부르는 주소에만 실려요 */
    public static final String PENDING_COOKIE = "orbit_kakao_pending";
    static final String PENDING_PATH = "/api/auth/oauth/kakao/pending";

    private final SocialLoginService social;
    private final KakaoAccountService kakaoAccounts;

    public SocialLoginController(SocialLoginService social, KakaoAccountService kakaoAccounts) {
        this.social = social;
        this.kakaoAccounts = kakaoAccounts;
    }

    @Operation(summary = "쓸 수 있는 소셜 로그인", description = "false 면 서버 .env 에 그 로그인 설정이 아직 없어요")
    @GetMapping("/api/auth/oauth/providers")
    public ApiResponse<SocialLoginService.Providers> providers() {
        return ApiResponse.ok(social.providers());
    }

    @Operation(summary = "소셜 로그인 시작", description = "provider: github, kakao. 돌려준 url 로 이동하면 로그인 화면이 나와요")
    @PostMapping("/api/auth/oauth/{provider}/start")
    public ApiResponse<StartResponse> start(@PathVariable String provider, @RequestBody StartRequest request,
                                            HttpServletRequest http, HttpServletResponse response) {
        SocialLoginService.Start start = social.start(SocialLoginService.parse(provider), request.origin(), request.redirect());
        response.addHeader(HttpHeaders.SET_COOKIE,
                loginCookie(http, start.nonce(), SocialLoginService.STATE_TTL_SECONDS).toString());
        return ApiResponse.ok(new StartResponse(start.url()));
    }

    @Operation(summary = "카카오 로그인에서 돌아오는 주소", description = "카카오가 부르는 주소라 직접 부르지 않아요. 카카오 디벨로퍼스의 Redirect URI 에 등록해요. 카카오 계정 연결과 카카오 로그인이 같이 써요")
    @GetMapping(SocialLoginService.KAKAO_CALLBACK)
    public ResponseEntity<Void> kakaoCallback(@RequestParam(required = false) String code,
                                              @RequestParam(required = false) String state,
                                              @RequestParam(required = false) String error,
                                              HttpServletRequest http) {
        // "내 정보 > 카카오 연결"도 같은 주소로 돌아와요 (state 로 구분)
        if (kakaoAccounts.isLinkState(state)) {
            String to = kakaoAccounts.callback(code, state, error,
                    rawCookie(http, KakaoAccountController.LINK_COOKIE));
            return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(to))
                    .header(HttpHeaders.SET_COOKIE, KakaoAccountController.linkCookie(http, "", 0).toString())
                    .build();
        }
        return loginRedirect(http, true,
                social.callback(SocialLoginService.Provider.KAKAO, code, state, error, rawCookie(http, LOGIN_COOKIE)));
    }

    /**
     * 쿠키 원본 값. @CookieValue 는 URL 디코딩을 해서 % 가 섞인 값이면 500 이 나요 (검수 L-2).
     * 원본 그대로 넘기면 맞지 않는 값으로 보고 "다시 시도해 주세요"로 끝나요
     */
    public static String rawCookie(HttpServletRequest http, String name) {
        Cookie c = WebUtils.getCookie(http, name);
        return c == null ? null : c.getValue();
    }

    @Operation(summary = "소셜 로그인 마치기", description = "콜백이 심은 쿠키를 출입증으로 바꿔요. 로그인 없이 부르고, 쿠키는 한 번 쓰면 지워요. "
            + "본문 { \"remember\": true } 를 보내면 출입증이 30일이에요 (본문은 없어도 돼요)")
    @PostMapping(EXCHANGE_PATH)
    public ApiResponse<LoginResponse> exchange(@RequestBody(required = false) ExchangeRequest request,
                                               HttpServletRequest http, HttpServletResponse response) {
        // 실패해도 지워지게 먼저 넣어요
        response.addHeader(HttpHeaders.SET_COOKIE, ticketCookie(http, "", 0).toString());
        boolean remember = request != null && Boolean.TRUE.equals(request.remember());
        return ApiResponse.ok(social.exchange(rawCookie(http, TICKET_COOKIE), remember));
    }

    /**
     * 로그인 콜백의 응답: 로그인 쿠키는 지우고, 성공했으면 교환권 쿠키를 심어요. 처음 보는 카카오면 선택 쿠키를 심어요.
     *
     * @param dropPending 남아 있던 카카오 선택 쿠키를 지울지. 카카오로 로그인했으면 쓸 일이 없어서 지우고,
     *                    GitHub 이면 둬요: 처음 보는 카카오를 GitHub 으로 로그인하는 내 계정에 연결하는 중일 수 있어요 (10분이면 끝나요)
     */
    public static ResponseEntity<Void> loginRedirect(HttpServletRequest http, boolean dropPending,
                                                     SocialLoginService.Callback result) {
        ResponseEntity.BodyBuilder res = ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(result.location()))
                .header(HttpHeaders.SET_COOKIE, loginCookie(http, "", 0).toString());
        if (result.ticket() != null) {
            res.header(HttpHeaders.SET_COOKIE,
                    ticketCookie(http, result.ticket(), SocialLoginService.TICKET_TTL_SECONDS).toString());
            if (dropPending) {
                res.header(HttpHeaders.SET_COOKIE, pendingCookie(http, "", 0).toString());
            }
        }
        if (result.kakaoPending() != null) {
            res.header(HttpHeaders.SET_COOKIE,
                    pendingCookie(http, result.kakaoPending(), SocialLoginService.PENDING_TTL_SECONDS).toString());
        }
        return res.build();
    }

    /** 값이 비고 maxAge 0 이면 지우기 */
    public static ResponseCookie loginCookie(HttpServletRequest http, String value, long maxAgeSeconds) {
        return cookie(http, LOGIN_COOKIE, value, "/api", maxAgeSeconds);
    }

    private static ResponseCookie ticketCookie(HttpServletRequest http, String value, long maxAgeSeconds) {
        return cookie(http, TICKET_COOKIE, value, EXCHANGE_PATH, maxAgeSeconds);
    }

    static ResponseCookie pendingCookie(HttpServletRequest http, String value, long maxAgeSeconds) {
        return cookie(http, PENDING_COOKIE, value, PENDING_PATH, maxAgeSeconds);
    }

    static ResponseCookie cookie(HttpServletRequest http, String name, String value, String path,
                                         long maxAgeSeconds) {
        boolean https = http.isSecure();
        return ResponseCookie.from(name, value)
                .httpOnly(true).secure(https).sameSite("Lax").path(path).maxAge(maxAgeSeconds)
                .build();
    }
}

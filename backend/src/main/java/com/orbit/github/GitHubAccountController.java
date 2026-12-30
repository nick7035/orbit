package com.orbit.github;

import java.net.URI;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.auth.SocialLoginController;
import com.orbit.auth.SocialLoginService;
import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "GitHub 계정", description = "내 GitHub 계정 연결·해제 (팀원마다 자기 계정으로 커밋해요)")
@RestController
@RequestMapping("/api/github")
public class GitHubAccountController {

    public record StartRequest(String origin, String returnTo) {
    }

    public record StartResponse(String url) {
    }

    public record RepoItem(String fullName, String defaultBranch, boolean isPrivate, boolean push, boolean admin) {
    }

    /** 연결을 시작한 브라우저를 알아보는 쿠키 */
    private static final String OAUTH_COOKIE = "orbit_gh_oauth";

    private final GitHubAccountService accounts;
    private final GitHubClient github;
    private final SocialLoginService socialLogin;

    public GitHubAccountController(GitHubAccountService accounts, GitHubClient github, SocialLoginService socialLogin) {
        this.accounts = accounts;
        this.github = github;
        this.socialLogin = socialLogin;
    }

    @Operation(summary = "내 GitHub 연결 상태", description = "configured=false 면 서버에 OAuth App 설정(.env)이 아직 없어요")
    @GetMapping("/account")
    public ApiResponse<GitHubAccountService.Status> status(@LoginUser Long userId) {
        return ApiResponse.ok(accounts.status(userId));
    }

    @Operation(summary = "GitHub 연결 시작", description = "돌려준 url 로 이동하면 GitHub 로그인·허용 화면이 나와요. 끝나면 returnTo 화면으로 돌아와요")
    @PostMapping("/oauth/start")
    public ApiResponse<StartResponse> start(@RequestBody StartRequest request, @LoginUser Long userId,
                                            HttpServletRequest http, HttpServletResponse response) {
        GitHubAccountService.Start start = accounts.start(userId, request.origin(), request.returnTo());
        response.addHeader(HttpHeaders.SET_COOKIE,
                oauthCookie(http, start.nonce(), GitHubAccountService.STATE_TTL_SECONDS).toString());
        return ApiResponse.ok(new StartResponse(start.url()));
    }

    @Operation(summary = "GitHub 에서 돌아오는 주소", description = "GitHub 이 부르는 주소라 직접 부르지 않아요. OAuth App 의 Authorization callback URL 에 등록해요. GitHub 계정 연결과 GitHub 로그인이 같이 써요")
    @GetMapping("/oauth/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String error,
                                         HttpServletRequest http) {
        // @CookieValue 는 % 가 섞인 쿠키에서 500 이 나서 원본 값을 읽어요 (검수 L-2)
        String cookieNonce = SocialLoginController.rawCookie(http, OAUTH_COOKIE);
        String loginNonce = SocialLoginController.rawCookie(http, SocialLoginController.LOGIN_COOKIE);
        // "GitHub 으로 로그인"도 같은 주소로 돌아와요 (state 로 구분)
        // 쿠키는 성공·실패와 상관없이 한 번 쓰면 지워요
        if (socialLogin.isLoginState(state)) {
            return SocialLoginController.loginRedirect(http, false,
                    socialLogin.callback(SocialLoginService.Provider.GITHUB, code, state, error, loginNonce));
        }
        String to = accounts.callback(code, state, error, cookieNonce);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(to))
                .header(HttpHeaders.SET_COOKIE, oauthCookie(http, "", 0).toString())
                .build();
    }

    private static ResponseCookie oauthCookie(HttpServletRequest http, String value, long maxAgeSeconds) {
        boolean https = http.isSecure();
        return ResponseCookie.from(OAUTH_COOKIE, value)
                .httpOnly(true).secure(https).sameSite("Lax").path("/api/github/oauth").maxAge(maxAgeSeconds)
                .build();
    }

    @Operation(summary = "GitHub 연결 끊기")
    @DeleteMapping("/account")
    public ApiResponse<Void> disconnect(@LoginUser Long userId) {
        accounts.disconnect(userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "내가 볼 수 있는 저장소", description = "저장소 연결할 때 고르는 목록 (최근에 바뀐 순, 최대 100개)")
    @GetMapping("/repos")
    public ApiResponse<List<RepoItem>> myRepos(@LoginUser Long userId) {
        String token = accounts.token(userId);
        return ApiResponse.ok(github.myRepos(token).stream()
                .map(r -> new RepoItem(r.fullName(), r.defaultBranch(), r.isPrivate(), r.push(), r.admin()))
                .toList());
    }
}

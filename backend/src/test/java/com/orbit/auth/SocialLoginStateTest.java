package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.auth.JwtProvider;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.error.GlobalExceptionHandler;
import com.orbit.github.GitHubAccountRepository;
import com.orbit.github.GitHubClient;
import com.orbit.github.TokenCrypto;
import com.orbit.user.User;
import com.orbit.user.UserRepository;

import jakarta.servlet.http.Cookie;

/** 소셜 로그인은 시작한 브라우저(쿠키)에서 돌아와야만 이어져요 */
class SocialLoginStateTest {

    private final GitHubClient github = mock(GitHubClient.class);
    private final UserRepository users = mock(UserRepository.class);
    private final GitHubAccountRepository githubAccounts = mock(GitHubAccountRepository.class);
    private final TokenCrypto crypto = new TokenCrypto("test-token-key", "unused");
    private final UserTokens tokens = mock(UserTokens.class);
    private final KakaoClient kakao = mock(KakaoClient.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SocialLoginService service = new SocialLoginService(users,
            githubAccounts, github, kakao, crypto,
            tokens, jdbc,
            mock(ApplicationEventPublisher.class), mock(EmailVerificationRepository.class),
            new TransactionTemplate(mock(PlatformTransactionManager.class)), "github-id", "github-secret", "kakao-id", "");

    private record Begun(String state, String nonce) {
    }

    private Begun begin() {
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        when(github.authorizeUrl(any(), any(), state.capture(), any())).thenReturn("https://github.example/authorize");
        SocialLoginService.Start start = service.start(SocialLoginService.Provider.GITHUB, "http://localhost:5173", "/me");
        return new Begun(state.getValue(), start.nonce());
    }

    @Test
    void 쿠키가_없거나_다르면_토큰을_바꾸지_않고_거절해요() {
        Begun begun = begin();
        for (String cookie : new String[] {null, "", "0".repeat(18)}) {
            SocialLoginService.Callback result =
                    service.callback(SocialLoginService.Provider.GITHUB, "code", begun.state(), null, cookie);
            assertThat(result.location()).startsWith("/login?oauthError=");
            assertThat(result.ticket()).isNull();
        }
        verify(github, never()).exchangeCode(any(), any(), any(), any());
    }

    @Test
    void 쿠키가_같으면_다음_단계로_가요() {
        Begun begun = begin();
        SocialLoginService.Callback result =
                service.callback(SocialLoginService.Provider.GITHUB, null, begun.state(), "access_denied", begun.nonce());
        assertThat(result.location()).startsWith("/login?redirect=%2Fme&oauthError=");
        assertThat(result.ticket()).isNull();
    }

    @Test
    void 카카오_주소에도_같은_값이_심겨요() {
        when(kakao.authorizeUrl(any(), any(), any())).thenReturn("https://kauth.kakao.com/oauth/authorize");
        SocialLoginService.Start start = service.start(SocialLoginService.Provider.KAKAO, "http://localhost:5173", "/");
        assertThat(start.url()).startsWith("https://kauth.kakao.com/");
        assertThat(start.nonce()).hasSize(18);
    }

    private User member() {
        User user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        when(users.findById(7L)).thenReturn(Optional.of(user));
        when(tokens.issue(7L, 0, false)).thenReturn(new JwtProvider.Token("jwt-value", Instant.now().plusSeconds(3600)));
        when(tokens.issue(7L, 0, true)).thenReturn(new JwtProvider.Token("long-value", Instant.now().plusSeconds(7200)));
        return user;
    }

    private String ticket(String prefix, long userId, long ttlSeconds) {
        return crypto.encrypt(prefix + "|" + userId + "|" + (Instant.now().getEpochSecond() + ttlSeconds) + "|0");
    }

    @Test
    void 성공하면_주소에_출입증_없이_교환권만_줘요() {
        Begun begun = begin();
        member();
        when(github.exchangeCode(any(), any(), any(), any())).thenReturn(new String[] {"gh-token", "repo"});
        when(github.profile("gh-token"))
                .thenReturn(new GitHubClient.GitHubProfile(99L, "octo", "Octo", "", "octo@example.com"));
        when(githubAccounts.ownerOfGithubId(99L)).thenReturn(Optional.of(7L));

        SocialLoginService.Callback result =
                service.callback(SocialLoginService.Provider.GITHUB, "code", begun.state(), null, begun.nonce());

        assertThat(result.location()).isEqualTo("/login/oauth#redirect=%2Fme&provider=github").doesNotContain("token=");
        assertThat(result.ticket()).isNotNull();
        assertThat(service.exchange(result.ticket()).accessToken()).isEqualTo("jwt-value");
    }

    @Test
    void 저장하기_전에_연결이_지워졌으면_거절하고_되살리지_않아요() {
        Begun begun = begin();
        member();
        when(github.exchangeCode(any(), any(), any(), any())).thenReturn(new String[] {"gh-token", "repo"});
        when(github.profile("gh-token"))
                .thenReturn(new GitHubClient.GitHubProfile(99L, "octo", "Octo", "", "octo@example.com"));
        // 회원을 찾을 때는 연결돼 있었는데, 행을 잠그고 보니 (재설정이) 지웠어요
        when(githubAccounts.ownerOfGithubId(99L)).thenReturn(Optional.of(7L), Optional.empty());

        SocialLoginService.Callback result =
                service.callback(SocialLoginService.Provider.GITHUB, "code", begun.state(), null, begun.nonce());

        assertThat(result.ticket()).isNull();
        assertThat(result.location()).startsWith("/login?").contains("oauthError=");
        verify(tokens).lockVersion(7L);
        verify(githubAccounts, never()).upsert(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any());
    }

    @Test
    void 정상_교환권은_출입증이_돼요() {
        member();
        var response = service.exchange(ticket("oauth-exchange", 7L, 60));
        assertThat(response.accessToken()).isEqualTo("jwt-value");
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.user().id()).isEqualTo(7L);
    }

    @Test
    void 교환권은_한_번만_쓸_수_있어요() {
        member();
        String once = ticket("oauth-exchange", 7L, 60);
        assertThat(service.exchange(once).accessToken()).isEqualTo("jwt-value");

        assertThatThrownBy(() -> service.exchange(once))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        // 다른 교환권은 그대로 쓸 수 있어요
        assertThat(service.exchange(ticket("oauth-exchange", 7L, 60)).accessToken()).isEqualTo("jwt-value");
    }

    @Test
    void 잘못된_교환권은_400_이에요() {
        member();
        String good = ticket("oauth-exchange", 7L, 60);
        String tampered = good.substring(0, good.length() - 4) + (good.endsWith("AAAA") ? "BBBB" : "AAAA");
        for (String bad : new String[] {null, "", "   ", "v1:abc", tampered,
                ticket("oauth-exchange", 7L, -1), ticket("other", 7L, 60), ticket("oauth-exchange", 8L, 60),
                crypto.encrypt("oauth-exchange|7"), crypto.encrypt("oauth-exchange|x|y|z"),
                crypto.encrypt("oauth-exchange|7|" + (Instant.now().getEpochSecond() + 60) + "|5")}) {
            assertThatThrownBy(() -> service.exchange(bad))
                    .as("ticket=%s", bad)
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }

    private String signed(String payload) {
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return body + "." + crypto.sign(body);
    }

    @Test
    void 만료된_로그인_state_도_로그인용으로_봐요() {
        String expired = signed("login|GITHUB|1|http://localhost:5173|/|abc");
        assertThat(service.isLoginState(expired)).isTrue();
        assertThat(service.isLoginState(signed("7|9999999999|http://localhost:5173|/me|abc"))).isFalse();
        assertThat(service.isLoginState(expired + "x")).isFalse();
        assertThat(service.isLoginState(null)).isFalse();
    }

    @Test
    void 돌아갈_주소의_공백과_제어문자는_버려요() {
        for (String bad : new String[] {"/a b", "/a\r\nb", "/a\tb", "/\u007f", "/한글",
                null, "", "//evil.com", "/\\evil.com", "/a|b"}) {
            assertThat(SocialLoginService.safeRedirect(bad)).isEqualTo("/");
        }
        assertThat(SocialLoginService.safeRedirect("/teams/1/board?x=1")).isEqualTo("/teams/1/board?x=1");
    }

    private KakaoAccountService linkService() {
        return new KakaoAccountService(service, kakao, crypto, tokens, jdbc,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), mock(LoginMethods.class),
                "kakao-id", "");
    }

    /** 카카오 로그인을 시작해서 콜백까지 */
    private SocialLoginService.Callback kakaoCallback(String kakaoUserId) {
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        when(kakao.authorizeUrl(any(), any(), state.capture())).thenReturn("https://kauth.kakao.com/oauth/authorize");
        SocialLoginService.Start start = service.start(SocialLoginService.Provider.KAKAO, "http://localhost:5173", "/me");
        when(kakao.fetch(any(), any(), any(), any())).thenReturn(
                new KakaoClient.KakaoProfile(kakaoUserId, "닉|네임", "https://img.example/a.png", ""));
        return service.callback(SocialLoginService.Provider.KAKAO, "code", state.getValue(), null, start.nonce());
    }

    @Test
    void 처음_보는_카카오는_만들지_않고_선택_화면으로_가요() {
        SocialLoginService.Callback result = kakaoCallback("555");

        assertThat(result.location()).isEqualTo("/login/kakao#redirect=%2Fme");
        assertThat(result.ticket()).isNull();
        assertThat(result.kakaoPending()).isNotNull();
        assertThat(service.pendingInfo(result.kakaoPending()))
                .isEqualTo(new SocialLoginService.PendingInfo("닉|네임", "https://img.example/a.png"));
        verify(users, never()).saveAndFlush(any());

        var cookies = SocialLoginController.loginRedirect(new MockHttpServletRequest(), true, result)
                .getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).hasSize(2);
        assertThat(cookies.get(1)).startsWith("orbit_kakao_pending=")
                .contains("Max-Age=600", "Path=/api/auth/oauth/kakao/pending", "HttpOnly", "SameSite=Lax");
    }

    @Test
    @SuppressWarnings("unchecked")
    void 연결된_카카오면_바로_교환권을_줘요() {
        member();
        when(jdbc.query(org.mockito.ArgumentMatchers.anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(java.util.List.of(7L));

        SocialLoginService.Callback result = kakaoCallback("555");

        assertThat(result.location()).isEqualTo("/login/oauth#redirect=%2Fme&provider=kakao");
        assertThat(result.ticket()).isNotNull();
        assertThat(result.kakaoPending()).isNull();
    }

    @Test
    void 위조_만료_형식이_틀린_선택_값은_400_이에요() {
        long later = Instant.now().getEpochSecond() + 60;
        String good = kakaoCallback("555").kakaoPending();
        String tampered = good.substring(0, good.length() - 4) + (good.endsWith("AAAA") ? "BBBB" : "AAAA");
        for (String bad : new String[] {null, "", "v1:abc", tampered, crypto.encrypt("kakao-pending|555"),
                crypto.encrypt("kakao-pending|555|1|||"), crypto.encrypt("kakao-pending|555|x|||"),
                crypto.encrypt("kakao-pending|555|" + later + "|***||"),
                crypto.encrypt("oauth-exchange|555|" + later + "|||")}) {
            assertThatThrownBy(() -> service.pendingInfo(bad))
                    .as("pending=%s", bad)
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }

    @Test
    void 로그인_state_와_연결_state_는_서로_못_써요() {
        long later = Instant.now().getEpochSecond() + 60;
        String login = signed("login|KAKAO|" + later + "|http://localhost:5173|/me|abc");
        String link = signed("kakao-link|7|" + later + "|http://localhost:5173|/me|abc|0");
        KakaoAccountService accounts = linkService();

        assertThat(accounts.isLinkState(link)).isTrue();
        assertThat(accounts.isLinkState(login)).isFalse();
        assertThat(accounts.callback("code", login, null, "abc")).startsWith("/me?kakao=error&reason=");
        assertThat(service.callback(SocialLoginService.Provider.KAKAO, "code", link, null, "abc").location())
                .startsWith("/login?oauthError=");
        verify(kakao, never()).fetch(any(), any(), any(), any());
    }

    @Test
    void 카카오_설정이_없으면_연결을_시작하지_않아요() {
        KakaoAccountService none = new KakaoAccountService(service, kakao, crypto, tokens, jdbc,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), mock(LoginMethods.class), "", "");
        assertThatThrownBy(() -> none.start(7L, "http://localhost:5173", "/me"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThat(KakaoAccountController.LINK_COOKIE).isNotEqualTo(SocialLoginController.LOGIN_COOKIE);
    }

    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new SocialLoginController(service, linkService()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void 교환_쿠키를_그대로_읽어_출입증을_주고_쿠키를_지워요() throws Exception {
        member();
        String value = ticket("oauth-exchange", 7L, 60);
        for (int i = 0; i < 1000 && !(value.contains("+") && value.contains("/")); i++) {
            value = ticket("oauth-exchange", 7L, 60);
        }
        assertThat(value).contains("+", "/");

        var response = mvc().perform(post("/api/auth/oauth/exchange")
                        .cookie(new Cookie(SocialLoginController.TICKET_COOKIE, value)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("jwt-value"))
                .andReturn().getResponse();
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith("orbit_oauth_ticket=;").contains("Max-Age=0");
    }

    @Test
    void 교환_본문이_없거나_비어_있으면_보통_로그인이에요() throws Exception {
        member();
        // 본문 없음
        mvc().perform(post("/api/auth/oauth/exchange").cookie(ticketCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("jwt-value"));
        // 본문 없이 Content-Type 만
        mvc().perform(post("/api/auth/oauth/exchange").cookie(ticketCookie()).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("jwt-value"));
        for (String body : new String[] {"{}", "{\"remember\":false}"}) {
            mvc().perform(post("/api/auth/oauth/exchange").cookie(ticketCookie())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.accessToken").value("jwt-value"));
        }
    }

    @Test
    void 교환_본문의_remember_가_true_면_긴_출입증을_줘요() throws Exception {
        member();
        mvc().perform(post("/api/auth/oauth/exchange").cookie(ticketCookie())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"remember\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("long-value"));
        verify(tokens).issue(7L, 0, true);
    }

    /** 교환권은 한 번만 쓸 수 있어서 부를 때마다 새로 만들어요 */
    private Cookie ticketCookie() {
        return new Cookie(SocialLoginController.TICKET_COOKIE, ticket("oauth-exchange", 7L, 60));
    }

    @Test
    void 퍼센트가_섞인_쿠키도_400_이고_지워요() throws Exception {
        var response = mvc().perform(post("/api/auth/oauth/exchange")
                        .cookie(new Cookie(SocialLoginController.TICKET_COOKIE, "%ZZ")))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse();
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith("orbit_oauth_ticket=;").contains("Max-Age=0");
    }

    @Test
    void 콜백_성공_응답은_로그인_쿠키를_지우고_교환권을_심어요() {
        var http = new MockHttpServletRequest();
        var ok = SocialLoginController.loginRedirect(http, true,
                new SocialLoginService.Callback("/login/oauth#redirect=%2F", "t"));
        var cookies = ok.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).hasSize(3);
        assertThat(cookies.get(0)).startsWith("orbit_login_oauth=;").contains("Max-Age=0", "Path=/api;");
        assertThat(cookies.get(1)).startsWith("orbit_oauth_ticket=t;")
                .contains("Max-Age=60", "Path=/api/auth/oauth/exchange", "HttpOnly", "SameSite=Lax");
        assertThat(cookies.get(2)).startsWith("orbit_kakao_pending=;")
                .contains("Max-Age=0", "Path=/api/auth/oauth/kakao/pending");

        // GitHub 로 로그인하면 카카오 선택 쿠키는 둬요 (처음 보는 카카오를 그 계정에 연결하는 중일 수 있어요)
        var github = SocialLoginController.loginRedirect(http, false,
                new SocialLoginService.Callback("/login/oauth#redirect=%2F", "t"));
        assertThat(github.getHeaders().get(HttpHeaders.SET_COOKIE)).hasSize(2)
                .noneMatch(c -> c.startsWith("orbit_kakao_pending="));

        var failed = SocialLoginController.loginRedirect(http, true,
                new SocialLoginService.Callback("/login?oauthError=x", null));
        assertThat(failed.getHeaders().get(HttpHeaders.SET_COOKIE)).hasSize(1)
                .allMatch(c -> c.startsWith("orbit_login_oauth=;"));
    }

    @Test
    void 교환에_실패해도_교환권_쿠키는_지워요() throws Exception {
        var mvc = mvc();
        var response = mvc.perform(post("/api/auth/oauth/exchange"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse();
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE))
                .startsWith("orbit_oauth_ticket=;")
                .contains("Max-Age=0", "Path=/api/auth/oauth/exchange", "HttpOnly");
    }
}

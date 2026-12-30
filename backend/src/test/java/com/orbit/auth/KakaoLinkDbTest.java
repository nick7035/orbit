package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.github.GitHubAccountRepository;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.user.User;
import com.orbit.user.UserRepository;

import jakarta.servlet.http.Cookie;

/**
 * 카카오 계정 연결을 진짜 DB 로 확인해요. 환경 변수 ORBIT_TEST_DB 에 <b>지워도 되는 빈 DB</b> 주소를 넣었을 때만 돌아요.
 * 공용 DB 주소는 절대 넣지 마세요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        // .env 보다 우선해요
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret",
        "orbit.kakao.client-id=test-kakao"
})
class KakaoLinkDbTest {

    private static final String ORIGIN = "http://localhost:5173";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired SocialLoginService social;
    @Autowired KakaoAccountService accounts;
    @Autowired GitHubAccountService githubService;
    @Autowired GitHubAccountRepository githubAccounts;
    @Autowired UserRepository users;
    @MockitoBean KakaoClient kakao;
    @MockitoBean GitHubClient github;
    @MockitoSpyBean UserTokens tokens;
    @MockitoSpyBean EmailVerificationRepository verification;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc.update("delete from email_verifications");
        jdbc.update("delete from user_oauth_accounts");
        jdbc.update("delete from users");
    }

    // ── 도우미 ────────────────────────────────────────────────

    private void profile(String kakaoUserId, String email) {
        when(kakao.fetch(any(), any(), any(), any()))
                .thenReturn(new KakaoClient.KakaoProfile(kakaoUserId, "카카오닉", "https://img.example/a.png", email));
    }

    /** 카카오 로그인을 시작해서 콜백까지 */
    private SocialLoginService.Callback kakaoLogin(String kakaoUserId, String email) {
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        when(kakao.authorizeUrl(any(), any(), state.capture())).thenReturn("https://kauth.kakao.com/oauth/authorize");
        SocialLoginService.Start start = social.start(SocialLoginService.Provider.KAKAO, ORIGIN, "/me");
        profile(kakaoUserId, email);
        return social.callback(SocialLoginService.Provider.KAKAO, "code", state.getValue(), null, start.nonce());
    }

    private String pending(String kakaoUserId) {
        String value = kakaoLogin(kakaoUserId, "").kakaoPending();
        assertThat(value).isNotNull();
        return value;
    }

    private record Link(String state, String nonce) {
    }

    private Link startLink(long userId) {
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        when(kakao.authorizeUrl(any(), any(), state.capture())).thenReturn("https://kauth.kakao.com/oauth/authorize");
        KakaoAccountService.Start start = accounts.start(userId, ORIGIN, "/me");
        return new Link(state.getValue(), start.nonce());
    }

    private long passwordMember(String email) {
        return users.saveAndFlush(User.signUp(email, "hash", "회원")).getId();
    }

    private long socialMember(String email) {
        return users.saveAndFlush(User.social(email, "소셜", null)).getId();
    }

    private void addKakao(long userId, String kakaoUserId) {
        jdbc.update("insert into user_oauth_accounts (user_id, provider, provider_user_id, login) "
                + "values (?, 'KAKAO', ?, '닉')", userId, kakaoUserId);
    }

    private void addGitHub(long userId) {
        githubAccounts.upsert(userId, 900 + userId, "octo" + userId, null, "enc", "repo");
    }

    private String kakaoOf(long userId) {
        return jdbc.queryForList(
                "select provider_user_id from user_oauth_accounts where provider = 'KAKAO' and user_id = ?",
                String.class, userId).stream().findFirst().orElse(null);
    }

    private int memberCount() {
        return jdbc.queryForObject("select count(*) from users", Integer.class);
    }

    private static void assertInvalid(Runnable action, String message) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
            assertThat(e.getMessage()).contains(message);
        });
    }

    // ── 처음 보는 카카오 ──────────────────────────────────────

    @Test
    void 처음이에요는_회원_하나를_만들고_같은_값은_다시_못_써요() {
        String value = pending("100");
        assertThat(memberCount()).isZero();

        var response = social.pendingSignup(value, false);

        assertThat(memberCount()).isEqualTo(1);
        assertThat(kakaoOf(response.user().id())).isEqualTo("100");
        assertInvalid(() -> social.pendingSignup(value, false), "만료");
        assertThat(memberCount()).isEqualTo(1);
    }

    @Test
    void 이미_연결된_카카오로는_새로_가입하지도_로그인하지도_않아요() {
        String first = pending("100");
        String second = pending("100");
        social.pendingSignup(first, false);

        assertInvalid(() -> social.pendingSignup(second, false), "이미 Orbit 계정에 연결된");
        assertThat(memberCount()).isEqualTo(1);
    }

    @Test
    void 가입하다_실패하면_회원도_남지_않아요() {
        String value = pending("100");
        doThrow(new IllegalStateException("저장 실패")).when(tokens).lockVersion(anyLong());

        assertThatThrownBy(() -> social.pendingSignup(value, false)).isInstanceOf(IllegalStateException.class);

        assertThat(memberCount()).isZero();
    }

    @Test
    void 로그인해서_연결하면_다음부터_카카오로_그_회원이_돼요() {
        long member = passwordMember("a@example.com");

        social.pendingLink(member, tokens.currentVersion(member), pending("100"));

        assertThat(kakaoOf(member)).isEqualTo("100");
        SocialLoginService.Callback again = kakaoLogin("100", "");
        assertThat(again.kakaoPending()).isNull();
        assertThat(social.exchange(again.ticket()).user().id()).isEqualTo(member);
        assertThat(memberCount()).isEqualTo(1);
    }

    @Test
    void 남의_카카오나_두_번째_카카오는_붙이지_않아요() {
        long owner = passwordMember("a@example.com");
        long other = passwordMember("b@example.com");
        String sameAgain = pending("100");
        String forOther = pending("100");
        String second = pending("200");
        social.pendingLink(owner, tokens.currentVersion(owner), pending("100"));

        assertInvalid(() -> social.pendingLink(other, tokens.currentVersion(other), forOther), "다른 Orbit 계정");
        assertInvalid(() -> social.pendingLink(owner, tokens.currentVersion(owner), second), "이미 다른 카카오");
        social.pendingLink(owner, tokens.currentVersion(owner), sameAgain);

        assertThat(kakaoOf(owner)).isEqualTo("100");
        assertThat(kakaoOf(other)).isNull();
    }

    @Test
    void 이메일이_같아도_다른_카카오가_있으면_덮어쓰지_않아요() {
        long member = socialMember("a@example.com");
        addKakao(member, "100");

        SocialLoginService.Callback result = kakaoLogin("200", "a@example.com");

        assertThat(result.ticket()).isNull();
        assertThat(result.location()).startsWith("/login?oauthError=");
        assertThat(kakaoOf(member)).isEqualTo("100");
    }

    @Test
    void 출입증_버전이_다르면_401_이에요() {
        long member = passwordMember("a@example.com");
        String value = pending("100");

        assertThatThrownBy(() -> social.pendingLink(member, tokens.currentVersion(member) + 1, value))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
        assertThat(kakaoOf(member)).isNull();
    }

    @Test
    void 연결_주소는_출입증이_있어야_하고_쿠키는_늘_지워요() throws Exception {
        long member = passwordMember("a@example.com");
        Cookie cookie = new Cookie(SocialLoginController.PENDING_COOKIE, pending("100"));

        var denied = mvc.perform(post("/api/auth/oauth/kakao/pending/link").cookie(cookie))
                .andReturn().getResponse();
        assertThat(denied.getStatus()).isEqualTo(401);
        assertThat(denied.getHeader(HttpHeaders.SET_COOKIE)).startsWith("orbit_kakao_pending=;").contains("Max-Age=0");

        var linked = mvc.perform(post("/api/auth/oauth/kakao/pending/link").cookie(cookie)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issue(member).value()))
                .andReturn().getResponse();
        assertThat(linked.getStatus()).isEqualTo(200);
        assertThat(linked.getHeader(HttpHeaders.SET_COOKIE)).startsWith("orbit_kakao_pending=;");
        assertThat(kakaoOf(member)).isEqualTo("100");

        var cancelled = mvc.perform(delete("/api/auth/oauth/kakao/pending")).andReturn().getResponse();
        assertThat(cancelled.getStatus()).isEqualTo(200);
        assertThat(cancelled.getHeader(HttpHeaders.SET_COOKIE)).startsWith("orbit_kakao_pending=;");
    }

    // ── 내 정보의 연결 ────────────────────────────────────────

    @Test
    void 내_정보에서_연결해요() {
        long member = passwordMember("a@example.com");
        Link link = startLink(member);
        profile("100", "");

        assertThat(accounts.callback("code", link.state(), null, link.nonce())).isEqualTo("/me?kakao=connected");

        assertThat(kakaoOf(member)).isEqualTo("100");
        KakaoAccountService.Status status = accounts.status(member);
        assertThat(status.connected()).isTrue();
        assertThat(status.nickname()).isEqualTo("카카오닉");
        assertThat(status.connectedAt()).isNotNull();
    }

    @Test
    void 다른_브라우저_바뀐_버전_남의_카카오_두_번째_카카오는_연결하지_않아요() {
        long member = passwordMember("a@example.com");
        long owner = passwordMember("b@example.com");
        addKakao(owner, "900");
        profile("100", "");

        Link wrongBrowser = startLink(member);
        assertThat(accounts.callback("code", wrongBrowser.state(), null, "other"))
                .startsWith("/me?kakao=error&reason=");

        Link old = startLink(member);
        tokens.bumpVersion(member);
        assertThat(accounts.callback("code", old.state(), null, old.nonce())).startsWith("/me?kakao=error&reason=");

        Link taken = startLink(member);
        profile("900", "");
        assertThat(accounts.callback("code", taken.state(), null, taken.nonce()))
                .startsWith("/me?kakao=error&reason=");
        assertThat(kakaoOf(member)).isNull();

        Link second = startLink(owner);
        profile("100", "");
        assertThat(accounts.callback("code", second.state(), null, second.nonce()))
                .startsWith("/me?kakao=error&reason=");
        assertThat(kakaoOf(owner)).isEqualTo("900");
    }

    // ── 끊기 ─────────────────────────────────────────────────

    @Test
    void 카카오만_있는_회원은_끊지_못하고_비밀번호가_있으면_끊어요() {
        long kakaoOnly = socialMember("kakao_100@kakao.orbit.local");
        addKakao(kakaoOnly, "100");
        long withPassword = passwordMember("a@example.com");
        addKakao(withPassword, "200");

        assertInvalid(() -> accounts.disconnect(kakaoOnly), "다른 로그인 방법이 없어서");
        accounts.disconnect(withPassword);
        accounts.disconnect(withPassword); // 연결이 없어도 성공이에요

        assertThat(kakaoOf(kakaoOnly)).isEqualTo("100");
        assertThat(kakaoOf(withPassword)).isNull();
    }

    @Test
    void GitHub_만_있는_회원은_GitHub_을_끊지_못해요() {
        long member = socialMember("github_1@users.noreply.github.com");
        addGitHub(member);

        assertInvalid(() -> githubService.disconnect(member), "다른 로그인 방법이 없어서");
        assertThat(githubAccounts.find(member)).isPresent();
    }

    @Test
    void 둘_다_연결한_회원은_하나만_끊을_수_있어요() {
        long member = socialMember("kakao_100@kakao.orbit.local");
        addKakao(member, "100");
        addGitHub(member);

        githubService.disconnect(member);

        assertThat(githubAccounts.find(member)).isEmpty();
        assertInvalid(() -> accounts.disconnect(member), "다른 로그인 방법이 없어서");
    }

    @Test
    void 메일_인증을_못_쓰면_실제_이메일이어도_끊지_못해요() {
        long member = socialMember("a@example.com");
        addKakao(member, "100");
        doReturn(false).when(verification).ready();

        assertInvalid(() -> accounts.disconnect(member), "다른 로그인 방법이 없어서");

        doReturn(true).when(verification).ready();
        accounts.disconnect(member);
        assertThat(kakaoOf(member)).isNull();
    }
}

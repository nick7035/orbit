package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.auth.EmailVerificationService.Purpose;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.mail.OrbitMailer;
import com.orbit.github.GitHubClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 이메일 인증을 진짜 DB 로 확인해요. 환경 변수 ORBIT_TEST_DB 에 <b>지워도 되는 빈 DB</b> 주소를 넣었을 때만 돌아요
 * (예: jdbc:postgresql://localhost:5432/orbit_test, 계정 orbit/orbit). 공용 DB 주소는 절대 넣지 마세요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        // .env 보다 우선해요
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret"
})
class EmailVerificationDbTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmailVerificationService verification;
    @Autowired SocialLoginService social;
    @Autowired UserTokens jwt;
    @MockitoBean OrbitMailer mailer;
    @MockitoBean GitHubClient github;
    @MockitoSpyBean PasswordEncoder passwordEncoder;
    @Autowired TransactionTemplate tx;

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, String> codes = new ConcurrentHashMap<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc.update("delete from email_verifications");
        jdbc.update("delete from user_oauth_accounts");
        jdbc.update("delete from users");
        codes.clear();
        doAnswer(call -> codes.put(call.getArgument(0), call.getArgument(3)))
                .when(mailer).sendCode(anyString(), anyString(), anyString(), anyString());
    }

    // ── 코드 서비스 ───────────────────────────────────────────

    private String sendCode(String email) {
        verification.send(email, Purpose.SIGNUP, null);
        return codes.get(email);
    }

    private static String wrong(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    private void expect(ErrorCode expected, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private void check(String email, String code) {
        verification.check(email, Purpose.SIGNUP, null, code);
    }

    /** 60초 제한을 지나간 것처럼 */
    private void age(String interval) {
        jdbc.update("update email_verifications set created_at = created_at - cast(? as interval), "
                + "expires_at = expires_at - cast(? as interval)", interval, interval);
    }

    private int attempts(String email) {
        return jdbc.queryForObject("select max(attempts) from email_verifications where email = ?", Integer.class, email);
    }

    @Test
    void 만료_잠김_형식_재사용() {
        String code = sendCode("a@x.com");
        for (String bad : new String[] {null, "", "12345", "abcdef", "1234567"}) {
            expect(ErrorCode.EMAIL_CODE_FORMAT, () -> check("a@x.com", bad));
        }
        assertThat(attempts("a@x.com")).isZero();
        for (int i = 1; i <= 4; i++) {
            expect(ErrorCode.EMAIL_CODE_WRONG, () -> check("a@x.com", wrong(code)));
            assertThat(attempts("a@x.com")).isEqualTo(i);
        }
        expect(ErrorCode.EMAIL_CODE_LOCKED, () -> check("a@x.com", wrong(code)));
        expect(ErrorCode.EMAIL_CODE_LOCKED, () -> check("a@x.com", code));
        assertThat(attempts("a@x.com")).isEqualTo(5);

        String second = sendCodeAfterWait("a@x.com");
        check("a@x.com", " " + second.substring(0, 3) + " " + second.substring(3) + " ");
        expect(ErrorCode.EMAIL_CODE_EXPIRED, () -> check("a@x.com", second));

        String third = sendCodeAfterWait("a@x.com");
        age("11 minutes");
        expect(ErrorCode.EMAIL_CODE_EXPIRED, () -> check("a@x.com", third));
    }

    private String sendCodeAfterWait(String email) {
        age("61 seconds");
        return sendCode(email);
    }

    @Test
    void 다른_목적_이메일_회원의_코드는_안_통해요() {
        String code = sendCode("a@x.com");
        expect(ErrorCode.EMAIL_CODE_EXPIRED, () -> check("b@x.com", code));
        expect(ErrorCode.EMAIL_CODE_EXPIRED, () -> verification.check("a@x.com", Purpose.VERIFY, null, code));

        long owner = insertUser("v@x.com", "hash");
        long other = insertUser("o@x.com", "hash");
        verification.send("v@x.com", Purpose.VERIFY, owner);
        expect(ErrorCode.EMAIL_CODE_EXPIRED,
                () -> verification.check("v@x.com", Purpose.VERIFY, other, codes.get("v@x.com")));
        verification.check("v@x.com", Purpose.VERIFY, owner, codes.get("v@x.com"));
        assertThat(verification.isVerified(owner)).isTrue();
        assertThat(verification.isVerified(other)).isFalse();
    }

    @Test
    void 제한과_새_코드() {
        String first = sendCode("a@x.com");
        expect(ErrorCode.EMAIL_CODE_TOO_SOON, () -> verification.send("A@x.com ", Purpose.SIGNUP, null));
        String second = sendCodeAfterWait("a@x.com");
        if (!second.equals(first)) {
            expect(ErrorCode.EMAIL_CODE_WRONG, () -> check("a@x.com", first));
        }
        assertThat(jdbc.queryForObject("select count(*) from email_verifications where consumed_at is null",
                Integer.class)).isEqualTo(1);

        for (int i = 2; i < EmailVerificationService.DAILY_PER_EMAIL; i++) {
            sendCodeAfterWait("a@x.com");
        }
        age("61 seconds");
        expect(ErrorCode.EMAIL_CODE_LIMIT, () -> verification.send("a@x.com", Purpose.SIGNUP, null));

        jdbc.update("delete from email_verifications");
        jdbc.update("""
                insert into email_verifications (email, purpose, code_hash, expires_at)
                select 'bulk' || g || '@x.com', 'SIGNUP', 'x', now() from generate_series(1, ?) g
                """, EmailVerificationService.DAILY_TOTAL);
        expect(ErrorCode.EMAIL_CODE_LIMIT, () -> verification.send("new@x.com", Purpose.SIGNUP, null));

        age("8 days");
        sendCode("new@x.com");
        assertThat(jdbc.queryForObject("select count(*) from email_verifications", Integer.class)).isEqualTo(1);
    }

    private void failMail(String email) {
        doThrow(new BusinessException(ErrorCode.MAIL_SEND_FAILED))
                .when(mailer).sendCode(eq(email), anyString(), anyString(), anyString());
    }

    @Test
    void 메일을_못_보내면_그_코드만_버리고_제한에는_세요() {
        failMail("f@x.com");
        expect(ErrorCode.MAIL_SEND_FAILED, () -> verification.send("f@x.com", Purpose.SIGNUP, null));
        assertThat(jdbc.queryForObject("select count(*) from email_verifications where consumed_at is not null",
                Integer.class)).isEqualTo(1);
        // 실패 직후 다시 받기는 60초 제한
        expect(ErrorCode.EMAIL_CODE_TOO_SOON, () -> verification.send("f@x.com", Purpose.SIGNUP, null));
    }

    @Test
    void 다시_받기가_실패해도_먼저_받은_코드로_인증돼요() {
        String code = sendCode("a@x.com");
        failMail("a@x.com");
        age("61 seconds");
        expect(ErrorCode.MAIL_SEND_FAILED, () -> verification.send("a@x.com", Purpose.SIGNUP, null));
        check("a@x.com", code);
    }

    @Test
    void 트랜잭션_안에서_부르면_바로_실패해요() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> verification.send("a@x.com", Purpose.SIGNUP, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> check("a@x.com", "123456")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 대체_이메일에는_가입_코드를_보내지_않아요() throws Exception {
        for (String email : new String[] {"a@users.noreply.github.com", "A@Users.NoReply.GitHub.com", "k@kakao.orbit.local"}) {
            Reply reply = call(post("/api/auth/email-code"), null, Map.of("email", email));
            assertThat(reply.status()).isEqualTo(400);
            assertThat(reply.error()).isEqualTo("INVALID_INPUT");
        }
        assertThat(codes).isEmpty();
    }

    @Test
    void 내_이메일_인증도_5번_틀리면_잠기고_이미_인증했거나_대체_이메일이면_400() throws Exception {
        long id = insertUser("me@x.com", "hash");
        call(post("/api/users/me/email-code"), id, null);
        String code = codes.get("me@x.com");
        for (int i = 1; i <= 4; i++) {
            assertThat(call(post("/api/users/me/email-verify"), id, Map.of("code", wrong(code))).error())
                    .isEqualTo("EMAIL_CODE_WRONG");
        }
        assertThat(call(post("/api/users/me/email-verify"), id, Map.of("code", wrong(code))).error())
                .isEqualTo("EMAIL_CODE_LOCKED");
        assertThat(attempts("me@x.com")).isEqualTo(5);
        assertThat(call(post("/api/users/me/email-verify"), id, Map.of("code", code)).error())
                .isEqualTo("EMAIL_CODE_LOCKED");
        assertThat(verification.isVerified(id)).isFalse();

        jdbc.update("update users set email_verified_at = now() where id = ?", id);
        assertThat(call(post("/api/users/me/email-verify"), id, Map.of("code", code)).status()).isEqualTo(400);
        long placeholder = insertUser("kakao_9@kakao.orbit.local", null);
        assertThat(call(post("/api/users/me/email-verify"), placeholder, Map.of("code", "123456")).status())
                .isEqualTo(400);
    }

    @Test
    void 가입하는_사이_같은_이메일이_생기면_안내해요() throws Exception {
        call(post("/api/auth/email-code"), null, Map.of("email", "race@x.com"));
        // 중복 확인을 지난 뒤(비밀번호를 암호화할 때) 다른 가입이 끼어들어요
        doAnswer(invocation -> {
            insertUser("race@x.com", "hash");
            return invocation.callRealMethod();
        }).when(passwordEncoder).encode(any());

        Reply reply = signup("race@x.com", "Example74!", codes.get("race@x.com"));

        assertThat(reply.status()).isEqualTo(409);
        assertThat(reply.body().path("error").path("message").asString(""))
                .isEqualTo("이미 가입된 이메일이에요. 다른 이메일로 가입하거나 로그인해 주세요");
    }

    @Test
    void 동시에_확인하면_한_번만_성공하고_동시에_보내면_한_통만_가요() throws Exception {
        for (int round = 0; round < 10; round++) {
            String email = "c" + round + "@x.com";
            assertThat(successes(() -> verification.send(email, Purpose.SIGNUP, null))).isEqualTo(1);
            String code = codes.get(email);
            assertThat(successes(() -> check(email, code))).isEqualTo(1);
        }
    }

    private int successes(Runnable action) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    try {
                        action.run();
                        return true;
                    } catch (BusinessException e) {
                        return false;
                    }
                }));
            }
            go.countDown();
            int ok = 0;
            for (Future<Boolean> result : results) {
                ok += result.get() ? 1 : 0;
            }
            return ok;
        }
    }

    // ── 가입·내 정보 (HTTP) ───────────────────────────────────

    private record Reply(int status, JsonNode body) {
        String error() {
            return body.path("error").path("code").asString("");
        }
    }

    private Reply call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                       Long userId, Map<String, ?> content) throws Exception {
        if (userId != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(userId).value());
        }
        if (content != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(content));
        }
        var response = mvc.perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private Reply signup(String email, String password, String code) throws Exception {
        return call(post("/api/users/signup"), null,
                Map.of("email", email, "password", password, "name", "이름", "code", code));
    }

    private long insertUser(String email, String passwordHash) {
        return jdbc.queryForObject("insert into users (email, password_hash, name) values (?, ?, '이름') returning id",
                Long.class, email, passwordHash);
    }

    private Boolean verifiedByEmail(String email) {
        return jdbc.queryForObject("select email_verified_at is not null from users where email = ?", Boolean.class, email);
    }

    @Test
    void 가입_틀린_코드는_DB에_쌓여_잠기고_맞으면_인증된_회원이_돼요() throws Exception {
        assertThat(call(get("/api/auth/email-verification"), null, null).body().path("data").path("enabled").asBoolean())
                .isTrue();
        assertThat(call(post("/api/auth/email-code"), null, Map.of("email", "Lock@X.com")).status()).isEqualTo(200);
        String code = codes.get("lock@x.com");
        for (int i = 0; i < 5; i++) {
            assertThat(signup("lock@x.com", "Example74!", wrong(code)).status()).isEqualTo(400);
        }
        assertThat(attempts("lock@x.com")).isEqualTo(5);
        assertThat(signup("lock@x.com", "Example74!", code).error()).isEqualTo("EMAIL_CODE_LOCKED");

        age("61 seconds");
        call(post("/api/auth/email-code"), null, Map.of("email", "LOCK@x.com"));
        String fresh = codes.get("lock@x.com");
        assertThat(signup("lock@x.com", "short", fresh).error()).isEqualTo("INVALID_INPUT");
        assertThat(signup(" Lock@x.com".strip(), "Example74!", fresh).status()).isEqualTo(201);
        assertThat(verifiedByEmail("lock@x.com")).isTrue();
        assertThat(call(post("/api/auth/email-code"), null, Map.of("email", "lock@x.com")).error())
                .isEqualTo("EMAIL_DUPLICATED");
    }

    @Test
    void 코드_없이는_가입할_수_없어요() throws Exception {
        assertThat(call(post("/api/users/signup"), null,
                Map.of("email", "n@x.com", "password", "Example74!", "name", "이름")).error())
                .isEqualTo("EMAIL_CODE_FORMAT");
        assertThat(jdbc.queryForObject("select count(*) from users", Integer.class)).isZero();
    }

    @Test
    void 내_정보에서_인증하고_수정해도_표시가_남아요() throws Exception {
        long id = insertUser("old@x.com", "hash");
        assertThat(call(get("/api/users/me"), id, null).body().path("data").path("emailVerified").asBoolean(true)).isFalse();
        assertThat(call(post("/api/users/me/email-code"), id, null).status()).isEqualTo(200);
        assertThat(call(post("/api/users/me/email-verify"), id, Map.of("code", codes.get("old@x.com"))).status())
                .isEqualTo(200);
        assertThat(call(patch("/api/users/me"), id, Map.of("name", "새이름")).body()
                .path("data").path("emailVerified").asBoolean(false)).isTrue();
        assertThat(call(post("/api/users/me/email-code"), id, null).status()).isEqualTo(400);

        for (String placeholder : new String[] {"github_1@users.noreply.github.com", "kakao_1@kakao.orbit.local"}) {
            long p = insertUser(placeholder, null);
            assertThat(call(get("/api/users/me"), p, null).body().path("data").path("emailVerified").isNull()).isTrue();
            assertThat(call(post("/api/users/me/email-code"), p, null).status()).isEqualTo(400);
        }
    }

    @Test
    void 메일_설정이_없어도_health_는_UP() throws Exception {
        Reply health = call(get("/actuator/health"), null, null);
        assertThat(health.status()).isEqualTo(200);
        assertThat(health.body().path("status").asString("")).isEqualTo("UP");
    }

    // ── 소셜 로그인 연결 ─────────────────────────────────────

    /** 콜백이 돌려준 것을 글로 (돌아갈 주소가 들어 있어요) */
    private String githubLogin(long githubId, String email) {
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        when(github.authorizeUrl(any(), any(), state.capture(), any())).thenReturn("https://github.example/authorize");
        SocialLoginService.Start start = social.start(SocialLoginService.Provider.GITHUB, "http://localhost:5173", "/");
        when(github.exchangeCode(any(), any(), any(), any())).thenReturn(new String[] {"token", "repo"});
        when(github.profile("token"))
                .thenReturn(new GitHubClient.GitHubProfile(githubId, "octo" + githubId, "Octo", "", email));
        return String.valueOf(
                social.callback(SocialLoginService.Provider.GITHUB, "code", state.getValue(), null, start.nonce()));
    }

    private static boolean loggedIn(String result) {
        return result.contains("/login/oauth#");
    }

    private long owner(long githubId) {
        return jdbc.queryForObject("select user_id from user_oauth_accounts where provider_user_id = ?",
                Long.class, Long.toString(githubId));
    }

    @Test
    void 비밀번호_계정은_인증해야_연결되고_소셜_전용은_그대로_연결돼요() {
        long unverified = insertUser("u@x.com", "hash");
        var refused = githubLogin(1, "U@x.com");
        assertThat(loggedIn(refused)).isFalse();
        assertThat(refused).contains("/login?oauthError=");
        assertThat(jdbc.queryForObject("select count(*) from user_oauth_accounts", Integer.class)).isZero();

        jdbc.update("update users set email_verified_at = now() where id = ?", unverified);
        assertThat(loggedIn(githubLogin(1, "u@x.com"))).isTrue();
        assertThat(owner(1)).isEqualTo(unverified);

        // 이미 연결된 회원은 미인증이어도 그대로 들어와요
        jdbc.update("update users set email_verified_at = null where id = ?", unverified);
        assertThat(loggedIn(githubLogin(1, "u@x.com"))).isTrue();

        long socialOnly = insertUser("s@x.com", null);
        assertThat(loggedIn(githubLogin(2, "s@x.com"))).isTrue();
        assertThat(owner(2)).isEqualTo(socialOnly);

        assertThat(loggedIn(githubLogin(3, "fresh@x.com"))).isTrue();
        assertThat(verifiedByEmail("fresh@x.com")).isTrue();
        assertThat(loggedIn(githubLogin(4, ""))).isTrue();
        assertThat(verifiedByEmail("github_4@users.noreply.github.com")).isFalse();
    }

    @Test
    void 가입_메일은_300통에서_멈추고_비밀번호_찾기_몫은_남겨요() {
        jdbc.update("""
                insert into email_verifications (email, purpose, code_hash, expires_at)
                select 'x' || n || '@x.com', 'SIGNUP', 'x', now() from generate_series(1, 300) n""");
        expect(ErrorCode.EMAIL_CODE_LIMIT, () -> sendCode("late@x.com"));
        long id = jdbc.queryForObject("insert into users (email, name) values ('reset@x.com', '이름') returning id", Long.class);
        verification.send("reset@x.com", Purpose.RESET, id);
        assertThat(codes).containsKey("reset@x.com");
    }
}

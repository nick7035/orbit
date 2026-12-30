package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.orbit.common.auth.UserTokens;
import com.orbit.common.mail.OrbitMailer;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비밀번호 찾기·바꾸기와 출입증 끊기를 진짜 DB·웹소켓으로 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret"
})
class PasswordDbTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired SocialLoginService social;
    @Autowired GitHubAccountService githubAccounts;
    @Autowired EmailVerificationService verification;
    @Autowired SimpMessagingTemplate broker;
    @Value("${app.jwt.secret}") String secret;
    @Value("${local.server.port}") int port;
    @MockitoBean OrbitMailer mailer;
    @MockitoBean GitHubClient github;
    @MockitoSpyBean RealtimeRelay relay;

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, String> codes = new ConcurrentHashMap<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc.update("delete from email_verifications");
        doAnswer(call -> codes.put(call.getArgument(0), call.getArgument(3)))
                .when(mailer).sendCode(anyString(), anyString(), anyString(), anyString());
    }

    // ── 도우미 ───────────────────────────────────────────────

    private record Reply(int status, JsonNode body) {
        String error() {
            return body.path("error").path("code").asString("");
        }
    }

    private Reply call(MockHttpServletRequestBuilder request, String token, Map<String, ?> content) throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (content != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(content));
        }
        var response = mvc.perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private static synchronized String email() {
        return "p" + (++sequence) + "@x.com";
    }

    private long member(String email, String password, boolean verified) {
        String hash = password == null ? null
                : new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode(password);
        return jdbc.queryForObject("insert into users (email, password_hash, name, email_verified_at) "
                        + "values (?, ?, '이름', case when ? then now() end) returning id",
                Long.class, email, hash, verified);
    }

    private String token(long userId) {
        return tokens.issue(userId).value();
    }

    private int version(long userId) {
        return jdbc.queryForObject("select token_version from users where id = ?", Integer.class, userId);
    }

    private int me(String token) throws Exception {
        return call(get("/api/users/me"), token, null).status();
    }

    /** CurrentUser 를 쓰는 주소(채팅) */
    private int chat(String token) throws Exception {
        return call(get("/api/teams/999999/rooms"), token, null).status();
    }

    private Reply login(String email, String password) throws Exception {
        return call(post("/api/auth/login"), null, Map.of("email", email, "password", password));
    }

    private String resetCode(String email) throws Exception {
        jdbc.update("update email_verifications set created_at = created_at - interval '61 seconds'");
        assertThat(call(post("/api/auth/password-reset/code"), null, Map.of("email", email)).status()).isEqualTo(200);
        return codes.get(email);
    }

    private Reply reset(String email, String code, String password) throws Exception {
        return call(post("/api/auth/password-reset"), null,
                Map.of("email", email, "code", code, "newPassword", password));
    }

    private Reply change(String token, String current, String next) throws Exception {
        return call(patch("/api/users/me/password"), token, Map.of("currentPassword", current, "newPassword", next));
    }

    private String signed(String subject, Object ver) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        var builder = Jwts.builder();
        if (ver != null) {
            builder.claim("ver", ver);
        }
        return builder.subject(subject).expiration(Date.from(Instant.now().plusSeconds(600))).signWith(key).compact();
    }

    private static String wrong(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    // ── 출입증 ───────────────────────────────────────────────

    @Test
    void 버전이_올라가면_예전_출입증은_두_경로_모두_401() throws Exception {
        long id = member(email(), "Example74!", true);
        String legacy = signed(Long.toString(id), null);
        String old = token(id);
        assertThat(me(legacy)).isEqualTo(200);
        assertThat(me(old)).isEqualTo(200);
        assertThat(chat(old)).isNotEqualTo(401);

        int next = tokens.bumpVersion(id).orElseThrow();
        tokens.notifyRevoked(id, next);
        String fresh = token(id);

        for (String dead : new String[] {legacy, old}) {
            assertThat(me(dead)).isEqualTo(401);
            assertThat(chat(dead)).isEqualTo(401);
        }
        assertThat(me(fresh)).isEqualTo(200);
        assertThat(chat(fresh)).isNotEqualTo(401);
    }

    @Test
    void 기억보다_새_버전은_DB를_다시_읽고_예전_값은_덮지_못해요() throws Exception {
        long id = member(email(), "Example74!", true);
        String old = token(id);
        assertThat(me(old)).isEqualTo(200); // 0 을 기억해요

        jdbc.update("update users set token_version = 1 where id = ?", id); // 알림 없이
        assertThat(me(token(id))).isEqualTo(200);
        assertThat(me(old)).isEqualTo(401);

        tokens.notifyRevoked(id, 5); // 알림이 DB 조회보다 앞서 도착한 것처럼
        assertThat(me(token(id))).isEqualTo(401); // DB 는 아직 1 인데 5 를 덮지 않아요
        assertThat(me(signed(Long.toString(id), 5))).isEqualTo(200);
    }

    @Test
    void 없는_회원이나_이상한_버전은_401() throws Exception {
        long id = member(email(), "Example74!", true);
        assertThat(me(signed("987654321", 0))).isEqualTo(401);
        assertThat(me(signed("987654321", null))).isEqualTo(401);
        for (Object bad : new Object[] {"0", -1, 0.5}) {
            assertThat(me(signed(Long.toString(id), bad))).as("%s", bad).isEqualTo(401);
        }
    }

    // ── 내 정보에서 바꾸기 ───────────────────────────────────

    @Test
    void 바꾸면_새_출입증을_주고_알림_메일을_보내요() throws Exception {
        String email = email();
        long id = member(email, "Example74!", true);
        String old = token(id);
        assertThat(call(get("/api/users/me"), old, null).body().path("data").path("hasPassword").asBoolean()).isTrue();

        Reply reply = change(old, "Example74!", "orbit5678!");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body().path("data").path("sessionsRevoked").asBoolean()).isTrue();
        String fresh = reply.body().path("data").path("token").path("accessToken").asString();
        assertThat(me(fresh)).isEqualTo(200);
        assertThat(me(old)).isEqualTo(401);
        assertThat(login(email, "orbit5678!").status()).isEqualTo(200);
        verify(mailer, timeout(3000)).sendNotice(eq(email), contains("바뀌었어요"), contains("KST"));
        assertThat(jdbc.queryForObject("select count(*) from email_verifications", Integer.class)).isZero();

        for (int i = 1; i < PasswordService.MAX_CHANGES; i++) {
            assertThat(change(fresh, "wrong-pass", "orbit0000!").error()).isEqualTo("WRONG_PASSWORD");
        }
        assertThat(change(fresh, "orbit5678!", "orbit0000!").status()).isEqualTo(429);
    }

    @Test
    void 대체_이메일에는_알림을_안_보내요() throws Exception {
        String email = "kakao_" + email().replace("@x.com", "") + "@kakao.orbit.local";
        long id = member(email, "Example74!", false);
        assertThat(change(token(id), "Example74!", "orbit5678!").status()).isEqualTo(200);
        verify(mailer, after(500).never()).sendNotice(eq(email), anyString(), anyString());
    }

    @Test
    void 알림_메일과_서버_알림이_실패해도_바꾸기와_재설정은_성공해요() throws Exception {
        String email = email();
        long id = member(email, "Example74!", true);
        String old = token(id);
        String code = resetCode(email);
        doThrow(new IllegalStateException("smtp down")).when(mailer).sendNotice(anyString(), anyString(), anyString());
        doThrow(new IllegalStateException("relay down")).when(relay).toServers(eq("token-revoked"), anyMap());

        Reply changed = change(old, "Example74!", "orbit5678!");
        assertThat(changed.status()).isEqualTo(200);
        assertThat(me(old)).isEqualTo(401);
        String fresh = changed.body().path("data").path("token").path("accessToken").asString();

        assertThat(reset(email, code, "orbit9999!").status()).isEqualTo(200);
        assertThat(me(fresh)).isEqualTo(401);
        verify(relay, times(2)).toServers(eq("token-revoked"), anyMap());
        verify(mailer, timeout(3000).times(2)).sendNotice(eq(email), anyString(), anyString());
    }

    // ── 비밀번호 찾기 ────────────────────────────────────────

    @Test
    void 없는_이메일과_대체_이메일도_같은_응답이고_메일은_안_가요() throws Exception {
        String placeholder = "github_77@users.noreply.github.com";
        jdbc.update("delete from users where email = ?", placeholder);
        member(placeholder, null, false);
        codes.clear();
        for (String email : new String[] {"nobody@x.com", placeholder}) {
            Reply reply = call(post("/api/auth/password-reset/code"), null, Map.of("email", email));
            assertThat(reply.status()).isEqualTo(200);
            assertThat(reset(email, "abc", "orbit5678!").error()).isEqualTo("EMAIL_CODE_FORMAT");
            assertThat(reset(email, "123456", "orbit5678!").error()).isEqualTo("EMAIL_CODE_EXPIRED");
        }
        assertThat(codes).isEmpty();
        verify(mailer, never()).sendCode(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void 틀린_코드_5번이면_잠기고_맞으면_바뀌고_인증돼요() throws Exception {
        String email = email();
        long id = member(email, "Example74!", false);
        String old = token(id);

        String code = resetCode(email);
        for (int i = 0; i < 5; i++) {
            assertThat(reset(email, wrong(code), "orbit5678!").status()).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("select max(attempts) from email_verifications", Integer.class)).isEqualTo(5);
        assertThat(reset(email, code, "orbit5678!").error()).isEqualTo("EMAIL_CODE_LOCKED");

        String fresh = resetCode(email);
        assertThat(reset(email, fresh, "short").error()).isEqualTo("INVALID_INPUT");
        assertThat(reset(email, fresh, "가".repeat(25)).error()).isEqualTo("INVALID_INPUT"); // 75바이트
        for (int i = 0; i < 11; i++) {
            login(email, "wrong-pass");
        }
        assertThat(login(email, "Example74!").status()).isEqualTo(429);

        assertThat(reset(email.toUpperCase(), fresh, "orbit5678!").status()).isEqualTo(200);

        assertThat(version(id)).isEqualTo(1);
        assertThat(verification.isVerified(id)).isTrue();
        assertThat(me(old)).isEqualTo(401);
        assertThat(login(email, "orbit5678!").status()).isEqualTo(200); // 잠금도 풀려요
        verify(mailer, timeout(3000)).sendNotice(eq(email), anyString(), anyString());
    }

    @Test
    void 소셜로만_가입한_회원은_재설정하면_이메일_로그인이_생겨요() throws Exception {
        String email = email();
        long id = member(email, null, true);
        jdbc.update("insert into user_oauth_accounts (user_id, provider, provider_user_id, login) values (?, 'KAKAO', ?, 'k')",
                id, "k" + id);
        assertThat(call(get("/api/users/me"), token(id), null).body().path("data").path("hasPassword").asBoolean(true)).isFalse();

        assertThat(reset(email, resetCode(email), "orbit5678!").status()).isEqualTo(200);

        assertThat(login(email, "orbit5678!").status()).isEqualTo(200);
        // 인증된 계정이라 소셜 연결은 그대로
        assertThat(jdbc.queryForObject("select count(*) from user_oauth_accounts where user_id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void 다른_목적의_코드로는_재설정할_수_없어요() throws Exception {
        String email = email();
        long id = member(email, "Example74!", false);
        verification.send(email, EmailVerificationService.Purpose.VERIFY, id);
        assertThat(reset(email, codes.get(email), "orbit5678!").error()).isEqualTo("EMAIL_CODE_EXPIRED");
        verification.send(email, EmailVerificationService.Purpose.SIGNUP, null);
        assertThat(reset(email, codes.get(email), "orbit5678!").error()).isEqualTo("EMAIL_CODE_EXPIRED");
        assertThat(version(id)).isZero();
    }

    @Test
    void 같은_코드를_동시에_보내도_한_번만_성공해요() throws Exception {
        String email = email();
        long id = member(email, "Example74!", true);
        String code = resetCode(email);
        try (var pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return reset(email, code, "orbit5678!").status();
                }));
            }
            go.countDown();
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(200, 400);
        }
        assertThat(version(id)).isEqualTo(1);
    }

    // ── 선점당한 계정 되찾기 ─────────────────────────────────

    private void githubIs(long githubId, String email) {
        when(github.exchangeCode(any(), any(), any(), any())).thenReturn(new String[] {"gh-token", "repo"});
        when(github.profile("gh-token"))
                .thenReturn(new GitHubClient.GitHubProfile(githubId, "octo" + githubId, "Octo", "", email));
        when(github.user("gh-token")).thenReturn(new GitHubClient.GitHubUser(githubId, "octo" + githubId, ""));
    }

    private SocialLoginService.Callback githubLogin(long githubId, String email) {
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        when(github.authorizeUrl(any(), any(), state.capture(), any())).thenReturn("https://github.example/a");
        SocialLoginService.Start start = social.start(SocialLoginService.Provider.GITHUB, "http://localhost:5173", "/");
        githubIs(githubId, email);
        return social.callback(SocialLoginService.Provider.GITHUB, "code", state.getValue(), null, start.nonce());
    }

    @Test
    void 선점당한_계정을_재설정하면_남의_로그인과_연결이_모두_끊겨요() throws Exception {
        String email = email();
        long id = member(email, "attacker-pass", false);
        long attackerGithub = 900_000 + id;
        long ownerGithub = 800_000 + id;
        jdbc.update("insert into user_oauth_accounts (user_id, provider, provider_user_id, login) values (?, 'GITHUB', ?, 'evil')",
                id, Long.toString(attackerGithub));
        jdbc.update("insert into user_oauth_accounts (user_id, provider, provider_user_id, login) values (?, 'KAKAO', ?, 'evil')",
                id, "evil-kakao" + id);
        String attackerToken = token(id);
        SocialLoginService.Callback ticket = githubLogin(attackerGithub, "evil@x.com");
        assertThat(ticket.ticket()).isNotNull();
        ArgumentCaptor<String> connectState = ArgumentCaptor.forClass(String.class);
        when(github.authorizeUrl(any(), any(), connectState.capture())).thenReturn("https://github.example/c");
        GitHubAccountService.Start connect = githubAccounts.start(id, "http://localhost:5173", "/me");

        assertThat(reset(email, resetCode(email), "owner-pass1").status()).isEqualTo(200);

        assertThat(verification.isVerified(id)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from user_oauth_accounts where user_id = ?", Integer.class, id))
                .isZero();
        assertThat(me(attackerToken)).isEqualTo(401);
        assertThatThrownBy(() -> social.exchange(ticket.ticket())).hasMessageContaining("만료");
        githubIs(attackerGithub, "evil@x.com");
        assertThat(githubAccounts.callback("code", connectState.getValue(), null, connect.nonce()))
                .startsWith("/me?github=error");
        assertThat(jdbc.queryForObject("select count(*) from user_oauth_accounts where user_id = ?", Integer.class, id))
                .isZero();

        SocialLoginService.Callback again = githubLogin(attackerGithub, "evil" + id + "@x.com");
        assertThat(social.exchange(again.ticket()).user().id()).isNotEqualTo(id);
        SocialLoginService.Callback owner = githubLogin(ownerGithub, email);
        assertThat(social.exchange(owner.ticket()).user().id()).isEqualTo(id);
    }

    // ── 웹소켓 ───────────────────────────────────────────────

    private final BlockingQueue<String> stompErrors = new LinkedBlockingQueue<>();

    private StompSession connect(String token) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new StringMessageConverter());
        StompHeaders headers = new StompHeaders();
        headers.add("Authorization", "Bearer " + token);
        return client.connectAsync("ws://localhost:" + port + "/api/ws", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() {
                    @Override
                    public void handleFrame(StompHeaders frame, Object payload) {
                        stompErrors.add(String.valueOf(frame.getFirst("message"))); // ERROR 프레임
                    }
                }).get(5, TimeUnit.SECONDS);
    }

    private BlockingQueue<String> listen(StompSession session, String destination) {
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        session.subscribe(destination, new StompFrameHandler() {
            @Override
            public java.lang.reflect.Type getPayloadType(StompHeaders headers) {
                return String.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((String) payload);
            }
        });
        return received;
    }

    @Test
    void 웹소켓도_예전_출입증은_거절하고_바꾼_뒤에는_방송이_안_가요() throws Exception {
        long id = member(email(), "Example74!", true);
        String old = token(id);
        long team = call(post("/api/teams"), old, Map.of("name", "팀", "template", "DEV"))
                .body().path("data").path("team").path("id").asLong();
        assertThat(team).isPositive();
        StompSession session = connect(old);
        BlockingQueue<String> queue = listen(session, "/user/queue/notifications");
        BlockingQueue<String> topic = listen(session, "/topic/teams/" + team + "/cloud");
        Thread.sleep(800);

        broker.convertAndSendToUser(Long.toString(id), "/queue/notifications", "before-queue");
        broker.convertAndSend("/topic/teams/" + team + "/cloud", "before-topic");
        assertThat(queue.poll(3, TimeUnit.SECONDS)).isEqualTo("before-queue");
        assertThat(topic.poll(3, TimeUnit.SECONDS)).isEqualTo("before-topic");

        assertThat(change(old, "Example74!", "orbit5678!").status()).isEqualTo(200);
        broker.convertAndSendToUser(Long.toString(id), "/queue/notifications", "after-queue");
        broker.convertAndSend("/topic/teams/" + team + "/cloud", "after-topic");
        assertThat(queue.poll(1500, TimeUnit.MILLISECONDS)).isNull();
        assertThat(topic.poll(500, TimeUnit.MILLISECONDS)).isNull();

        assertThatThrownBy(() -> connect(old)).isInstanceOf(Exception.class);
        // 예전 연결이 열려 있어도 새 연결은 개인 알림과 팀 방송을 받아요
        assertThat(session.isConnected()).isTrue();
        StompSession fresh = connect(token(id));
        BlockingQueue<String> again = listen(fresh, "/user/queue/notifications");
        BlockingQueue<String> againTopic = listen(fresh, "/topic/teams/" + team + "/cloud");
        Thread.sleep(800);
        broker.convertAndSendToUser(Long.toString(id), "/queue/notifications", "new-session");
        broker.convertAndSend("/topic/teams/" + team + "/cloud", "new-topic");
        assertThat(again.poll(3, TimeUnit.SECONDS)).isEqualTo("new-session");
        assertThat(againTopic.poll(3, TimeUnit.SECONDS)).isEqualTo("new-topic");
        assertThat(queue.poll(500, TimeUnit.MILLISECONDS)).isNull();
        assertThat(topic.poll(500, TimeUnit.MILLISECONDS)).isNull();

        // 예전 연결에서 새로 구독하면 거절해요
        stompErrors.clear();
        listen(session, "/user/queue/notifications");
        assertThat(stompErrors.poll(3, TimeUnit.SECONDS)).isEqualTo("로그인이 필요해요.");
        try {
            session.disconnect();
        } catch (RuntimeException alreadyClosed) {
            // 거절한 서버가 먼저 끊었을 수 있어요
        }
        fresh.disconnect();
    }

    // ── 주소별 로그인 실패 제한 (진짜 Tomcat 으로 X-Forwarded-For 를 읽어요) ──

    private final HttpClient http = HttpClient.newHttpClient();

    private int realCall(String path, String forwardedFor, Map<String, ?> content) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(content)));
        if (forwardedFor != null) {
            request.header("X-Forwarded-For", forwardedFor);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private int realLogin(String forwardedFor, String email, String password) throws Exception {
        return realCall("/api/auth/login", forwardedFor, Map.of("email", email, "password", password));
    }

    @Test
    void 로그인_실패_제한은_주소별로_따로_세요() throws Exception {
        String email = email();
        long id = member(email, "Example74!", true);
        String a = "203.0.113.10";
        String b = "203.0.113.11";

        for (int i = 0; i < 10; i++) {
            assertThat(realLogin(a, email, "wrong-pass")).isEqualTo(401);
        }
        assertThat(realLogin(a, email, "wrong-pass")).isEqualTo(429);
        assertThat(realLogin(a, email, "Example74!")).isEqualTo(429);
        // 같은 이메일이어도 다른 주소는 막히지 않아요
        assertThat(realLogin(b, email, "wrong-pass")).isEqualTo(401);
        assertThat(realLogin(b, email, "Example74!")).isEqualTo(200);
        assertThat(version(id)).isZero();
    }

    @Test
    void 비밀번호_재설정_뒤_잠금은_그_주소만_풀려요() throws Exception {
        String email = email();
        member(email, "Example74!", true);
        String a = "203.0.113.20";
        String b = "203.0.113.21";
        for (String from : new String[] {a, b}) {
            for (int i = 0; i < 10; i++) {
                assertThat(realLogin(from, email, "wrong-pass")).isEqualTo(401);
            }
            assertThat(realLogin(from, email, "Example74!")).isEqualTo(429);
        }

        String code = resetCode(email);
        assertThat(realCall("/api/auth/password-reset", a,
                Map.of("email", email, "code", code, "newPassword", "orbit5678!"))).isEqualTo(200);

        assertThat(realLogin(a, email, "orbit5678!")).isEqualTo(200); // 재설정한 주소는 풀려요
        assertThat(realLogin(b, email, "orbit5678!")).isEqualTo(429); // 다른 주소는 그대로예요
    }

    @Test
    void 바꾸거나_다시_설정할_때_고르면_소셜_연결도_끊어요() throws Exception {
        String email = email();
        long id = member(email, "Example74!", true);
        String links = "select count(*) from user_oauth_accounts where user_id = ?";
        String link = "insert into user_oauth_accounts (user_id, provider, provider_user_id, login) values (?, 'KAKAO', ?, 'k')";
        jdbc.update(link, id, "u" + id);

        // 안 고르면 그대로예요
        assertThat(change(token(id), "Example74!", "orbit5678!").status()).isEqualTo(200);
        assertThat(jdbc.queryForObject(links, Integer.class, id)).isOne();

        assertThat(call(patch("/api/users/me/password"), token(id), Map.of("currentPassword", "orbit5678!",
                "newPassword", "Example74!", "unlinkSocial", true)).status()).isEqualTo(200);
        assertThat(jdbc.queryForObject(links, Integer.class, id)).isZero();

        jdbc.update(link, id, "u" + id);
        assertThat(reset(email, resetCode(email), "orbit5678!").status()).isEqualTo(200);
        assertThat(jdbc.queryForObject(links, Integer.class, id)).isOne();
        assertThat(call(post("/api/auth/password-reset"), null, Map.of("email", email, "code", resetCode(email),
                "newPassword", "orbit9999!", "unlinkSocial", true)).status()).isEqualTo(200);
        assertThat(jdbc.queryForObject(links, Integer.class, id)).isZero();
    }
}

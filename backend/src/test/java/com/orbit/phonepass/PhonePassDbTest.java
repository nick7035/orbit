package com.orbit.phonepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.orbit.chat.ws.SessionExpiry;
import com.orbit.chat.ws.StompAuthInterceptor;
import com.orbit.common.TableCheck;
import com.orbit.common.auth.JwtProvider;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.mail.OrbitMailer;
import com.orbit.common.realtime.LiveSessions;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 등록한 휴대폰 (ORBIT_TEST_DB 가 있을 때만 돌아요) */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.ai.stt.worker=false", "orbit.ai.minutes.worker=false", "orbit.meeting.presence.worker=false",
        "orbit.realtime.relay=false", "orbit.phone-pass.enabled=true"
})
class PhonePassDbTest {

    private static final String PHONE = "Mozilla/5.0 (Linux; Android 14; SM-S921N) Chrome/130 Mobile";
    private static final String PASSWORD = "Example74!";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired JwtProvider jwt;
    @Autowired PasswordEncoder encoder;
    @Autowired TransactionTemplate tx;
    @Autowired PhonePassRepository repo;
    @Autowired PhonePassService service;
    @Autowired LiveSessions live;
    @Autowired SessionExpiry expiry;
    @Autowired StompAuthInterceptor auth;
    @Value("${app.jwt.secret}") String secret;
    @Value("${local.server.port}") int port;
    @MockitoBean OrbitMailer mailer;

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, String> codes = new ConcurrentHashMap<>();
    private MockMvc mvc;
    private long me;
    private String email;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        doAnswer(call -> codes.put(call.getArgument(0), call.getArgument(3)))
                .when(mailer).sendCode(anyString(), anyString(), anyString(), anyString());
        email = UUID.randomUUID() + "@x.com";
        me = user(email);
    }

    // ── 도우미 ───────────────────────────────────────────────

    private record Reply(int status, JsonNode body, String setCookie) {
        String error() {
            return body.path("error").path("code").asString("");
        }

        JsonNode data() {
            return body.path("data");
        }

        String cookie() {
            return setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
        }
    }

    private long user(String address) {
        return jdbc.queryForObject("""
                insert into users (email, password_hash, name, email_verified_at)
                values (?, ?, '이름', now()) returning id""", Long.class, address, encoder.encode(PASSWORD));
    }

    private long other() {
        return user(UUID.randomUUID() + "@x.com");
    }

    private String token(long userId) {
        return tokens.issue(userId).value();
    }

    private UserTokens.Session session(long userId) {
        return tokens.verify(token(userId)).orElseThrow();
    }

    private Reply call(MockHttpServletRequestBuilder request, String token, String gate, String cookie,
                       Map<String, ?> content) throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (gate != null) {
            request.header("X-Orbit-Gate", gate);
        }
        if (cookie != null) {
            request.cookie(new Cookie(PhonePassService.COOKIE, cookie));
        }
        request.header(HttpHeaders.USER_AGENT, PHONE);
        if (content != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(content));
        }
        var response = mvc.perform(request).andReturn().getResponse();
        byte[] bytes = response.getContentAsByteArray();
        return new Reply(response.getStatus(), bytes.length == 0 ? json.createObjectNode() : json.readTree(bytes),
                response.getHeader(HttpHeaders.SET_COOKIE));
    }

    private Reply register(long userId, String gate, String cookie) throws Exception {
        return call(post("/api/phone-pass"), token(userId), gate, cookie, Map.of("name", "SM-S921N"));
    }

    private String registered(long userId) throws Exception {
        Reply reply = register(userId, "inside", null);
        assertThat(reply.status()).isEqualTo(200);
        return reply.cookie();
    }

    private int check(String cookie) throws Exception {
        return call(get("/api/phone-pass/check"), null, null, cookie, null).status();
    }

    private int count(long userId) {
        return jdbc.queryForObject("select count(*) from phone_passes where user_id = ?", Integer.class, userId);
    }

    private String hash(String cookie) {
        return service.hash(cookie).orElseThrow();
    }

    private void expire(String cookie) {
        jdbc.update("update phone_passes set expires_at = now() - interval '1 second' where token_hash = ?", hash(cookie));
    }

    private long days(String cookie) {
        return jdbc.queryForObject("""
                select round(extract(epoch from expires_at - now()) / 86400) from phone_passes where token_hash = ?""",
                Long.class, hash(cookie));
    }

    private PhonePassService disabled() {
        return new PhonePassService(repo, tokens, false, secret);
    }

    private Reply change(long userId, String cookie, String next) throws Exception {
        return call(patch("/api/users/me/password"), token(userId), null, cookie,
                Map.of("currentPassword", PASSWORD, "newPassword", next));
    }

    private void reset(String address) throws Exception {
        assertThat(call(post("/api/auth/password-reset/code"), null, null, null, Map.of("email", address)).status())
                .isEqualTo(200);
        assertThat(call(post("/api/auth/password-reset"), null, null, null,
                Map.of("email", address, "code", codes.get(address), "newPassword", "orbit9999!")).status())
                .isEqualTo(200);
    }

    private void leave(long userId) throws Exception {
        assertThat(call(post("/api/users/me/leave"), token(userId), null, null,
                Map.of("reason", "RARELY_USED", "password", PASSWORD)).status()).isEqualTo(200);
    }

    // ── 문 ───────────────────────────────────────────────

    @Test
    void 등록하면_쿠키를_주고_확인을_통과해요() throws Exception {
        Reply reply = register(me, "inside", null);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.cookie()).matches("[A-Za-z0-9_-]{64}");
        assertThat(reply.setCookie()).startsWith("__Host-orbit-phone=")
                .contains("Path=/", "Max-Age=2592000", "Secure", "HttpOnly", "SameSite=Lax").doesNotContain("Domain");
        Reply list = call(get("/api/phone-pass"), token(me), "inside", reply.cookie(), null);
        assertThat(list.data().path("current").path("state").asString()).isEqualTo("mine");
        assertThat(list.data().path("phones").size()).isEqualTo(1);
        assertThat(list.data().path("phones").get(0).path("name").asString()).isEqualTo("SM-S921N");
        assertThat(list.data().path("phones").get(0).path("current").asBoolean()).isTrue();
        assertThat(check(reply.cookie())).isEqualTo(204);
        // 원문은 저장하지 않아요
        assertThat(jdbc.queryForObject("select token_hash from phone_passes where user_id = ?", String.class, me))
                .isNotEqualTo(reply.cookie()).isEqualTo(hash(reply.cookie()));
        assertThat(days(reply.cookie())).isEqualTo(30);
    }

    @Test
    void 지어낸_값과_풀린_등록은_막혀요() throws Exception {
        String cookie = registered(me);
        char last = cookie.charAt(63);
        String forged = cookie.substring(0, 63) + (last == 'A' ? 'B' : 'A');

        assertThat(check(null)).isEqualTo(403);
        assertThat(check("%zz")).isEqualTo(403);
        assertThat(check("a".repeat(64))).isEqualTo(403);
        assertThat(check(forged)).isEqualTo(403);
        assertThat(check(service.issue())).isEqualTo(403); // 서명은 맞지만 등록이 없어요
        assertThat(disabled().check(cookie)).isFalse();
        expire(cookie);
        assertThat(check(cookie)).isEqualTo(403);

        String second = registered(me);
        long id = jdbc.queryForObject("select id from phone_passes where token_hash = ?", Long.class, hash(second));
        assertThat(call(delete("/api/phone-pass/" + id), token(me), null, null, null).status()).isEqualTo(200);
        assertThat(check(second)).isEqualTo(403);
    }

    @Test
    void 지어낸_값과_꺼진_스위치는_DB_를_읽지_않아요() {
        JdbcTemplate fake = mock(JdbcTemplate.class);
        @SuppressWarnings("unchecked")
        var fresh = new UserTokens(jwt, fake, mock(ObjectProvider.class));
        var untouched = new PhonePassRepository(fake, fresh, Clock.systemUTC());

        assertThat(new PhonePassService(untouched, fresh, true, secret).check("a".repeat(64))).isFalse();
        assertThat(new PhonePassService(untouched, fresh, false, secret).check(service.issue())).isFalse();
        verifyNoInteractions(fake);
    }

    @Test
    void 로그인_버전_칸이_없으면_막혀요() throws Exception {
        String cookie = registered(me);
        UserTokens old = mock(UserTokens.class);
        var without = new PhonePassService(new PhonePassRepository(jdbc, old, Clock.systemUTC()), old, true, secret);

        assertThat(without.check(cookie)).isFalse();
        assertThatThrownBy(() -> without.status(me, "inside", cookie)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void 스위치가_꺼지면_등록을_거절하고_나머지는_gate_가_비어요() throws Exception {
        String cookie = registered(me);
        PhonePassService off = disabled();

        assertThatThrownBy(() -> off.register(session(me), "inside", PHONE, null, "이름"))
                .isInstanceOf(BusinessException.class);
        assertThat(off.status(me, "inside", cookie).gate()).isNull();
        assertThat(off.status(me, "inside", cookie).phones()).isEmpty();
        assertThat(off.seen(me, "inside", cookie).seen().gate()).isNull();
        assertThat(off.seen(me, "inside", cookie).extended()).isFalse();
        assertThat(off.live(List.of(hash(cookie)))).isEmpty();
    }

    // ── 등록 ───────────────────────────────────────────────

    @Test
    void 와이파이의_안드로이드만_등록해요() throws Exception {
        for (String gate : new String[] {null, "pass", "Inside", "inside, pass"}) {
            Reply reply = register(me, gate, null);
            assertThat(reply.error()).isEqualTo("PHONE_PASS_WIFI_ONLY");
            assertThat(reply.setCookie()).isNull();
        }
        assertThatThrownBy(() -> service.register(session(me), "inside", "Mozilla/5.0 (Windows NT 10.0)", null, "PC"))
                .isInstanceOf(BusinessException.class);
        assertThat(call(post("/api/phone-pass"), null, "inside", null, Map.of("name", "x")).status()).isEqualTo(401);
        assertThat(count(me)).isZero();
    }

    @Test
    void 이름은_다듬고_40자까지만_받아요() {
        service.register(session(me), "inside", PHONE, null, "  " + "가".repeat(39) + "😀나\u0000 ");
        service.register(session(me), "inside", PHONE, null, " \n\t ");
        service.register(session(me), "inside", PHONE, null, null);

        assertThat(jdbc.queryForList("select name from phone_passes where user_id = ? order by id", String.class, me))
                .containsExactly("가".repeat(39) + "😀", "안드로이드 휴대폰", "안드로이드 휴대폰");
    }

    @Test
    void 네_대째는_거절하고_그중_한_대는_다시_등록돼요() throws Exception {
        String first = registered(me);
        registered(me);
        registered(me);

        Reply full = register(me, "inside", null);
        assertThat(full.status()).isEqualTo(409);
        assertThat(full.error()).isEqualTo("PHONE_PASS_FULL");
        assertThat(full.setCookie()).isNull();

        Reply again = register(me, "inside", first);
        assertThat(again.status()).isEqualTo(200);
        assertThat(count(me)).isEqualTo(3);
        assertThat(check(first)).isEqualTo(403);
        assertThat(check(again.cookie())).isEqualTo(204);
    }

    @Test
    void 다른_계정으로_등록하다_거절되면_원래_등록이_남아요() throws Exception {
        long owner = other();
        String cookie = registered(owner);
        registered(me);
        registered(me);
        registered(me);

        assertThat(register(me, "inside", cookie).error()).isEqualTo("PHONE_PASS_FULL");
        assertThat(check(cookie)).isEqualTo(204);
        assertThat(count(owner)).isEqualTo(1);
    }

    @Test
    void 비밀번호를_바꿔_풀린_세_대가_있어도_새로_등록돼요() throws Exception {
        registered(me);
        registered(me);
        registered(me);
        assertThat(change(me, null, "orbit5678!").status()).isEqualTo(200);

        registered(me);
        assertThat(count(me)).isEqualTo(1);
    }

    @Test
    void 동시에_네_번_눌러도_세_대예요() throws Exception {
        var session = session(me);
        var start = new CountDownLatch(1);
        List<CompletableFuture<Object>> all = new ArrayList<>();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            for (int i = 0; i < 4; i++) {
                all.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        start.await();
                        return service.register(session, "inside", PHONE, null, "이름");
                    } catch (BusinessException e) {
                        return e.getErrorCode();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }, pool));
            }
            start.countDown();
            List<Object> results = all.stream().map(f -> f.orTimeout(10, TimeUnit.SECONDS).join()).toList();
            assertThat(results).filteredOn(r -> r == ErrorCode.PHONE_PASS_FULL).hasSize(1);
            assertThat(count(me)).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 회원_행을_기다리는_사이_비밀번호가_바뀌면_등록하지_않아요() {
        var session = session(me);
        // 공용 작업자(commonPool)는 코어가 2개인 CI 에서 하나뿐이라, 기다리는 등록과 지켜보는 조회가 서로 막아 멈춰요
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<Object> waiting = tx.execute(status -> {
                tokens.lockVersion(me);
                tokens.bumpVersion(me);
                var other = CompletableFuture.<Object>supplyAsync(() -> {
                    try {
                        return service.register(session, "inside", PHONE, null, "이름");
                    } catch (BusinessException e) {
                        return e.getErrorCode();
                    }
                }, pool);
                // 등록이 정말로 잠금에서 기다리는 것을 본 뒤에 commit 해요.
                // pg_stat_activity 는 트랜잭션 안에서 처음 본 값이 남아서 다른 연결로 봐요
                await(() -> CompletableFuture.supplyAsync(() -> jdbc.queryForObject("""
                        select count(*) from pg_stat_activity
                         where datname = current_database() and wait_event_type = 'Lock' and query like '%token_version%users%for update%'""",
                        Integer.class), pool).join() > 0);
                assertThat(other).isNotDone();
                return other;
            });

            assertThat(waiting.orTimeout(10, TimeUnit.SECONDS).join()).isEqualTo(ErrorCode.UNAUTHORIZED);
            assertThat(count(me)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 등록과_seen_은_1분에_스무_번까지예요() throws Exception {
        String token = token(me);
        for (int i = 0; i < 20; i++) {
            assertThat(call(post("/api/phone-pass/seen"), token, "inside", null, null).status()).isEqualTo(200);
        }
        assertThat(call(post("/api/phone-pass/seen"), token, "inside", null, null).status()).isEqualTo(429);
        assertThat(register(me, "inside", null).status()).isEqualTo(429);
    }

    // ── 비밀번호 · 탈퇴 ───────────────────────────────────────────

    @Test
    void 비밀번호를_바꾼_휴대폰만_남아요() throws Exception {
        String here = registered(me);
        String there = registered(me);

        assertThat(change(me, here, "orbit5678!").status()).isEqualTo(200);

        assertThat(check(here)).isEqualTo(204);
        assertThat(check(there)).isEqualTo(403);
        assertThat(change(other(), "%zz", "orbit5678!").status()).isEqualTo(200);
    }

    @Test
    void 이미_풀린_쿠키나_다른_계정_쿠키로_바꿔도_되살아나지_않아요() throws Exception {
        String stale = registered(me);
        jdbc.update("update users set token_version = token_version + 1 where id = ?", me);
        tokens.notifyRevoked(me, tokens.currentVersion(me));
        assertThat(change(me, stale, "orbit5678!").status()).isEqualTo(200);
        assertThat(check(stale)).isEqualTo(403);

        long second = other();
        String expired = registered(second);
        expire(expired);
        assertThat(change(second, expired, "orbit5678!").status()).isEqualTo(200);
        assertThat(check(expired)).isEqualTo(403);

        long owner = other();
        long guest = other();
        String theirs = registered(owner);
        assertThat(change(guest, theirs, "orbit5678!").status()).isEqualTo(200);
        assertThat(check(theirs)).isEqualTo(204);
        assertThat(jdbc.queryForObject("select token_version from phone_passes where user_id = ?", Integer.class, owner))
                .isEqualTo(tokens.currentVersion(owner));
    }

    @Test
    void 메일로_다시_만들면_모두_풀리고_탈퇴하면_지워요() throws Exception {
        String cookie = registered(me);
        reset(email);
        assertThat(check(cookie)).isEqualTo(403);

        long leaving = other();
        String theirs = registered(leaving);
        leave(leaving);
        assertThat(check(theirs)).isEqualTo(403);
        assertThat(count(leaving)).isZero();
    }

    @Test
    void 표가_없어도_바꾸기_재설정_탈퇴가_돼요() throws Exception {
        String cookie = registered(other());
        PhonePassRepository target = AopTestUtils.getTargetObject(repo);
        Object ready = ReflectionTestUtils.getField(target, "table");
        jdbc.execute("alter table orbit.phone_passes rename to phone_passes_off");
        try {
            ReflectionTestUtils.setField(target, "table", new TableCheck("phone_passes", "휴대폰 등록",
                    () -> TableCheck.exists(jdbc, "orbit.phone_passes"), Clock.systemUTC()));
            assertThat(check(cookie)).isEqualTo(403);
            assertThat(change(me, cookie, "orbit5678!").status()).isEqualTo(200);
            reset(email);
            leave(other());
        } finally {
            jdbc.execute("alter table orbit.phone_passes_off rename to phone_passes");
            ReflectionTestUtils.setField(target, "table", ready);
        }
        assertThat(check(cookie)).isEqualTo(204);
    }

    // ── seen · 끊기 ───────────────────────────────────────────

    @Test
    void seen_은_와이파이에서만_기한을_늘리고_쿠키를_다시_줘요() throws Exception {
        String cookie = registered(me);
        jdbc.update("""
                update phone_passes set expires_at = now() + interval '3 days',
                       last_seen_at = now() - interval '1 day' where token_hash = ?""", hash(cookie));

        Reply outside = call(post("/api/phone-pass/seen"), token(me), "pass", cookie, null);
        assertThat(outside.data().path("gate").asString()).isEqualTo("pass");
        assertThat(outside.data().path("current").path("state").asString()).isEqualTo("mine");
        assertThat(outside.setCookie()).isNull();
        assertThat(days(cookie)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select last_seen_at > now() - interval '1 minute' from phone_passes"
                + " where token_hash = ?", Boolean.class, hash(cookie))).isTrue();

        Reply inside = call(post("/api/phone-pass/seen"), token(me), "inside", cookie, null);
        assertThat(inside.cookie()).isEqualTo(cookie);
        assertThat(inside.setCookie()).contains("Max-Age=2592000");
        assertThat(days(cookie)).isEqualTo(30);
    }

    @Test
    void 남의_등록은_늘리지_못하고_내용도_안_보여요() throws Exception {
        long owner = other();
        String cookie = registered(owner);
        jdbc.update("update phone_passes set expires_at = now() + interval '3 days' where token_hash = ?", hash(cookie));

        Reply seen = call(post("/api/phone-pass/seen"), token(me), "inside", cookie, null);
        Reply list = call(get("/api/phone-pass"), token(me), "inside", cookie, null);

        assertThat(seen.setCookie()).isNull();
        assertThat(days(cookie)).isEqualTo(3);
        assertThat(seen.data().path("current").path("state").asString()).isEqualTo("other");
        assertThat(list.data().path("current").path("state").asString()).isEqualTo("other");
        assertThat(list.data().path("current").path("expiresAt").isNull()).isTrue();
        assertThat(list.data().path("phones").size()).isZero();
    }

    @Test
    void 남의_번호로는_안_끊기고_이_휴대폰은_누구_것이든_끊어요() throws Exception {
        long owner = other();
        String cookie = registered(owner);
        long id = jdbc.queryForObject("select id from phone_passes where user_id = ?", Long.class, owner);

        assertThat(call(delete("/api/phone-pass/" + id), token(me), null, null, null).status()).isEqualTo(200);
        assertThat(check(cookie)).isEqualTo(204);

        Reply current = call(delete("/api/phone-pass/current"), token(me), "pass", cookie, null);
        assertThat(current.status()).isEqualTo(200);
        assertThat(current.setCookie()).contains("__Host-orbit-phone=;", "Max-Age=0", "Secure");
        assertThat(check(cookie)).isEqualTo(403);
        assertThat(call(delete("/api/phone-pass/current"), null, null, cookie, null).status()).isEqualTo(401);
    }

    // ── 실시간 연결 ───────────────────────────────────────────

    private WebSocketSession connect(String gate, String cookie) throws Exception {
        var headers = new WebSocketHttpHeaders();
        if (gate != null) {
            headers.add("X-Orbit-Gate", gate);
        }
        if (cookie != null) {
            headers.add(HttpHeaders.COOKIE, PhonePassService.COOKIE + "=" + cookie);
        }
        return new StandardWebSocketClient().execute(new TextWebSocketHandler(), headers,
                URI.create("ws://localhost:" + port + "/api/ws")).get(5, TimeUnit.SECONDS);
    }

    private static void await(BooleanSupplier done) {
        long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!done.getAsBoolean()) {
            assertThat(System.nanoTime()).isLessThan(end);
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Test
    void 끊은_휴대폰의_연결만_끊어요() throws Exception {
        String kept = registered(me);
        String cut = registered(me);
        try (var keptSocket = connect("pass", kept);
             var cutSocket = connect("pass", cut);
             var wifi = connect("inside", cut)) {
            await(() -> live.passes().values().containsAll(List.of(hash(kept), hash(cut))));
            assertThat(live.passes()).hasSize(2); // 와이파이 연결은 적지 않아요
            // DB 를 못 읽으면 끊지 않아요
            PhonePassService broken = mock(PhonePassService.class);
            when(broken.live(any())).thenThrow(new IllegalStateException("DB"));
            var unreadable = new SessionExpiry(auth, live, broken);
            ReflectionTestUtils.invokeMethod(unreadable, "sweep");
            ReflectionTestUtils.invokeMethod(unreadable, "shutdown");
            assertThat(live.passes()).hasSize(2);

            jdbc.update("delete from phone_passes where token_hash = ?", hash(cut));

            ReflectionTestUtils.invokeMethod(expiry, "sweep");

            await(() -> !cutSocket.isOpen());
            assertThat(keptSocket.isOpen()).isTrue();
            assertThat(wifi.isOpen()).isTrue();

            // 기능을 끄면 휴대폰으로 들어온 연결은 모두 끊어요
            var off = new SessionExpiry(auth, live, disabled());
            ReflectionTestUtils.invokeMethod(off, "sweep");
            ReflectionTestUtils.invokeMethod(off, "shutdown");
            await(() -> !keptSocket.isOpen());
            assertThat(wifi.isOpen()).isTrue();
        }
    }
}

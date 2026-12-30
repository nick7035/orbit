package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.TeamLookup;
import com.orbit.common.auth.UserTokens;
import com.orbit.user.leave.AccountLeaveDtos;
import com.orbit.user.leave.AccountLeaveService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 커뮤니티 알림(V98)과 거절된 설정을 받은 팀에 알리기를 진짜 DB 로 확인해요. 설계: docs/커뮤니티-알림-설계.md 7장
 * ORBIT_TEST_DB 가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false",
        "orbit.community.anon-per-minute=0", "orbit.community.admin-emails= , Community-Admin@X.com "
})
class CommunityNotificationDbTest {

    private static final String BASE = "/api/community";
    private static final String NOTES = BASE + "/me/notifications";
    private static final String ADMIN_EMAIL = "community-admin@x.com";
    private static final String PASSWORD = "notify-test-1";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired TransactionTemplate tx;
    @Autowired CommunityNotificationService notifications;
    @Autowired AccountLeaveService leaveService;
    @Autowired PasswordEncoder encoder;
    @MockitoSpyBean StorageService storage;
    @MockitoSpyBean TeamLookup teamLookup;
    @MockitoSpyBean CommunityNotificationRepository notificationRepository;
    @MockitoSpyBean ContestRepository contestRepository;
    @MockitoSpyBean FollowRepository follows;
    @Autowired DataSource dataSource;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000) + 9_000_000;

    private record User(long id, String token, String nickname, String email, String name) {
    }

    private record Reply(int status, JsonNode body, String text) {
        JsonNode data() {
            return body.path("data");
        }
    }

    private User author;
    private User other;
    private User third;
    private User admin;

    @BeforeEach
    void setUp() throws Exception {
        reset(storage, teamLookup, notificationRepository, contestRepository, follows);
        author = member();
        other = member();
        third = member();
        admin = admin();
    }

    // ------------------------------------------------------------ 도우미

    private User member() throws Exception {
        int n = ++sequence;
        String email = "nt-mail-" + n + "@x.com";
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, email, "실명" + n, "오빗" + n);
        User user = new User(id, tokens.issue(id).value(), "n" + n, email, "실명" + n);
        ok(sendJson(put(BASE + "/me"), Map.of("nickname", user.nickname()), user));
        return user;
    }

    private User admin() throws Exception {
        List<Long> ids = jdbc.queryForList("select id from users where email = ?", Long.class, ADMIN_EMAIL);
        long id = ids.isEmpty()
                ? jdbc.queryForObject("insert into users (email, name, nickname) values (?, '운영자실명', '운영자별명') "
                        + "returning id", Long.class, ADMIN_EMAIL)
                : ids.getFirst();
        User user = new User(id, tokens.issue(id).value(), "adminnick", ADMIN_EMAIL, "운영자실명");
        if (count("select count(*) from community.community_profiles where user_id = ?", id) == 0) {
            ok(sendJson(put(BASE + "/me"), Map.of("nickname", "adminnick"), user));
        }
        return user;
    }

    private Reply send(AbstractMockHttpServletRequestBuilder<?> request, User user) throws Exception {
        if (user != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.token());
        }
        MockHttpServletResponse response = MockMvcBuilders.webAppContextSetup(context).build().perform(request)
                .andReturn().getResponse();
        String text = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        JsonNode body = response.getContentType() != null && response.getContentType().contains("json")
                ? json.readTree(text) : null;
        return new Reply(response.getStatus(), body, text);
    }

    private Reply sendJson(AbstractMockHttpServletRequestBuilder<?> request, Object body, User user) throws Exception {
        return send(request.contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8)), user);
    }

    private static Reply ok(Reply reply) {
        assertThat(reply.status()).as(reply.text()).isBetween(200, 204);
        return reply;
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private static Map<String, Object> setup(String kind, String name, String content, String url) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("kind", kind);
        s.put("name", name);
        s.put("content", content);
        s.put("url", url);
        return s;
    }

    private static Map<String, Object> form(String title, List<Map<String, Object>> setups) {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", title);
        form.put("category", "APP");
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("workflow", "1. 만들기");
        form.put("prompts", List.of(Map.of("body", "만들어 줘")));
        form.put("setups", setups);
        return form;
    }

    @SafeVarargs
    private long recipe(User user, Map<String, Object>... setups) throws Exception {
        return ok(sendJson(post(BASE + "/recipes"), form("점심 뽑기", List.of(setups)), user)).data().path("id").asLong();
    }

    private long comment(long recipeId, Long parentId, String body, User user) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("body", body);
        form.put("parentId", parentId);
        return ok(sendJson(post(BASE + "/recipes/" + recipeId + "/comments"), form, user)).data().path("id").asLong();
    }

    private JsonNode items(User user) throws Exception {
        return ok(send(get(NOTES), user)).data().path("items");
    }

    private List<String> kinds(User user) throws Exception {
        List<String> out = new ArrayList<>();
        items(user).forEach(i -> out.add(i.path("kind").asString()));
        return out;
    }

    private long unread(User user) throws Exception {
        return ok(send(get(NOTES + "/unread"), user)).data().path("count").asLong();
    }

    private Reply follow(long recipeId, Long teamId, Boolean cards, Boolean files, User user) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("teamId", teamId);
        form.put("cards", cards);
        form.put("files", files);
        return ok(sendJson(post(BASE + "/recipes/" + recipeId + "/follow"), form, user));
    }

    private Reply saveResult(long recipeId, String note, Object base, User user) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("siteUrl", "https://made.example.com");
        form.put("note", note);
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("effort", "HIGH");
        form.put("baseUpdatedAt", base);
        return sendJson(put(BASE + "/recipes/" + recipeId + "/results/mine"), form, user);
    }

    private String key(long recipeId, String name) {
        return jdbc.queryForObject("select community.setup_review_key(kind, content, url) from community.recipe_setups "
                + "where recipe_id = ? and name = ?", String.class, recipeId, name);
    }

    private JsonNode review(long recipeId, String key, String status, String reason) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("status", status);
        form.put("reason", reason);
        return ok(sendJson(put(BASE + "/admin/recipes/" + recipeId + "/setups/" + key + "/review"), form, admin)).data();
    }

    private long contest() throws Exception {
        Instant now = Instant.now();
        return ok(sendJson(post(BASE + "/admin/contests"), Map.of("title", "겨울 대회",
                "startsAt", now.minus(1, ChronoUnit.HOURS).toString(), "endsAt", now.plus(1, ChronoUnit.HOURS).toString(),
                "voteEndsAt", now.plus(2, ChronoUnit.HOURS).toString()), admin)).data().path("id").asLong();
    }

    private void enter(long contestId, long recipeId, User user) throws Exception {
        ok(sendJson(put(BASE + "/recipes/" + recipeId + "/contest"), Map.of("contestId", contestId), user));
    }

    private void judge(long contestId) throws Exception {
        ok(send(post(BASE + "/admin/contests/" + contestId + "/close"), admin));
        ok(send(post(BASE + "/admin/contests/" + contestId + "/close-vote"), admin));
    }

    private void award(long contestId, long recipeId, String name, int order) throws Exception {
        ok(sendJson(put(BASE + "/admin/contests/" + contestId + "/entries/" + recipeId + "/award"),
                Map.of("award", name, "order", order), admin));
    }

    private void announce(long contestId) throws Exception {
        ok(send(post(BASE + "/admin/contests/" + contestId + "/announce"), admin));
    }

    private long team(User leader) throws Exception {
        return ok(sendJson(post("/api/teams"), Map.of("name", "팀" + (++sequence), "template", "DEV"), leader))
                .data().path("team").path("id").asLong();
    }

    private void join(long teamId, User user) {
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", teamId, user.id());
    }

    /** 그 팀에서 이 사람이 받은 거절 알림 수 */
    private long teamNotices(long teamId, User user) {
        return count("select count(*) from notifications where team_id = ? and user_id = ? "
                + "and title like '발사한 설정이 거절됐어요%'", teamId, user.id());
    }

    private long file(long teamId, String name) {
        return count("select id from files where team_id = ? and name = ? and deleted_at is null", teamId, name);
    }

    private static List<Integer> together(List<Callable<Integer>> jobs) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(jobs.size());
        try {
            List<Integer> out = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(jobs, 30, TimeUnit.SECONDS)) {
                out.add(f.get());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------ 질문 · 답글

    @Test
    void 질문과_답글은_맞는_사람에게_하나씩() throws Exception {
        long id = recipe(author);
        comment(id, null, "내 글에 내가 질문", author);
        assertThat(items(author)).isEmpty();

        long question = comment(id, null, "첫 줄\r\n" + "😀".repeat(100), other);
        JsonNode note = items(author).get(0);
        assertThat(note.path("kind").asString()).isEqualTo("QUESTION");
        assertThat(note.path("recipeId").asLong()).isEqualTo(id);
        assertThat(note.path("recipeTitle").asString()).isEqualTo("점심 뽑기");
        assertThat(note.path("actor").path("nickname").asString()).isEqualTo(other.nickname());
        assertThat(note.path("text").asString()).isEqualTo("첫 줄 " + "😀".repeat(76));
        assertThat(note.path("read").asBoolean()).isFalse();
        assertThat(items(other)).isEmpty();
        assertThat(send(get(NOTES), author).text())
                .doesNotContain(other.email(), other.name(), "userId", "authorId", ADMIN_EMAIL);

        // 셋이 다를 때: 질문 쓴 사람과 설계도 쓴 사람 모두
        comment(id, question, "제삼자 답글", third);
        assertThat(kinds(other)).containsExactly("REPLY");
        assertThat(kinds(author)).containsExactly("REPLY", "QUESTION");
        assertThat(items(third)).isEmpty();
        // 설계도 쓴 사람이 답하면 질문 쓴 사람만
        comment(id, question, "주인 답글", author);
        assertThat(kinds(other)).containsExactly("REPLY", "REPLY");
        assertThat(unread(author)).isEqualTo(2);
        // 질문 쓴 사람이 다시 물으면 설계도 쓴 사람만
        comment(id, question, "다시 물어요", other);
        assertThat(unread(author)).isEqualTo(3);
        assertThat(unread(other)).isEqualTo(2);
    }

    @Test
    void 질문_쓴_사람이_설계도_주인이면_답글은_한_번() throws Exception {
        long id = recipe(author);
        long question = comment(id, null, "내가 남긴 질문", author);
        comment(id, question, "답이에요", other);
        assertThat(kinds(author)).containsExactly("REPLY");
    }

    @Test
    void 숨기고_지우고_되살리면_목록과_수가_같이_바뀌어요() throws Exception {
        long id = recipe(author);
        long question = comment(id, null, "질문", other);
        comment(id, question, "답글", third);
        assertThat(unread(author)).isEqualTo(2);
        ok(send(put(BASE + "/admin/comments/" + question + "/hidden"), admin));
        assertThat(kinds(author)).containsExactly("REPLY");
        assertThat(unread(author)).isEqualTo(1);
        ok(send(delete(BASE + "/admin/comments/" + question + "/hidden"), admin));
        assertThat(unread(author)).isEqualTo(2);
        ok(send(delete(BASE + "/comments/" + question), other));
        assertThat(kinds(author)).containsExactly("REPLY");

        // 설계도를 숨기면 쓴 사람에게만 보여요
        assertThat(unread(other)).isEqualTo(1);
        ok(send(put(BASE + "/admin/recipes/" + id + "/hidden"), admin));
        assertThat(unread(other)).isZero();
        assertThat(items(other)).isEmpty();
        assertThat(unread(author)).isEqualTo(1);
        ok(send(delete(BASE + "/admin/recipes/" + id + "/hidden"), admin));
        assertThat(unread(other)).isEqualTo(1);

        // 설계도를 지우면 함께 지워져요
        ok(send(delete(BASE + "/recipes/" + id), author));
        assertThat(count("select count(*) from community.community_notifications where recipe_id = ?", id)).isZero();
    }

    @Test
    void 회원을_지워도_막히지_않고_함께_지워져요() throws Exception {
        User user = member();
        long id = recipe(user);
        long contestId = contest();
        enter(contestId, id, user);
        judge(contestId);
        award(contestId, id, "1등", 1);
        announce(contestId);
        assertThat(kinds(user)).containsExactly("AWARD");
        jdbc.update("delete from users where id = ?", user.id());
        assertThat(count("select count(*) from community.community_notifications where user_id = ?", user.id()))
                .isZero();
    }

    @Test
    void 질문_달기가_도중에_실패하면_글도_알림도_없어요() throws Exception {
        long id = recipe(author);
        // 알림까지 넣은 뒤에 실패해요
        doAnswer(call -> {
            call.callRealMethod();
            throw new IllegalStateException("도중 실패");
        }).when(notificationRepository).addComment(anyLong(), any(), anyLong(), anyLong());
        int status;
        try {
            status = sendJson(post(BASE + "/recipes/" + id + "/comments"), Map.of("body", "질문"), other).status();
        } catch (jakarta.servlet.ServletException e) {
            status = 500;
        }
        assertThat(status).isEqualTo(500);
        assertThat(count("select count(*) from community.recipe_comments where recipe_id = ?", id)).isZero();
        assertThat(count("select count(*) from community.community_notifications where recipe_id = ?", id)).isZero();
    }

    // ------------------------------------------------------------ 탈퇴와 겹칠 때

    /** 다른 연결에서 탈퇴처럼 회원 행을 잡아요 */
    private Connection holdUser(User user) throws Exception {
        Connection holder = dataSource.getConnection();
        holder.setAutoCommit(false);
        exec(holder, "set local lock_timeout = '5s'");
        exec(holder, "select id from orbit.users where id = " + user.id() + " for update");
        return holder;
    }

    private static void exec(Connection connection, String sql) throws Exception {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** 요청이 그 회원 행을 기다리며 멈춘 것을 확인해요 */
    private void awaitLockWait(Future<?> job) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (count("select count(*) from pg_stat_activity where datname = current_database() "
                    + "and wait_event_type = 'Lock' and query like '%for key share%'") > 0) {
                assertThat(job.isDone()).isFalse();
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("회원 행을 기다리지 않았어요");
    }

    private static void finishLeave(Connection holder, User user) throws Exception {
        exec(holder, "delete from community.community_notifications where user_id = " + user.id());
        exec(holder, "insert into orbit.account_withdrawals (user_id, reason) values (" + user.id()
                + ", 'RARELY_USED')");
        holder.commit();
    }

    @Test
    void 탈퇴하는_동안_생기는_알림은_기다렸다가_안_넣어요() throws Exception {
        long id = recipe(author);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection holder = holdUser(author)) {
            Future<Long> asked = pool.submit(() -> comment(id, null, "질문", other));
            awaitLockWait(asked);
            finishLeave(holder, author);
            assertThat(asked.get(10, TimeUnit.SECONDS)).isPositive();
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("select count(*) from community.community_notifications where user_id = ?", author.id()))
                .isZero();
    }

    @Test
    void 탈퇴하는_동안_다시_판정해도_교착이_없어요() throws Exception {
        long id = recipe(author, setup("RULE_FILE", "규칙", "규칙 " + (++sequence), null));
        String key = key(id, "규칙");
        review(id, key, "APPROVED", null);
        assertThat(kinds(author)).containsExactly("SETUP_APPROVED");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection holder = holdUser(author)) {
            Future<JsonNode> again = pool.submit(() -> review(id, key, "REJECTED", "위험해요"));
            awaitLockWait(again);
            // 판정 쪽이 알림 줄을 먼저 잠갔다면 여기서 서로 기다려요
            finishLeave(holder, author);
            again.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("select count(*) from community.community_notifications where user_id = ?", author.id()))
                .isZero();
    }

    // ------------------------------------------------------------ API

    @Test
    void 읽음과_쪽_넘기기와_잘못된_요청() throws Exception {
        long id = recipe(author);
        long question = comment(id, null, "질문", author);
        List<Long> askers = new ArrayList<>();
        for (int i = 0; i < 22; i++) {
            long c = jdbc.queryForObject("insert into community.recipe_comments (recipe_id, author_id, body) "
                    + "values (?, ?, '질문') returning id", Long.class, id, other.id());
            notifications.question(other.id(), author.id(), id, c);
            askers.add(c);
        }
        assertThat(question).isPositive();
        JsonNode first = ok(send(get(NOTES), author)).data();
        assertThat(first.path("items")).hasSize(20);
        assertThat(first.path("hasNext").asBoolean()).isTrue();
        long newest = first.path("items").get(0).path("id").asLong();
        long last = first.path("items").get(19).path("id").asLong();
        assertThat(newest).isGreaterThan(last);
        JsonNode second = ok(send(get(NOTES + "?before=" + last), author)).data();
        assertThat(second.path("items")).hasSize(2);
        assertThat(second.path("hasNext").asBoolean()).isFalse();

        assertThat(send(put(NOTES + "/" + newest + "/read"), other).status()).isEqualTo(404);
        assertThat(send(put(NOTES + "/999999999/read"), author).status()).isEqualTo(404);
        ok(send(put(NOTES + "/" + newest + "/read"), author));
        ok(send(put(NOTES + "/" + newest + "/read"), author));
        assertThat(unread(author)).isEqualTo(21);

        // upTo 뒤에 온 것은 안 읽음으로 남아요
        comment(id, null, "새 질문", third);
        ok(send(put(NOTES + "/read?upTo=" + newest), author));
        assertThat(unread(author)).isEqualTo(1);

        assertThat(send(get(NOTES + "?before=0"), author).status()).isEqualTo(400);
        assertThat(send(put(NOTES + "/read?upTo=0"), author).status()).isEqualTo(400);
        assertThat(send(put(NOTES + "/read"), author).status()).isEqualTo(400);
        assertThat(send(get(NOTES), null).status()).isEqualTo(401);
        assertThat(send(get(NOTES + "/unread"), null).status()).isEqualTo(401);
        assertThat(send(put(NOTES + "/" + newest + "/read"), null).status()).isEqualTo(401);
        assertThat(send(put(NOTES + "/read?upTo=1"), null).status()).isEqualTo(401);

        // Orbit 의 목록 · 안 읽은 수에는 섞이지 않아요
        assertThat(ok(send(get("/api/notifications"), author)).data().path("items")).isEmpty();
        assertThat(count("select count(*) from notifications where user_id = ?", author.id())).isZero();
        assertThat(ok(send(get("/api/notifications/unread-count"), author)).data().path("total").asLong()).isZero();
    }

    // ------------------------------------------------------------ 결과물

    @Test
    void 결과물은_새로_올릴_때만_알려요() throws Exception {
        long id = recipe(author);
        follow(id, null, null, null, other);
        Reply saved = ok(saveResult(id, "만들었어요", null, other));
        assertThat(kinds(author)).containsExactly("RESULT");
        JsonNode note = items(author).get(0);
        assertThat(note.path("actor").path("nickname").asString()).isEqualTo(other.nickname());
        assertThat(note.path("text").isNull()).isTrue();
        ok(saveResult(id, "고쳤어요", saved.data().path("updatedAt").asString(), other));
        assertThat(items(author)).hasSize(1);
        assertThat(items(other)).isEmpty();

        long resultId = saved.data().path("id").asLong();
        ok(send(put(BASE + "/admin/results/" + resultId + "/hidden"), admin));
        assertThat(unread(author)).isZero();
        assertThat(items(author)).isEmpty();
        ok(send(delete(BASE + "/admin/results/" + resultId + "/hidden"), admin));
        assertThat(unread(author)).isEqualTo(1);
        ok(send(delete(BASE + "/recipes/" + id + "/results/mine"), other));
        assertThat(items(author)).isEmpty();
    }

    @Test
    void 결과물을_동시에_두_번_올려도_알림은_하나() throws Exception {
        long id = recipe(author);
        follow(id, null, null, null, other);
        Callable<Integer> job = () -> saveResult(id, "동시에", null, other).status();
        assertThat(together(List.of(job, job))).contains(200).doesNotContain(500);
        assertThat(kinds(author)).containsExactly("RESULT");
    }

    // ------------------------------------------------------------ 설정 확인

    @Test
    void 확인_결과가_달라질_때만_최신_하나() throws Exception {
        long id = recipe(author, setup("RULE_FILE", "규칙", "이렇게 해요", null),
                setup("RULE_FILE", "같은 내용", "이렇게 해요", null));
        String key = key(id, "규칙");
        review(id, key, "APPROVED", null);
        assertThat(kinds(author)).containsExactly("SETUP_APPROVED");
        JsonNode note = items(author).get(0);
        assertThat(note.path("label").asString()).isEqualTo("규칙");
        assertThat(note.path("actor").isNull()).isTrue();
        ok(send(put(NOTES + "/" + note.path("id").asLong() + "/read"), author));
        review(id, key, "APPROVED", null);
        assertThat(unread(author)).isZero();

        review(id, key, "REJECTED", "위험해요");
        assertThat(kinds(author)).containsExactly("SETUP_REJECTED");
        assertThat(items(author).get(0).path("reason").asString()).isEqualTo("위험해요");
        assertThat(unread(author)).isEqualTo(1);
        ok(send(put(NOTES + "/" + items(author).get(0).path("id").asLong() + "/read"), author));
        review(id, key, "REJECTED", "이유만 고쳐요");
        assertThat(unread(author)).isZero();
        assertThat(items(author).get(0).path("reason").asString()).isEqualTo("이유만 고쳐요");
        review(id, key, "APPROVED", null);
        review(id, key, "REJECTED", "다시 거절");
        assertThat(kinds(author)).containsExactly("SETUP_REJECTED");
        assertThat(unread(author)).isEqualTo(1);
        assertThat(send(get(NOTES), author).text()).doesNotContain(ADMIN_EMAIL, "adminnick", "운영자실명");

        // 거절한 설정을 지우면 이유가 안 나와요
        ok(sendJson(put(BASE + "/recipes/" + id), edited(id, List.of()), author));
        assertThat(items(author).get(0).path("reason").isNull()).isTrue();
    }

    private Map<String, Object> edited(long id, List<Map<String, Object>> setups) throws Exception {
        Map<String, Object> form = form("점심 뽑기", setups);
        form.put("baseUpdatedAt", ok(send(get(BASE + "/recipes/" + id), author)).data().path("updatedAt").asString());
        return form;
    }

    @Test
    void 운영자가_자기_것을_해도_알림은_없어요() throws Exception {
        long before = count("select count(*) from community.community_notifications where user_id = ?", admin.id());
        long id = recipe(admin, setup("RULE_FILE", "내 규칙", "운영자 규칙 " + (++sequence), null));
        review(id, key(id, "내 규칙"), "APPROVED", null);
        long contestId = contest();
        enter(contestId, id, admin);
        judge(contestId);
        award(contestId, id, "1등", 1);
        announce(contestId);
        assertThat(count("select count(*) from community.community_notifications where user_id = ?", admin.id()))
                .isEqualTo(before);
    }

    // ------------------------------------------------------------ 수상

    @Test
    void 발표_취소_재발표와_숨긴_수상작() throws Exception {
        long first = recipe(author);
        long second = recipe(other);
        long loser = recipe(third);
        long contestId = contest();
        enter(contestId, first, author);
        enter(contestId, second, other);
        enter(contestId, loser, third);
        judge(contestId);
        award(contestId, first, "1등", 1);
        award(contestId, second, "2등", 2);
        ok(send(put(BASE + "/admin/recipes/" + second + "/hidden"), admin));
        announce(contestId);
        JsonNode note = items(author).get(0);
        assertThat(note.path("kind").asString()).isEqualTo("AWARD");
        assertThat(note.path("recipeId").asLong()).isEqualTo(first);
        assertThat(note.path("contestId").asLong()).isEqualTo(contestId);
        assertThat(note.path("contestTitle").asString()).isEqualTo("겨울 대회");
        assertThat(note.path("award").asString()).isEqualTo("1등");
        assertThat(note.path("actor").isNull()).isTrue();
        assertThat(items(third)).isEmpty();
        assertThat(items(other)).isEmpty();
        assertThat(unread(other)).isZero();
        ok(send(delete(BASE + "/admin/recipes/" + second + "/hidden"), admin));
        assertThat(kinds(other)).containsExactly("AWARD");

        ok(send(put(NOTES + "/" + note.path("id").asLong() + "/read"), author));
        announce(contestId);
        assertThat(unread(author)).isZero();
        assertThat(items(author)).hasSize(1);
        ok(send(delete(BASE + "/admin/contests/" + contestId + "/announce"), admin));
        assertThat(count("select count(*) from community.community_notifications where contest_id = ?", contestId))
                .isZero();
        announce(contestId);
        assertThat(unread(author)).isEqualTo(1);

        ok(send(delete(BASE + "/recipes/" + first), author));
        assertThat(items(author)).isEmpty();
        assertThat(unread(author)).isZero();
    }

    @Test
    void 참가_취소가_설계도를_잠근_동안_발표해도_멈추지_않아요() throws Exception {
        User user = member();
        long id = recipe(user);
        long contestId = contest();
        enter(contestId, id, user);
        judge(contestId);
        award(contestId, id, "1등", 1);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // 참가 취소는 설계도를 잠근 뒤 참가 기록을 읽어요. 거기서 잠깐 세워요
        doAnswer(call -> {
            locked.countDown();
            release.await(10, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(contestRepository).entriesOf(id);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> withdraw = pool.submit(() -> send(delete(BASE + "/recipes/" + id + "/contest"), user).status());
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            // 발표가 설계도를 기다리면 여기서 시간이 넘어요
            Future<Integer> announced = pool.submit(
                    () -> send(post(BASE + "/admin/contests/" + contestId + "/announce"), admin).status());
            assertThat(announced.get(5, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(withdraw.isDone()).isFalse();
            release.countDown();
            assertThat(withdraw.get(10, TimeUnit.SECONDS)).isLessThan(500);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(kinds(user)).containsExactly("AWARD");
    }

    // ------------------------------------------------------------ 탈퇴

    private void leave(User user) {
        jdbc.update("update users set password_hash = ? where id = ?", encoder.encode(PASSWORD), user.id());
        leaveService.leave(user.id(), new AccountLeaveDtos.Request(AccountLeaveDtos.Reason.RARELY_USED, null,
                PASSWORD, null, null));
    }

    @Test
    void 탈퇴하면_받은_알림이_지워지고_새로_안_생겨요() throws Exception {
        long id = recipe(author);
        long question = comment(id, null, "질문", other);
        comment(id, question, "답", author);
        assertThat(items(other)).hasSize(1);
        leave(other);
        assertThat(count("select count(*) from community.community_notifications where user_id = ?", other.id()))
                .isZero();
        comment(id, question, "또 답", third);
        assertThat(count("select count(*) from community.community_notifications where user_id = ?", other.id()))
                .isZero();
        // 남이 받은 알림에는 바뀐 이름이 보여요
        assertThat(items(author).get(1).path("actor").path("nickname").asString()).isEqualTo("탈퇴회원" + other.id());
    }

    @Test
    void 알림_표가_없어도_탈퇴가_돼요() {
        jdbc.execute("alter table community.community_notifications rename to community_notifications_off");
        try {
            leave(third);
            assertThat(count("select count(*) from account_withdrawals where user_id = ?", third.id())).isOne();
        } finally {
            jdbc.execute("alter table community.community_notifications_off rename to community_notifications");
        }
    }

    // ------------------------------------------------------------ 받은 팀에 알리기

    private static final String RULE = "항상 존댓말\r\n두 번째 줄\n";

    private long ruleRecipe(String content) throws Exception {
        return recipe(author, setup("RULE_FILE", "rule.md", content, null),
                setup("MCP", "링크만", null, "https://example.com/mcp-" + (++sequence)));
    }

    @Test
    void 파일을_받은_팀에만_알려요() throws Exception {
        String content = RULE + (++sequence);
        long id = ruleRecipe(content);
        String key = key(id, "rule.md");

        // 확인 대기 중에 발사: 설정 파일이 없어요. 같은 내용을 나중에 따로 올려 둬도 아니에요
        User waiting = member();
        long pendingTeam = team(waiting);
        follow(id, pendingTeam, null, null, waiting);
        jdbc.update("update community.recipe_follows set created_at = now() - interval '1 hour' where team_id = ?",
                pendingTeam);
        ok(send(multipart("/api/teams/" + pendingTeam + "/files").file(new MockMultipartFile("file", "rule.md",
                "text/markdown", FollowFiles.lf(content).getBytes(StandardCharsets.UTF_8))), waiting));
        review(id, key, "APPROVED", null);

        // 받는 팀: 팀원 셋, 발사 뒤에 한 명이 들어오고 한 명이 나가요
        User leader = member();
        User leaving = member();
        User late = member();
        long got = team(leader);
        join(got, leaving);
        jdbc.update("update team_members set role = 'LEADER' where team_id = ? and user_id = ?", got, leaving.id());
        join(got, admin);
        follow(id, got, null, null, leader);
        // 같은 팀에 또 발사 ('그래도 또 넣기')
        sendJson(post(BASE + "/recipes/" + id + "/follow"), Map.of("teamId", got, "cards", false, "after",
                count("select max(id) from community.recipe_follows where team_id = ?", got)), leaving);
        assertThat(count("select count(*) from community.recipe_follows where team_id = ?", got)).isEqualTo(2);
        join(got, late);
        jdbc.update("delete from team_members where team_id = ? and user_id = ?", got, leaving.id());

        // 카드만 발사
        User cardsOnly = member();
        long cardTeam = team(cardsOnly);
        follow(id, cardTeam, true, false, cardsOnly);
        // 휴지통에 버린 팀
        User trashing = member();
        long trashTeam = team(trashing);
        follow(id, trashTeam, false, true, trashing);
        ok(send(delete("/api/files/" + file(trashTeam, "rule.md")), trashing));
        // 개인 공간
        User solo = member();
        long soloTeam = follow(id, null, null, null, solo).data().path("teamId").asLong();
        // 옮기고 이름을 바꾸고 새 버전을 올린 팀
        User mover = member();
        long movedTeam = team(mover);
        follow(id, movedTeam, false, true, mover);
        long moved = file(movedTeam, "rule.md");
        ok(sendJson(patch("/api/files/" + moved), Map.of("name", "바꾼 이름.md"), mover));
        jdbc.update("update files set folder_id = null where id = ?", moved);
        ok(send(multipart("/api/teams/" + movedTeam + "/files").file(new MockMultipartFile("file", "바꾼 이름.md",
                "text/markdown", "새 버전".getBytes(StandardCharsets.UTF_8))), mover));
        assertThat(count("select count(*) from file_versions where file_id = ?", moved)).isEqualTo(2);
        // 파일 알림을 끈 사람
        User muted = member();
        join(movedTeam, muted);
        jdbc.update("insert into notification_settings (user_id, type, site) values (?, 'FILE', false)", muted.id());
        // 관계없는 팀
        User stranger = member();
        long otherTeam = team(stranger);

        JsonNode sent = review(id, key, "REJECTED", "위험해요");
        assertThat(sent.path("notifiedTeams").asInt()).isEqualTo(3);
        assertThat(sent.path("failedTeams").asInt()).isZero();
        assertThat(sent.path("unreadableFiles").asInt()).isZero();
        assertThat(teamNotices(got, leader)).isOne();
        assertThat(teamNotices(got, late)).isOne();
        assertThat(teamNotices(got, admin)).isOne();
        assertThat(teamNotices(got, leaving)).isZero();
        assertThat(teamNotices(pendingTeam, waiting)).isZero();
        assertThat(teamNotices(cardTeam, cardsOnly)).isZero();
        assertThat(teamNotices(trashTeam, trashing)).isZero();
        assertThat(teamNotices(soloTeam, solo)).isOne();
        assertThat(teamNotices(movedTeam, mover)).isOne();
        assertThat(teamNotices(movedTeam, muted)).isZero();
        assertThat(teamNotices(otherTeam, stranger)).isZero();

        Map<String, Object> notice = jdbc.queryForMap("select id, type, title, body, link_url from notifications "
                + "where team_id = ? and user_id = ? and title like '발사한 설정%'", movedTeam, mover.id());
        assertThat(notice.get("type")).isEqualTo("FILE");
        assertThat(notice.get("title")).isEqualTo("발사한 설정이 거절됐어요: 「rule.md」");
        assertThat(notice.get("body")).isEqualTo("이유: 위험해요. 쓰지 말고 지워 주세요.");
        assertThat(notice.get("link_url")).isEqualTo("/teams/" + movedTeam + "/cloud?file=" + moved);
        assertThat(ok(send(get("/api/notifications/" + notice.get("id") + "/target"), mover)).data().path("ok")
                .asBoolean()).isTrue();

        // 해시는 저장소의 원래 바이트 기준으로 채워요 (줄바꿈은 \n 으로 들어갔어요)
        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(FollowFiles.lf(content).getBytes(StandardCharsets.UTF_8)));
        assertThat(jdbc.queryForObject("select content_hash from file_versions where file_id = ? and version_no = 1",
                String.class, moved)).isEqualTo(expected);

        // 이유만 고치거나 승인하면 다시 보내지 않아요
        assertThat(review(id, key, "REJECTED", "다른 이유").path("notifiedTeams").asInt()).isZero();
        assertThat(review(id, key, "APPROVED", null).path("notifiedTeams").asInt()).isZero();
        assertThat(teamNotices(got, leader)).isOne();
    }

    @Test
    void 확인_기록이_없는_옛_발사와_탈퇴한_발사자의_팀에도_가요() throws Exception {
        String content = RULE + (++sequence);
        long id = ruleRecipe(content);
        String key = key(id, "rule.md");
        review(id, key, "APPROVED", null);
        User leader = member();
        User launcher = member();
        long teamId = team(leader);
        join(teamId, launcher);
        jdbc.update("update team_members set role = 'LEADER' where team_id = ? and user_id = ?", teamId, launcher.id());
        follow(id, teamId, false, true, launcher);
        jdbc.update("delete from community.recipe_setup_reviews where recipe_id = ?", id);
        jdbc.update("update team_members set role = 'MEMBER' where team_id = ? and user_id = ?", teamId, launcher.id());
        leave(launcher);
        assertThat(review(id, key, "REJECTED", "위험해요").path("notifiedTeams").asInt()).isEqualTo(1);
        assertThat(teamNotices(teamId, leader)).isOne();
    }

    @Test
    void 못_읽거나_한_팀이_실패해도_거절은_돼요() throws Exception {
        String content = RULE + (++sequence);
        long id = ruleRecipe(content);
        String key = key(id, "rule.md");
        review(id, key, "APPROVED", null);
        User one = member();
        User two = member();
        long teamOne = team(one);
        long teamTwo = team(two);
        follow(id, teamOne, false, true, one);
        follow(id, teamTwo, false, true, two);

        doThrow(new IllegalStateException("저장소 고장")).when(storage).load(any());
        JsonNode unreadable = review(id, key, "REJECTED", "위험해요");
        assertThat(unreadable.path("unreadableFiles").asInt()).isEqualTo(2);
        assertThat(unreadable.path("notifiedTeams").asInt()).isZero();
        reset(storage);

        review(id, key, "APPROVED", null);
        doThrow(new IllegalStateException("팀 고장")).when(teamLookup).members(teamOne);
        JsonNode failed = review(id, key, "REJECTED", "위험해요");
        assertThat(failed.path("failedTeams").asInt()).isEqualTo(1);
        assertThat(failed.path("notifiedTeams").asInt()).isEqualTo(1);
        assertThat(teamNotices(teamTwo, two)).isOne();
        assertThat(jdbc.queryForObject("select status from community.recipe_setup_reviews where recipe_id = ? "
                + "and review_key = ?", String.class, id, key)).isEqualTo("REJECTED");
    }

    @Test
    void 화면이_본_상태와_다르면_저장하지_않아요() throws Exception {
        String content = RULE + (++sequence);
        long id = ruleRecipe(content);
        String key = key(id, "rule.md");
        review(id, key, "APPROVED", null);
        User leader = member();
        long teamId = team(leader);
        follow(id, teamId, false, true, leader);
        review(id, key, "REJECTED", "위험해요");
        long before = teamNotices(teamId, leader);
        // 이유를 고치는 사이 다른 운영자가 승인했어요
        review(id, key, "APPROVED", null);
        Reply stale = sendJson(put(BASE + "/admin/recipes/" + id + "/setups/" + key + "/review"),
                Map.of("status", "REJECTED", "reason", "고친 이유", "expected", "REJECTED"), admin);
        assertThat(stale.status()).as(stale.text()).isEqualTo(409);
        assertThat(teamNotices(teamId, leader)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select status from community.recipe_setup_reviews where recipe_id = ? "
                + "and review_key = ?", String.class, id, key)).isEqualTo("APPROVED");
        // 본 상태가 같으면 저장돼요. 모르는 값은 400
        assertThat(sendJson(put(BASE + "/admin/recipes/" + id + "/setups/" + key + "/review"),
                Map.of("status", "REJECTED", "reason", "다시", "expected", "APPROVED"), admin).status()).isEqualTo(200);
        assertThat(sendJson(put(BASE + "/admin/recipes/" + id + "/setups/" + key + "/review"),
                Map.of("status", "APPROVED", "expected", "몰라요"), admin).status()).isEqualTo(400);
    }

    @Test
    void 받은_팀을_찾지_못하면_따로_알려_줘요() throws Exception {
        long id = ruleRecipe(RULE + (++sequence));
        String key = key(id, "rule.md");
        doThrow(new IllegalStateException("조회 고장")).when(follows).withFiles(id);
        JsonNode sent = review(id, key, "REJECTED", "위험해요");
        assertThat(sent.path("searchFailed").asBoolean()).isTrue();
        assertThat(sent.path("failedTeams").asInt()).isZero();
    }

    @Test
    void 팀_알림_본문은_이유_뒤에_마침표를_붙여요() {
        assertThat(SetupRejectionNotice.body("위험해요")).isEqualTo("이유: 위험해요. 쓰지 말고 지워 주세요.");
        for (String reason : List.of("위험해요.", "위험해!", "왜 받아요?")) {
            assertThat(SetupRejectionNotice.body(reason)).isEqualTo("이유: " + reason + " 쓰지 말고 지워 주세요.");
        }
    }

    @Test
    void 긴_이름은_제목이_200자를_넘지_않게_잘라요() {
        String title = SetupRejectionNotice.title("😀".repeat(150));
        assertThat(title.length()).isLessThanOrEqualTo(200);
        assertThat(title).endsWith("😀」");
    }
}

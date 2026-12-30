package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;
import com.orbit.user.leave.AccountLeaveDtos;
import com.orbit.user.leave.AccountLeaveService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사람 팔로우(V108)와 새 설계도 알림을 진짜 DB 로 확인해요. 설계: docs/커뮤니티-팔로우-설계.md 7장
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
class MemberFollowDbTest {

    private static final String BASE = "/api/community";
    private static final String FOLLOW = BASE + "/profiles/follow";
    private static final String FOLLOWING = BASE + "/me/following";
    private static final String NOTES = BASE + "/me/notifications";
    private static final String ADMIN_EMAIL = "community-admin@x.com";
    private static final String PASSWORD = "follow-test-1";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired UserTokens tokens;
    @Autowired AccountLeaveService leaveService;
    @Autowired PasswordEncoder encoder;
    @MockitoSpyBean CommunityNotificationRepository notificationRepository;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000) + 7_000_000;

    private record User(long id, String token, String nickname, String email, String name) {
    }

    private record Reply(int status, JsonNode body, String text) {
        JsonNode data() {
            return body.path("data");
        }
    }

    private User author;
    private User fan;
    private User other;

    @BeforeEach
    void setUp() throws Exception {
        reset(notificationRepository);
        author = member();
        fan = member();
        other = member();
    }

    // ------------------------------------------------------------ 도우미

    /** 커뮤니티 닉네임이 없는 새 회원 */
    private User newcomer() {
        int n = ++sequence;
        String email = "mf-mail-" + n + "@x.com";
        long id = jdbc.queryForObject("insert into users (email, name, nickname, password_hash) values (?, ?, ?, ?) "
                + "returning id", Long.class, email, "실명표식" + n, "오빗별명" + n, encoder.encode(PASSWORD));
        return new User(id, tokens.issue(id).value(), "Mf" + n, email, "실명표식" + n);
    }

    private User member() throws Exception {
        User user = newcomer();
        ok(sendJson(put(BASE + "/me"), Map.of("nickname", user.nickname()), user));
        return user;
    }

    private User admin() throws Exception {
        List<Long> ids = jdbc.queryForList("select id from users where email = ?", Long.class, ADMIN_EMAIL);
        long id = ids.isEmpty()
                ? jdbc.queryForObject("insert into users (email, name, nickname) values (?, '운영자실명', '운영자별명') "
                        + "returning id", Long.class, ADMIN_EMAIL)
                : ids.getFirst();
        return new User(id, tokens.issue(id).value(), "adminnick", ADMIN_EMAIL, "운영자실명");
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

    private Reply follow(User who, String nickname) throws Exception {
        return send(put(FOLLOW).param("nickname", nickname), who);
    }

    private Reply unfollow(User who, String nickname) throws Exception {
        return send(delete(FOLLOW).param("nickname", nickname), who);
    }

    private Reply unfollow(User who, String nickname, long followId) throws Exception {
        return send(delete(FOLLOW).param("nickname", nickname).param("followId", "" + followId), who);
    }

    private long followId(User who, User target) {
        return count("select id from community.member_follows where follower_id = ? and target_id = ?", who.id(),
                target.id());
    }

    private JsonNode profile(User of, User viewer) throws Exception {
        return ok(send(get(BASE + "/profiles").param("nickname", of.nickname()), viewer)).data();
    }

    private static Map<String, Object> form(String title) {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", title);
        form.put("category", "APP");
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("workflow", "1. 만들기");
        form.put("prompts", List.of(Map.of("body", "만들어 줘")));
        form.put("setups", List.of());
        return form;
    }

    private long recipe(User user) throws Exception {
        return ok(sendJson(post(BASE + "/recipes"), form("점심 뽑기"), user)).data().path("id").asLong();
    }

    private JsonNode notes(User user) throws Exception {
        return ok(send(get(NOTES), user)).data().path("items");
    }

    private long unread(User user) throws Exception {
        return ok(send(get(NOTES + "/unread"), user)).data().path("count").asLong();
    }

    private long stored(User user) {
        return count("select count(*) from community.community_notifications where user_id = ?", user.id());
    }

    private void hide(long recipeId, boolean hidden) throws Exception {
        String path = BASE + "/admin/recipes/" + recipeId + "/hidden";
        ok(send(hidden ? put(path) : delete(path), admin()));
    }

    private void leave(User user) {
        leaveService.leave(user.id(), new AccountLeaveDtos.Request(AccountLeaveDtos.Reason.RARELY_USED, null, PASSWORD,
                null, null));
    }

    // ------------------------------------------------------------ 팔로우 · 취소

    @Test
    void 여러_번_눌러도_하나이고_대소문자만_다르면_같은_사람이에요() throws Exception {
        assertThat(ok(follow(fan, author.nickname())).data().toString()).isEqualTo("{\"on\":true,\"count\":1,\"followId\":" + followId(fan, author) + "}");
        assertThat(ok(follow(fan, author.nickname().toUpperCase())).data().path("count").asInt()).isOne();
        // 닉네임이 없는 회원도 팔로우할 수 있어요
        assertThat(ok(follow(newcomer(), author.nickname())).data().path("count").asInt()).isEqualTo(2);
        assertThat(ok(unfollow(fan, author.nickname())).data().toString()).isEqualTo("{\"on\":false,\"count\":1,\"followId\":null}");
        assertThat(ok(unfollow(fan, author.nickname())).data().path("count").asInt()).isOne();

        List<Callable<Integer>> presses = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            presses.add(() -> follow(other, author.nickname()).status());
        }
        ExecutorService pool = Executors.newFixedThreadPool(presses.size());
        try {
            for (Future<Integer> press : pool.invokeAll(presses, 30, TimeUnit.SECONDS)) {
                assertThat(press.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("select count(*) from community.member_follows where follower_id = ?", other.id())).isOne();
    }

    @Test
    void 나와_없는_사람과_로그인_안_한_사람은_안_돼요() throws Exception {
        assertThat(follow(author, author.nickname()).status()).isEqualTo(400);
        for (String bad : List.of("", "x", "..", "없는사람" + sequence, "a\0b", "a".repeat(201))) {
            assertThat(follow(fan, bad).status()).as(bad).isEqualTo(404);
            assertThat(unfollow(fan, bad).status()).as(bad).isEqualTo(404);
        }
        assertThat(send(put(FOLLOW), fan).status()).isEqualTo(404);
        leave(other);
        assertThat(follow(fan, "탈퇴회원" + other.id()).status()).isEqualTo(404);
        assertThat(follow(null, author.nickname()).status()).isEqualTo(401);
        assertThat(unfollow(null, author.nickname()).status()).isEqualTo(401);
        assertThat(send(get(FOLLOWING), null).status()).isEqualTo(401);
        assertThat(count("select count(*) from community.member_follows where follower_id in (?, ?)", fan.id(),
                author.id())).isZero();
    }

    @Test
    void 프로필에_팔로워_수와_내가_팔로우했는지_나와요() throws Exception {
        follow(fan, author.nickname());
        for (User viewer : new User[] {null, fan, other, author}) {
            JsonNode shown = profile(author, viewer);
            assertThat(shown.path("followerCount").asInt()).isOne();
            assertThat(shown.path("following").asBoolean()).isEqualTo(viewer == fan);
        }
        // 내가 팔로우한 수는 남의 프로필에 안 섞여요
        assertThat(profile(fan, null).path("followerCount").asInt()).isZero();
    }

    // ------------------------------------------------------------ 내 팔로잉

    @Test
    void 팔로잉은_나만_최근_순으로_보고_취소해도_빠지는_사람이_없어요() throws Exception {
        List<User> people = new ArrayList<>();
        for (int i = 0; i < 26; i++) {
            people.add(member());
            ok(follow(fan, people.get(i).nickname()));
        }
        long hidden = recipe(people.get(25));
        recipe(people.get(25));
        hide(hidden, true);

        JsonNode first = ok(send(get(FOLLOWING), fan)).data();
        assertThat(first.path("items").size()).isEqualTo(24);
        assertThat(first.path("hasNext").asBoolean()).isTrue();
        JsonNode top = first.path("items").get(0);
        assertThat(top.path("author").path("nickname").asString()).isEqualTo(people.get(25).nickname());
        assertThat(top.path("recipeCount").asInt()).isOne(); // 숨긴 글은 안 세요

        // 첫 쪽에서 셋을 취소하고 더 보기
        for (int i : List.of(25, 20, 10)) {
            ok(unfollow(fan, people.get(i).nickname()));
        }
        long last = first.path("items").get(23).path("id").asLong();
        JsonNode second = ok(send(get(FOLLOWING).param("before", "" + last), fan)).data();
        List<String> names = new ArrayList<>();
        second.path("items").forEach(i -> names.add(i.path("author").path("nickname").asString()));
        assertThat(names).containsExactly(people.get(1).nickname(), people.get(0).nickname());
        assertThat(second.path("hasNext").asBoolean()).isFalse();

        assertThat(ok(send(get(FOLLOWING), other)).data().path("items").size()).isZero();
        assertThat(send(get(FOLLOWING).param("before", "0"), fan).status()).isEqualTo(400);
        assertThat(send(get(FOLLOWING).param("before", "x"), fan).status()).isEqualTo(400);
    }

    // ------------------------------------------------------------ 새 설계도 알림

    @Test
    void 새_설계도는_지금_팔로워에게만_하나씩_알려요() throws Exception {
        recipe(author); // 팔로우하기 전의 글
        ok(follow(fan, author.nickname()));
        ok(follow(other, author.nickname()));
        ok(follow(author, fan.nickname()));
        ok(unfollow(other, author.nickname()));
        assertThat(stored(fan)).isZero();

        long id = recipe(author);
        JsonNode note = notes(fan).get(0);
        assertThat(notes(fan).size()).isOne();
        assertThat(unread(fan)).isOne();
        assertThat(note.path("kind").asString()).isEqualTo("NEW_RECIPE");
        assertThat(note.path("recipeId").asLong()).isEqualTo(id);
        assertThat(note.path("recipeTitle").asString()).isEqualTo("점심 뽑기");
        assertThat(note.path("actor").path("nickname").asString()).isEqualTo(author.nickname());
        assertThat(stored(other)).isZero();
        assertThat(stored(author)).isZero(); // 올린 본인, 그리고 팔로우당한 것도 안 알려요

        // 취소해도 받은 알림은 남고, 새 글은 안 알려요
        ok(unfollow(fan, author.nickname()));
        recipe(author);
        assertThat(notes(fan).size()).isOne();
    }

    @Test
    void 고치기와_되살리기와_결과물로는_안_생기고_숨김과_지움을_따라가요() throws Exception {
        ok(follow(fan, author.nickname()));
        long id = recipe(author);
        ok(sendJson(put(BASE + "/recipes/" + id), form("고친 제목"), author));
        assertThat(notes(fan).get(0).path("recipeTitle").asString()).isEqualTo("고친 제목");

        hide(id, true);
        assertThat(notes(fan).size()).isZero();
        assertThat(unread(fan)).isZero();
        hide(id, false);
        assertThat(notes(fan).size()).isOne();
        assertThat(unread(fan)).isOne();

        // 팔로우한 사람이 남의 설계도로 결과물을 올려도 알리지 않아요
        long others = recipe(other);
        long team = ok(sendJson(post("/api/teams"), Map.of("name", "팔로우팀", "template", "DEV"), author))
                .data().path("team").path("id").asLong();
        ok(sendJson(post(BASE + "/recipes/" + others + "/follow"), Map.of("teamId", team, "cards", true, "files", false),
                author)); // 발사한 뒤에만 결과물을 올릴 수 있어요
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("siteUrl", "https://made.example.com");
        result.put("note", "만들었어요");
        result.put("tools", List.of("Claude Code"));
        result.put("models", List.of("Claude Sonnet"));
        result.put("effort", "HIGH");
        ok(sendJson(put(BASE + "/recipes/" + others + "/results/mine"), result, author));
        assertThat(stored(fan)).isOne();

        ok(send(delete(BASE + "/recipes/" + id), author));
        assertThat(stored(fan)).isZero();
    }

    @Test
    void 수상_알림에는_누가_했는지_안_나와요() throws Exception {
        long id = recipe(author);
        User admin = admin();
        Instant now = Instant.now();
        long contest = ok(sendJson(post(BASE + "/admin/contests"), Map.of("title", "겨울 대회",
                "startsAt", now.minus(1, ChronoUnit.HOURS).toString(), "endsAt", now.plus(1, ChronoUnit.HOURS).toString(),
                "voteEndsAt", now.plus(2, ChronoUnit.HOURS).toString()), admin)).data().path("id").asLong();
        ok(sendJson(put(BASE + "/recipes/" + id + "/contest"), Map.of("contestId", contest), author));
        String path = BASE + "/admin/contests/" + contest;
        ok(send(post(path + "/close"), admin));
        ok(send(post(path + "/close-vote"), admin));
        ok(sendJson(put(path + "/entries/" + id + "/award"), Map.of("award", "1등", "order", 1), admin));
        ok(send(post(path + "/announce"), admin));
        JsonNode note = notes(author).get(0);
        assertThat(note.path("kind").asString()).isEqualTo("AWARD");
        assertThat(note.path("actor").isNull()).isTrue();
    }

    @Test
    void 올리기가_도중에_실패하면_설계도도_알림도_없어요() throws Exception {
        ok(follow(fan, author.nickname()));
        // 알림까지 넣은 뒤에 실패해요
        doAnswer(call -> {
            call.callRealMethod();
            throw new IllegalStateException("도중 실패");
        }).when(notificationRepository).addNewRecipe(anyLong(), anyLong());
        int status;
        try {
            status = sendJson(post(BASE + "/recipes"), form("실패할 글"), author).status();
        } catch (jakarta.servlet.ServletException e) {
            status = 500;
        }
        assertThat(status).isEqualTo(500);
        assertThat(count("select count(*) from community.recipes where author_id = ?", author.id())).isZero();
        assertThat(stored(fan)).isZero();
    }

    // ------------------------------------------------------------ 탈퇴

    @Test
    void 탈퇴하면_양쪽_팔로우가_지워져요() throws Exception {
        ok(follow(fan, author.nickname()));
        ok(follow(author, fan.nickname()));
        ok(follow(other, author.nickname()));
        recipe(author);
        leave(fan);
        assertThat(count("select count(*) from community.member_follows where follower_id = ? or target_id = ?",
                fan.id(), fan.id())).isZero();
        assertThat(profile(author, null).path("followerCount").asInt()).isOne();
        assertThat(stored(fan)).isZero();
        recipe(author);
        assertThat(stored(fan)).isZero();

        leave(author);
        assertThat(ok(send(get(FOLLOWING), other)).data().path("items").size()).isZero();
        // 전에 받은 알림은 남고 바뀐 이름이 보여요
        assertThat(notes(other).get(0).path("actor").path("nickname").asString()).isEqualTo("탈퇴회원" + author.id());
    }

    private static void exec(Connection connection, String sql) throws Exception {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** 다른 연결에서 탈퇴처럼 회원 행을 잡아요 */
    private Connection holdUser(User user) throws Exception {
        Connection holder = dataSource.getConnection();
        holder.setAutoCommit(false);
        exec(holder, "set local lock_timeout = '5s'");
        exec(holder, "select id from orbit.users where id = " + user.id() + " for update");
        return holder;
    }

    private static void finishLeave(Connection holder, User user) throws Exception {
        exec(holder, "delete from community.community_notifications where user_id = " + user.id());
        exec(holder, "delete from community.member_follows where follower_id = " + user.id() + " or target_id = "
                + user.id());
        exec(holder, "insert into orbit.account_withdrawals (user_id, reason) values (" + user.id()
                + ", 'RARELY_USED')");
        holder.commit();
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

    @Test
    void 탈퇴하는_동안_팔로우하면_기다렸다가_거절해요() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // 상대가 탈퇴하면 404, 내가 탈퇴하면 401
            for (User leaving : List.of(author, fan)) {
                User target = leaving == author ? author : other;
                try (Connection holder = holdUser(leaving)) {
                    Future<Reply> job = pool.submit(() -> follow(fan, target.nickname()));
                    awaitLockWait(job);
                    finishLeave(holder, leaving);
                    assertThat(job.get(10, TimeUnit.SECONDS).status()).isEqualTo(leaving == author ? 404 : 401);
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("select count(*) from community.member_follows where follower_id = ?", fan.id())).isZero();
    }

    @Test
    void 팔로워가_탈퇴하는_동안_올리면_기다렸다가_그_사람만_빼요() throws Exception {
        ok(follow(fan, author.nickname()));
        ok(follow(other, author.nickname()));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection holder = holdUser(fan)) {
            Future<Long> job = pool.submit(() -> recipe(author));
            awaitLockWait(job);
            finishLeave(holder, fan);
            assertThat(job.get(10, TimeUnit.SECONDS)).isPositive();
        } finally {
            pool.shutdownNow();
        }
        assertThat(stored(fan)).isZero();
        assertThat(stored(other)).isOne();
    }

    @Test
    void 서로_팔로우한_두_사람이_함께_탈퇴해도_멈추지_않아요() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 10; i++) {
                User a = member();
                User b = member();
                ok(follow(a, b.nickname()));
                ok(follow(b, a.nickname()));
                List<Callable<Void>> both = new ArrayList<>();
                for (User user : List.of(a, b)) {
                    both.add(() -> {
                        leave(user);
                        return null;
                    });
                }
                for (Future<Void> done : pool.invokeAll(both, 30, TimeUnit.SECONDS)) {
                    done.get();
                }
                assertThat(count("select count(*) from account_withdrawals where user_id in (?, ?)", a.id(), b.id()))
                        .isEqualTo(2);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 회원을_지워도_막히지_않고_함께_지워져요() throws Exception {
        ok(follow(fan, author.nickname()));
        ok(follow(author, fan.nickname()));
        jdbc.update("delete from users where id = ?", fan.id());
        assertThat(count("select count(*) from community.member_follows where follower_id = ? or target_id = ?",
                fan.id(), fan.id())).isZero();
    }

    @Test
    void 쓰는_사람이_탈퇴하는_동안_올리면_기다렸다가_거절해요() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection holder = holdUser(author)) {
            Future<Reply> job = pool.submit(() -> sendJson(post(BASE + "/recipes"), form("탈퇴 중"), author));
            awaitLockWait(job);
            finishLeave(holder, author);
            assertThat(job.get(10, TimeUnit.SECONDS).status()).isEqualTo(401);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("select count(*) from community.recipes where author_id = ?", author.id())).isZero();
    }

    @Test
    void 닉네임을_다른_사람이_가져가도_팔로우_번호로_취소하면_그_사람은_그대로예요() throws Exception {
        String old = author.nickname();
        assertThat(profile(author, fan).path("followId").isNull()).isTrue();
        long first = ok(follow(fan, old)).data().path("followId").asLong();
        ok(follow(fan, other.nickname()));
        assertThat(profile(author, fan).path("followId").asLong()).isEqualTo(first);
        assertThat(profile(author, other).path("followId").isNull()).as("남의 번호는 안 줘요").isTrue();
        jdbc.update("update community.community_profiles set nickname = ? where user_id = ?", "n" + author.id() + "z",
                author.id());
        jdbc.update("update community.community_profiles set nickname = ? where user_id = ?", old, other.id());

        // 남의 팔로우 번호로는 못 지워요
        ok(unfollow(author, old, first));
        assertThat(followId(fan, author)).isEqualTo(first);

        assertThat(ok(unfollow(fan, old, first)).data().path("count").asLong()).isZero();
        assertThat(count("select count(*) from community.member_follows where follower_id = ? and target_id = ?",
                fan.id(), author.id())).isZero();
        assertThat(followId(fan, other)).isPositive();
        // 이미 없는 번호인데 지금 그 이름의 사람은 팔로우 중이면 지우지 않고 알려요
        assertThat(unfollow(fan, old, first).status()).isEqualTo(409);
        assertThat(followId(fan, other)).isPositive();
        ok(unfollow(fan, old));
        assertThat(ok(unfollow(fan, old, first)).data().path("on").asBoolean()).isFalse();
    }

    // ------------------------------------------------------------ 개인 정보

    @Test
    void 누가_팔로우했는지와_실명_이메일_회원_번호는_안_나와요() throws Exception {
        ok(follow(fan, author.nickname()));
        recipe(author);
        List<Reply> replies = List.of(
                send(get(BASE + "/profiles").param("nickname", author.nickname()), null),
                send(get(BASE + "/profiles").param("nickname", author.nickname()), author),
                follow(other, author.nickname()),
                unfollow(other, author.nickname()),
                send(get(FOLLOWING), fan),
                send(get(NOTES), fan),
                send(get(NOTES), author));
        for (Reply reply : replies) {
            assertThat(ok(reply).text())
                    .doesNotContain(author.email(), author.name(), fan.email(), fan.name(), fan.nickname())
                    .doesNotContain("userId", "followerId", "targetId", "authorId", "email");
        }
        JsonNode item = ok(send(get(FOLLOWING), fan)).data().path("items").get(0);
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("id", "author", "recipeCount");
        assertThat(item.path("author").propertyNames()).containsExactlyInAnyOrder("nickname", "avatar");
    }
}

package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.sql.Connection;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 커뮤니티 프로필의 공개 범위와 저장 규칙을 확인해요. ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0", "orbit.community.admin-emails= , Community-Admin@X.com "
})
class CommunityProfileDbTest {

    private static final String BASE = "/api/community";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired UserTokens tokens;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.orbit.ai.AiClient ai;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private record User(long id, String token, String nickname) {
    }

    private record Reply(int status, JsonNode body) {
        JsonNode data() {
            return body.path("data");
        }
    }

    private static final String ADMIN_EMAIL = "community-admin@x.com";

    private User owner;
    private User other;
    private User admin;

    @BeforeEach
    void setUp() throws Exception {
        owner = member();
        other = member();
        admin = admin();
    }

    /** 설정한 운영자 이메일의 회원 (한 번만 만들어요) */
    private User admin() throws Exception {
        List<Long> ids = jdbc.queryForList("select id from users where email = ?", Long.class, ADMIN_EMAIL);
        if (ids.isEmpty()) {
            long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, '운영자실명', '운영자별명') "
                    + "returning id", Long.class, ADMIN_EMAIL);
            User created = new User(id, tokens.issue(id).value(), "adminnick");
            assertThat(nickname(created, created.nickname()).status()).isEqualTo(200);
            return created;
        }
        long id = ids.get(0);
        return new User(id, tokens.issue(id).value(), "adminnick");
    }

    // ------------------------------------------------------------ 도우미

    /** 닉네임이 없는 새 회원 */
    private User newcomer() {
        int n = ++sequence;
        String email = "profile-mail-" + n + "@x.com";
        String name = "실명표식" + n;
        String orbitNickname = "오빗별명" + n;
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, email, name, orbitNickname);
        return new User(id, tokens.issue(id).value(), "pr" + n);
    }

    private User member() throws Exception {
        User user = newcomer();
        assertThat(nickname(user, user.nickname()).status()).isEqualTo(200);
        return user;
    }

    private Reply send(AbstractMockHttpServletRequestBuilder<?> request, User user) throws Exception {
        if (user != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.token());
        }
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        JsonNode body = null;
        if (response.getContentType() != null && response.getContentType().contains("json")) {
            body = json.readTree(response.getContentAsByteArray());
        }
        return new Reply(response.getStatus(), body);
    }

    private Reply sendJson(AbstractMockHttpServletRequestBuilder<?> request, String body, User user) throws Exception {
        return send(request.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8)), user);
    }

    private Reply nickname(User user, String nickname) throws Exception {
        return sendJson(put(BASE + "/me"), json.writeValueAsString(Map.of("nickname", nickname)), user);
    }

    private long insertRecipe(User author, String title, String tool) {
        long id = jdbc.queryForObject("""
                insert into community.recipes (author_id, title, site_url, tools, models)
                values (?, ?, 'https://example.com', array[?], array['m']) returning id""",
                Long.class, author.id(), title, tool);
        jdbc.update("insert into community.recipe_prompts (recipe_id, position, body) values (?, 1, 'p')", id);
        return id;
    }

    private Reply read(String path, String name, User viewer) throws Exception {
        return send(get(BASE + "/profiles" + path).param("nickname", name), viewer);
    }

    @Test
    void 이름을_합쳐서_찾고_잘못된_값은_거절해요() throws Exception {
        assertThat(read("", owner.nickname().toUpperCase(), null).status()).isEqualTo(200);
        String name = "한글" + owner.id();
        nickname(owner, name);
        assertThat(read("", java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD), null)
                .data().path("nickname").asString()).isEqualTo(name);
        nickname(owner, "..");
        assertThat(read("", "..", owner).data().path("mine").asBoolean()).isTrue();
        nickname(owner, owner.nickname());
        for (String path : List.of("", "/recipes", "/results")) {
            assertThat(send(get(BASE + "/profiles" + path), null).status()).isEqualTo(404);
            for (String bad : List.of("", "x", name, "a\0b", "a".repeat(201))) {
                assertThat(read(path, bad, null).status()).isEqualTo(404);
            }
        }
    }

    @Test
    void 캐릭터를_고르고_이름을_바꾸고_비워요() throws Exception {
        String path = BASE + "/me/avatar";
        String body = "{\"avatar\":\"alien-mint\"}";
        assertThat(sendJson(put(path), body, newcomer()).status()).isEqualTo(409);
        assertThat(sendJson(put(path), "{\"avatar\":\"unknown\"}", owner).status()).isEqualTo(400);
        for (String bad : List.of("탈퇴회원1", "탈퇴회원", "탈퇴.회원1")) {
            assertThat(nickname(owner, bad).status()).isEqualTo(400);
        }
        assertThat(sendJson(put(path), body, owner).status()).isEqualTo(200);
        assertThat(nickname(owner, "새이름" + owner.id()).data().path("avatar").asString()).isEqualTo("alien-mint");
        assertThat(sendJson(put(path), "{\"avatar\":null}", owner).data().path("avatar").isNull()).isTrue();
    }

    @Test
    void 탈퇴하면_찾거나_바꿀_수_없어요() throws Exception {
        String name = "탈퇴회원" + owner.id();
        jdbc.update("update community.community_profiles set nickname = ? where user_id = ?", name, owner.id());
        jdbc.update("insert into orbit.account_withdrawals (user_id, reason) values (?, 'REJOIN')", owner.id());
        for (String path : List.of("", "/recipes", "/results")) {
            assertThat(read(path, name, null).status()).isEqualTo(404);
        }
        assertThat(nickname(owner, owner.nickname()).status()).isEqualTo(401);
        assertThat(sendJson(put(BASE + "/me/avatar"), "{\"avatar\":\"astro-red\"}", owner).status()).isEqualTo(401);
        assertThat(jdbc.queryForObject("select nickname from community.community_profiles where user_id = ? "
                + "and avatar is null", String.class, owner.id())).isEqualTo(name);
    }

    @Test
    void 잘못된_값은_세지_않고_캐릭터는_한_시간에_서른_번까지_저장해요() throws Exception {
        String path = BASE + "/me/avatar";
        for (String bad : List.of("", "ALIEN-MINT")) {
            assertThat(sendJson(put(path), json.writeValueAsString(Map.of("avatar", bad)), owner).status()).isEqualTo(400);
        }
        String body = "{\"avatar\":\"alien-mint\"}";
        for (int i = 0; i < 30; i++) {
            assertThat(sendJson(put(path), body, owner).status()).isEqualTo(200);
        }
        assertThat(sendJson(put(path), body, owner).status()).isEqualTo(429);
    }

    private static void exec(Connection connection, String sql) throws Exception {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private Connection holdUser(User user) throws Exception {
        Connection holder = dataSource.getConnection();
        holder.setAutoCommit(false);
        exec(holder, "set local lock_timeout = '5s'");
        exec(holder, "select id from orbit.users where id = " + user.id() + " for update");
        return holder;
    }

    private void awaitLockWait(Future<?> job) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (jdbc.queryForObject("""
                    select count(*) from pg_stat_activity where datname = current_database()
                    and wait_event_type = 'Lock' and query like '%for key share%'
                    """, Long.class) > 0) {
                assertThat(job.isDone()).isFalse();
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("회원 행을 기다리지 않았어요");
    }

    @Test
    void 탈퇴하는_동안_저장하면_기다렸다가_두_요청_모두_거절해요() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        try {
            for (User user : List.of(owner, other)) {
                try (Connection holder = holdUser(user)) {
                    Future<Reply> job = pool.submit(() -> user == owner ? nickname(user, "새이름" + user.id())
                            : sendJson(put(BASE + "/me/avatar"), "{\"avatar\":\"astro-red\"}", user));
                    awaitLockWait(job);
                    exec(holder, "insert into orbit.account_withdrawals (user_id, reason) values (" + user.id() + ", 'REJOIN')");
                    exec(holder, "update community.community_profiles set nickname = '탈퇴회원" + user.id()
                            + "', avatar = null where user_id = " + user.id());
                    holder.commit();
                    assertThat(job.get(10, TimeUnit.SECONDS).status()).isEqualTo(401);
                    assertThat(jdbc.queryForObject("select nickname from community.community_profiles where user_id = ? "
                            + "and avatar is null", String.class, user.id())).isEqualTo("탈퇴회원" + user.id());
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private long award(long recipe, boolean announced) {
        long contest = jdbc.queryForObject("""
                insert into community.contests(title, starts_at, ends_at, judging, announced_at)
                values ('대회', now() - interval '2 days', now() - interval '1 day', 'ADMIN',
                        case when ? then now() end) returning id
                """, Long.class, announced);
        jdbc.update("insert into community.contest_entries(contest_id, recipe_id, author_id, award, award_order) "
                + "values (?, ?, ?, '대상', 1)", contest, recipe, owner.id());
        return contest;
    }

    @Test
    void 도구와_모델은_세_개까지_수상은_발표한_상만_순서대로_보여요() throws Exception {
        long first = insertRecipe(owner, "처음", "z");
        long second = insertRecipe(owner, "나중", "Z");
        jdbc.update("update community.recipes set tools = tools || array['b','a','c'], "
                + "models = array['f','d','e','x'] where id = ?", first);
        jdbc.update("update community.recipes set models = array['X'] where id = ?", second);
        long a = award(first, true);
        long b = award(second, true);
        long none = award(first, true);
        jdbc.update("update community.contest_entries set award = null, award_order = null where contest_id = ?", none);
        jdbc.update("update community.contests set starts_at = timestamp '2020-01-01' where id in (?, ?)", a, b);
        JsonNode profile = read("", owner.nickname(), null).data();
        assertThat(profile.path("tools").toString().toLowerCase()).isEqualTo("[\"z\",\"a\",\"b\"]");
        assertThat(profile.path("models").toString().toLowerCase()).isEqualTo("[\"x\",\"d\",\"e\"]");
        assertThat(profile.path("awards").findValues("contestId")).extracting(n -> n.asLong()).containsExactly(b, a);
        jdbc.update("update community.contests set starts_at = timestamp '2019-01-01' where id = ?", b);
        assertThat(read("", owner.nickname(), null).data().path("awards").findValues("contestId"))
                .extracting(n -> n.asLong()).containsExactly(a, b);
        for (String sort : List.of("new", "unknown")) {
            JsonNode cards = read("/recipes?sort=" + sort, owner.nickname(), null).data().path("items");
            assertThat(cards.get(0).path("id").asLong()).isEqualTo(second);
            assertThat(cards.get(1).path("id").asLong()).isEqualTo(first);
        }
    }

    private String photo(long result, int position) {
        String token = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("""
                insert into community.recipe_result_images(token,result_id,position,uploaded_by,storage_key,mime_type,size_bytes)
                values (?, ?, ?, ?, ?, 'image/png', 1)
                """, token, result, position, owner.id(), token);
        return ImageRepository.url(token);
    }

    @Test
    void 저장한_캐릭터와_첫_결과물_사진을_보여요() throws Exception {
        String avatar = "astro-white";
        assertThat(sendJson(put(BASE + "/me/avatar"), "{\"avatar\":\"astro-white\"}", owner).status()).isEqualTo(200);
        long mine = insertRecipe(owner, "내 글", "tool");
        long original = insertRecipe(other, "원본", "tool");
        jdbc.update("insert into community.recipe_comments(recipe_id,author_id,body) values (?, ?, '질문')", original, owner.id());
        long result = jdbc.queryForObject("insert into community.recipe_results(recipe_id,author_id,site_url,note) "
                + "values (?, ?, 'https://example.com', '결과') returning id", Long.class, original, owner.id());
        String path = BASE + "/recipes/" + original;
        assertThat(read("", owner.nickname(), null).data().path("avatar").asString()).isEqualTo(avatar);
        assertThat(send(get(BASE + "/me"), owner).data().path("avatar").asString()).isEqualTo(avatar);
        for (JsonNode item : List.of(read("/recipes", owner.nickname(), null).data().path("items").get(0),
                send(get(BASE + "/recipes/" + mine), null).data(),
                send(get(path + "/comments"), null).data().get(0),
                send(get(path + "/results"), null).data().path("items").get(0))) {
            assertThat(item.path("author").path("avatar").asString()).isEqualTo(avatar);
        }
        assertThat(read("/results", owner.nickname(), null).data().path("items").get(0).path("imageUrl").isNull()).isTrue();
        photo(result, 2);
        String cover = photo(result, 1);
        assertThat(read("/results", owner.nickname(), null).data().path("items").get(0).path("imageUrl").asString())
                .isEqualTo(cover);
    }

    @Test
    void 누구에게나_공개한_글과_발표한_상만_보여요() throws Exception {
        long first = insertRecipe(owner, "첫 글", "Tool");
        long second = insertRecipe(owner, "둘째 글", "tool");
        long hidden = insertRecipe(owner, "비공개", "비공개");
        award(first, true);
        award(second, false);
        award(hidden, true);
        jdbc.update("update community.recipes set hidden_at = now(), models = array['비공개'] where id = ?", hidden);
        for (long id : List.of(first, first, second, hidden)) {
            jdbc.update("insert into community.recipe_follows(recipe_id,user_id,team_id,milestone_id,task_count) "
                    + "values (?, ?, 0, 0, 0)", id, other.id());
        }
        for (long id : List.of(first, hidden)) {
            jdbc.update("insert into community.recipe_likes(recipe_id,user_id) values (?, ?)", id, other.id());
        }
        for (int i = 0; i < 5; i++) {
            long id = insertRecipe(other, i == 0 ? "원본" : "비공개", "tool");
            if (i == 1) {
                jdbc.update("update community.recipes set hidden_at = now() where id = ?", id);
            }
            jdbc.update("""
                    insert into community.recipe_results(recipe_id,author_id,site_url,note,hidden_at,deleted_at)
                    values (?, ?, 'https://example.com', '결과', case when ? then now() end, case when ? then now() end)
                    """, id, owner.id(), i == 2 || i == 3, i >= 3);
        }
        for (User viewer : new User[] {null, owner, other, admin}) {
            JsonNode profile = read("", owner.nickname(), viewer).data();
            assertThat(profile.toString()).doesNotContain("비공개");
            assertThat(profile.path("recipeCount").asInt()).isEqualTo(2);
            assertThat(profile.path("resultCount").asInt()).isOne();
            assertThat(profile.path("mine").asBoolean()).isEqualTo(viewer == owner);
            assertThat(profile.path("tools").size()).isOne();
            assertThat(profile.path("awards").size()).isOne();
            assertThat(profile.path("awards").get(0).path("recipeId").asLong()).isEqualTo(first);
            JsonNode cards = read("/recipes?sort=popular", owner.nickname(), viewer).data().path("items");
            assertThat(cards.size()).isEqualTo(2);
            assertThat(cards.get(0).path("id").asLong()).isEqualTo(first);
            assertThat(cards.toString()).doesNotContain("비공개");
            assertThat(profile.path("likeCount").asLong()).isEqualTo(1)
                    .isEqualTo(cards.get(0).path("likeCount").asLong() + cards.get(1).path("likeCount").asLong());
            assertThat(profile.path("launchCount").asLong()).isEqualTo(2)
                    .isEqualTo(cards.get(0).path("followerCount").asLong() + cards.get(1).path("followerCount").asLong());
            JsonNode results = read("/results", owner.nickname(), viewer).data().path("items");
            assertThat(results.size()).isOne();
            assertThat(results.get(0).path("recipeTitle").asString()).isEqualTo("원본");
        }
    }

    @Test
    void 스물다섯_개를_쪽으로_나눠요() throws Exception {
        for (int i = 0; i < 25; i++) {
            insertRecipe(owner, "글" + i, "tool");
            long id = insertRecipe(other, "원본" + i, "tool");
            jdbc.update("insert into community.recipe_results(recipe_id,author_id,site_url,note) "
                    + "values (?, ?, 'https://example.com', '결과')", id, owner.id());
        }
        for (String path : List.of("/recipes", "/results")) {
            int size = path.equals("/recipes") ? 24 : 12;
            for (int page = 0; page <= 24 / size; page++) {
                JsonNode data = read(path + "?page=" + page, owner.nickname(), null).data();
                assertThat(data.path("items").size()).isEqualTo(Math.min(size, 25 - page * size));
                assertThat(data.path("hasNext").asBoolean()).isEqualTo(page < 24 / size);
            }
            assertThat(read(path + "?page=-1", owner.nickname(), null).status()).isEqualTo(400);
            assertThat(read(path + "?page=10001", owner.nickname(), null).status()).isEqualTo(400);
        }
    }
}

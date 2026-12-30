package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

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
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 커뮤니티 API 를 진짜 DB 로 확인해요 (설계 8장). ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0", "orbit.community.admin-emails= , Community-Admin@X.com "
})
class CommunityDbTest {

    private static final String KEY = "ghp_" + "a1B2c3D4e5".repeat(4);
    private static final String BASE = "/api/community";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.orbit.ai.AiClient ai;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private record User(long id, String token, String nickname, String email, String name, String orbitNickname) {
    }

    private record Reply(int status, JsonNode body, MockHttpServletResponse response) {
        JsonNode data() {
            return body.path("data");
        }

        String code() {
            return body.path("error").path("code").asString();
        }

        List<String> fields() {
            List<String> out = new ArrayList<>();
            body.path("error").path("fields").forEach(f -> out.add(f.path("field").asString()));
            return out;
        }

        String text() {
            return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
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
            User created = new User(id, tokens.issue(id).value(), "adminnick", ADMIN_EMAIL, "운영자실명", "운영자별명");
            assertThat(nickname(created, created.nickname()).status()).isEqualTo(200);
            return created;
        }
        long id = ids.get(0);
        return new User(id, tokens.issue(id).value(), "adminnick", ADMIN_EMAIL, "운영자실명", "운영자별명");
    }

    // ------------------------------------------------------------ 도우미

    /** 닉네임이 없는 새 회원 */
    private User newcomer() {
        int n = ++sequence;
        String email = "private-mail-" + n + "@x.com";
        String name = "실명표식" + n;
        String orbitNickname = "오빗별명" + n;
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, email, name, orbitNickname);
        return new User(id, tokens.issue(id).value(), "c" + n, email, name, orbitNickname);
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
        return new Reply(response.getStatus(), body, response);
    }

    private Reply sendJson(AbstractMockHttpServletRequestBuilder<?> request, String body, User user) throws Exception {
        return send(request.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8)), user);
    }

    private Reply nickname(User user, String nickname) throws Exception {
        return sendJson(put(BASE + "/me"), json.writeValueAsString(Map.of("nickname", nickname)), user);
    }

    /** 필수 칸만 채운 form */
    private static Map<String, Object> form() {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", "점심 뽑기");
        form.put("category", "APP");
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("prompts", List.of(Map.of("body", "만들어 줘")));
        return form;
    }

    private static Map<String, Object> form(String key, Object value) {
        Map<String, Object> form = form();
        form.put(key, value);
        return form;
    }

    private Reply create(Map<String, Object> form, User user) throws Exception {
        return sendJson(post(BASE + "/recipes"), json.writeValueAsString(form), user);
    }

    private long recipe(Map<String, Object> form, User user) throws Exception {
        Reply reply = create(form, user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("id").asLong();
    }

    private Reply update(long id, Map<String, Object> form, User user) throws Exception {
        return sendJson(put(BASE + "/recipes/" + id), json.writeValueAsString(form), user);
    }

    private Reply detail(long id, User user) throws Exception {
        return send(get(BASE + "/recipes/" + id), user);
    }

    private Reply ask(long id, String body, Long parentId, User user) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("body", body);
        form.put("parentId", parentId);
        return sendJson(post(BASE + "/recipes/" + id + "/comments"), json.writeValueAsString(form), user);
    }

    private Reply comments(long id, User user) throws Exception {
        return send(get(BASE + "/recipes/" + id + "/comments"), user);
    }

    private Reply upload(byte[] bytes, User user) throws Exception {
        return send(multipart(BASE + "/images")
                .file(new MockMultipartFile("file", "a.bin", "application/octet-stream", bytes)), user);
    }

    private String image(byte[] bytes, User user) throws Exception {
        Reply reply = upload(bytes, user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("token").asString();
    }

    private Reply view(String token) throws Exception {
        return send(get(BASE + "/images/" + token), null);
    }

    private static byte[] picture(String format) throws Exception {
        var out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), format, out)).isTrue();
        return out.toByteArray();
    }

    private static byte[] png() throws Exception {
        return picture("png");
    }

    private static byte[] gif(int width, int height) {
        return new byte[] {'G', 'I', 'F', '8', '9', 'a', (byte) width, (byte) (width >> 8), (byte) height,
                (byte) (height >> 8), 0, 0, 0, ';'};
    }

    private String keyOf(String token) {
        return jdbc.queryForObject("select storage_key from community.recipe_images where token = ?", String.class, token);
    }

    private boolean stored(String storageKey) {
        return count("select count(*) from file_blobs where storage_key = ?", storageKey) == 1;
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    /** 횟수 제한을 타지 않게 DB 에 바로 넣어요 */
    private long insertRecipe(User author, String title, String tool) {
        long id = jdbc.queryForObject("""
                insert into community.recipes (author_id, title, site_url, tools, models)
                values (?, ?, 'https://example.com', array[?], array['m']) returning id""",
                Long.class, author.id(), title, tool);
        jdbc.update("insert into community.recipe_prompts (recipe_id, position, body) values (?, 1, 'p')", id);
        return id;
    }

    /** 좋아요를 DB 에 바로 넣어요. daysAgo 만큼 과거로 */
    private void insertLike(long recipeId, User who, int daysAgo) {
        jdbc.update("insert into community.recipe_likes (recipe_id, user_id, created_at)"
                + " values (?, ?, now() - make_interval(days => ?))", recipeId, who.id(), daysAgo);
    }

    /** 발사 기록을 DB 에 바로 넣어요 (팀 · 마일스톤 번호는 아무 숫자) */
    private void insertFollow(Long recipeId, User who, int daysAgo) {
        jdbc.update("insert into community.recipe_follows (recipe_id, user_id, team_id, milestone_id, task_count,"
                + " created_at) values (?, ?, 1, 1, 0, now() - make_interval(days => ?))",
                recipeId, who.id(), daysAgo);
    }

    private void hide(long id) {
        jdbc.update("update community.recipes set hidden_at = now() where id = ?", id);
    }

    private List<Long> listed(String query, User user) throws Exception {
        Reply reply = send(get(BASE + "/recipes" + query), user);
        assertThat(reply.status()).isEqualTo(200);
        List<Long> ids = new ArrayList<>();
        reply.data().path("items").forEach(card -> ids.add(card.path("id").asLong()));
        return ids;
    }

    private List<Long> search(String q) throws Exception {
        Reply reply = send(get(BASE + "/recipes").param("q", q), null);
        assertThat(reply.status()).isEqualTo(200);
        List<Long> ids = new ArrayList<>();
        reply.data().path("items").forEach(card -> ids.add(card.path("id").asLong()));
        return ids;
    }

    private static <T> List<T> together(List<Callable<T>> tasks) throws Exception {
        var pool = Executors.newFixedThreadPool(tasks.size());
        try {
            var barrier = new CyclicBarrier(tasks.size());
            var futures = tasks.stream().map(task -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return task.call();
            })).toList();
            List<T> out = new ArrayList<>();
            for (var future : futures) {
                out.add(future.get(30, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------ 마이그레이션

    @Test
    void V73_은_V72_다음에_적용돼요() {
        List<String> versions = jdbc.queryForList("select version from public.flyway_schema_history "
                + "where success order by installed_rank", String.class);
        assertThat(versions.indexOf("73")).isGreaterThan(versions.indexOf("72")).isPositive();
    }

    // ------------------------------------------------------------ 올리기 → 목록 → 상세 → 고치기 → 지우기

    @Test
    void 올리고_보고_고치고_지워요() throws Exception {
        String tool = "tool-" + (++sequence);
        String first = image(png(), owner);
        String second = image(png(), owner);
        Map<String, Object> form = form();
        form.put("title", "  동아리 회비  ");
        form.put("siteUrl", " HTTPS://한글주소.kr/길 ");
        form.put("repoUrl", "");
        form.put("tools", List.of(" " + tool + " ", tool.toUpperCase(), "Cursor", " "));
        form.put("stacks", List.of("React", "react"));
        form.put("effort", "HIGH");
        form.put("plan", "SUBSCRIPTION");
        form.put("experience", "SOME");
        form.put("promptCount", 84);
        form.put("costNote", "  ");
        form.put("workflow", "  1. 들여쓰기\n2. 둘째   \n\n");
        form.put("prompts", List.of(Map.of("body", "  첫째\n", "resultNote", "화면"), Map.of("body", "둘째")));
        form.put("setups", List.of(Map.of("kind", "MCP", "name", " postgres ", "content", "{}", "url",
                "http://example.com/mcp"), Map.of("kind", "SKILL", "name", "검수")));
        form.put("imageTokens", List.of(second, first, second));
        long id = recipe(form, owner);

        JsonNode d = detail(id, owner).data();
        assertThat(d.path("title").asString()).isEqualTo("동아리 회비");
        assertThat(d.path("siteUrl").asString()).isEqualTo("HTTPS://한글주소.kr/길");
        assertThat(d.path("repoUrl").isNull()).isTrue();
        assertThat(d.path("costNote").isNull()).isTrue();
        assertThat(d.path("workflow").asString()).isEqualTo("  1. 들여쓰기\n2. 둘째");
        assertThat(d.path("tools").toString()).isEqualTo("[\"" + tool + "\",\"Cursor\"]");
        assertThat(d.path("stacks").toString()).isEqualTo("[\"React\"]");
        assertThat(d.path("promptCount").asInt()).isEqualTo(84);
        assertThat(d.path("prompts").size()).isEqualTo(2);
        assertThat(d.path("prompts").get(0).path("body").asString()).isEqualTo("  첫째");
        assertThat(d.path("prompts").get(1).path("resultNote").isNull()).isTrue();
        assertThat(d.path("setups").get(0).path("name").asString()).isEqualTo("postgres");
        assertThat(d.path("setups").get(1).path("url").isNull()).isTrue();
        assertThat(d.path("images").size()).isEqualTo(2);
        assertThat(d.path("images").get(0).path("token").asString()).isEqualTo(second);
        assertThat(d.path("images").get(0).path("url").asString()).isEqualTo(BASE + "/images/" + second);
        assertThat(d.path("author").toString()).isEqualTo("{\"nickname\":\"" + owner.nickname() + "\",\"avatar\":null}");
        assertThat(d.path("mine").asBoolean()).isTrue();
        assertThat(d.path("hidden").asBoolean()).isFalse();
        assertThat(d.path("createdAt").asString()).endsWith("Z");

        send(put(BASE + "/recipes/" + id + "/like"), other);
        send(put(BASE + "/recipes/" + id + "/save"), other);
        ask(id, "질문", null, other);
        JsonNode card = send(get(BASE + "/recipes?tool=" + tool), other).data().path("items").get(0);
        assertThat(card.path("id").asLong()).isEqualTo(id);
        assertThat(card.path("coverUrl").asString()).isEqualTo(BASE + "/images/" + second);
        assertThat(card.path("promptItemCount").asInt()).isEqualTo(2);
        assertThat(card.path("mcpCount").asInt()).isEqualTo(1);
        assertThat(card.path("skillCount").asInt()).isEqualTo(1);
        assertThat(card.path("likeCount").asInt()).isEqualTo(1);
        assertThat(card.path("saveCount").asInt()).isEqualTo(1);
        assertThat(card.path("commentCount").asInt()).isEqualTo(1);
        assertThat(card.path("liked").asBoolean()).isTrue();
        assertThat(card.path("saved").asBoolean()).isTrue();
        assertThat(send(get(BASE + "/recipes?tool=" + tool), null).data().path("items").get(0).path("liked")
                .asBoolean()).isFalse();

        // 통째로 바꿔요: 사진 하나를 빼고 순서를 바꿔요
        String removedKey = keyOf(second);
        String keptKey = keyOf(first);
        String third = image(png(), owner);
        Map<String, Object> next = form("title", "바뀐 제목");
        next.put("imageTokens", List.of(third, first));
        assertThat(update(id, next, owner).data().path("id").asLong()).isEqualTo(id);
        JsonNode changed = detail(id, owner).data();
        assertThat(changed.path("title").asString()).isEqualTo("바뀐 제목");
        assertThat(changed.path("prompts").size()).isEqualTo(1);
        assertThat(changed.path("setups").size()).isZero();
        assertThat(changed.path("images").get(0).path("token").asString()).isEqualTo(third);
        assertThat(changed.path("images").get(1).path("token").asString()).isEqualTo(first);
        assertThat(changed.path("likeCount").asInt()).isEqualTo(1);
        assertThat(view(second).status()).isEqualTo(404);
        assertThat(stored(removedKey)).isFalse();
        assertThat(stored(keptKey)).isTrue();

        String thirdKey = keyOf(third);
        assertThat(send(delete(BASE + "/recipes/" + id), owner).status()).isEqualTo(200);
        assertThat(detail(id, owner).status()).isEqualTo(404);
        assertThat(view(first).status()).isEqualTo(404);
        assertThat(stored(keptKey)).isFalse();
        assertThat(stored(thirdKey)).isFalse();
        assertThat(count("select count(*) from community.recipe_likes where recipe_id = ?", id)).isZero();
        assertThat(count("select count(*) from community.recipe_comments where recipe_id = ?", id)).isZero();
    }

    @Test
    void 필수_칸이_빠지면_칸마다_알려_줘요() throws Exception {
        Reply empty = sendJson(post(BASE + "/recipes"), "{}", owner);
        assertThat(empty.status()).isEqualTo(400);
        assertThat(empty.code()).isEqualTo("INVALID_INPUT");
        assertThat(empty.fields()).containsExactlyInAnyOrder("title", "category", "tools", "models", "prompts", "siteUrl");
        JsonNode one = empty.body().path("error").path("fields").get(0);
        assertThat(one.path("reason").asString()).isNotBlank();
        assertThat(one.size()).isEqualTo(2);

        Map<String, Object> bad = form();
        bad.put("title", "   ");
        bad.put("siteUrl", "javascript:alert(1)");
        bad.put("repoUrl", "https://a b");
        bad.put("effort", "HUGE");
        bad.put("plan", "free");
        bad.put("experience", "NONE");
        bad.put("promptCount", 0);
        bad.put("prompts", List.of(Map.of("body", "ok"), Map.of("body", "  \n ")));
        bad.put("setups", List.of(Map.of("kind", "MCP", "name", "a"), Map.of("kind", "MCP", "name", "b"),
                Map.of("kind", "VIRUS", "url", "ftp://x.com"), Map.of("name", "c")));
        assertThat(create(bad, owner).fields()).containsExactlyInAnyOrder("title", "siteUrl", "repoUrl", "effort",
                "plan", "experience", "promptCount", "prompts[1].body", "setups[2].kind", "setups[2].name",
                "setups[2].url", "setups[3].kind");

        // 결과물: 링크도 사진도 없으면 안 되고, 하나만 있으면 돼요
        Map<String, Object> nothing = form();
        for (String port : List.of(":abc", ":65536", ":99999999999", ":80:80", ":-1")) {
            assertThat(RecipeForms.isLink("https://example.com" + port + "/")).as(port).isFalse();
            assertThat(RecipeForms.isLink("https://[::1]" + port)).as(port).isFalse();
        }
        for (String url : List.of("https://example.com:8080/a:b", "https://example.com:", "https://a:b@example.com:0",
                "https://[::1]:65535/", "http://한글.kr:00080")) {
            assertThat(RecipeForms.isLink(url)).as(url).isTrue();
        }
        nothing.remove("siteUrl");
        assertThat(create(nothing, owner).fields()).containsExactly("siteUrl");
        nothing.put("repoUrl", "https://example.com/repo");
        assertThat(create(nothing, owner).status()).isEqualTo(200);
        nothing.remove("repoUrl");
        nothing.put("imageTokens", List.of(image(png(), owner)));
        assertThat(create(nothing, owner).status()).isEqualTo(200);
    }

    @Test
    void 길이와_개수와_빈_항목() throws Exception {
        Map<String, Object> bad = form();
        bad.put("title", "가".repeat(81));
        bad.put("tools", Arrays.asList("a", null, "x".repeat(41)));
        bad.put("models", List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"));
        bad.put("prompts", Arrays.asList(Map.of("body", "a".repeat(10001)), null));
        bad.put("setups", List.of(Map.of("kind", "MCP", "name", "n", "content", "a".repeat(30001))));
        bad.put("imageTokens", Arrays.asList((String) null));
        assertThat(create(bad, owner).fields()).containsExactlyInAnyOrder("title", "tools[1]", "tools[2]", "models",
                "prompts[0].body", "prompts[1]", "setups[0].content", "imageTokens");
        assertThat(create(form("imageTokens", java.util.Collections.nCopies(9, "a".repeat(32))), owner).fields())
                .containsExactly("imageTokens");
        // 이모지는 한 글자로 세요
        assertThat(create(form("title", "😀".repeat(80)), owner).status()).isEqualTo(200);
        // 숫자 칸에 글자
        assertThat(create(form("promptCount", "많이"), owner).status()).isEqualTo(400);
        assertThat(sendJson(post(BASE + "/recipes"), "{", owner).code()).isEqualTo("INVALID_JSON");
        assertThat(sendJson(post(BASE + "/recipes"), "null", owner).status()).isEqualTo(400);
    }

    @Test
    void NUL_과_짝_없는_서로게이트는_400() throws Exception {
        long id = recipe(form(), owner);
        for (String bad : new String[] {"a\\u0000b", "a\\ud800b", "a\\udc00", "\\ud800"}) {
            String body = "{\"title\":\"" + bad + "\",\"tools\":[\"" + bad + "\"]}";
            Reply created = sendJson(post(BASE + "/recipes"), body, owner);
            assertThat(created.status()).as(bad).isEqualTo(400);
            assertThat(created.fields()).containsExactlyInAnyOrder("title", "tools[0]");
            assertThat(sendJson(post(BASE + "/secret-check"), body, owner).status()).isEqualTo(400);
            assertThat(sendJson(put(BASE + "/recipes/" + id), body, owner).status()).isEqualTo(400);
            assertThat(sendJson(post(BASE + "/recipes/" + id + "/comments"), "{\"body\":\"" + bad + "\"}", owner)
                    .fields()).containsExactly("body");
            assertThat(sendJson(put(BASE + "/me"), "{\"nickname\":\"" + bad + "\"}", owner).fields())
                    .containsExactly("nickname");
        }
        assertThat(send(get(BASE + "/recipes").param("q", "a\u0000"), null).status()).isEqualTo(400);
        assertThat(send(get(BASE + "/recipes").param("tool", "a\u0000"), null).status()).isEqualTo(400);
    }

    // ------------------------------------------------------------ 로그인

    @Test
    void 로그인_없이_읽기는_되고_쓰기는_401() throws Exception {
        String token = image(png(), owner);
        long id = recipe(form("imageTokens", List.of(token)), owner);
        long question = ask(id, "질문", null, other).data().path("id").asLong();

        assertThat(send(get(BASE + "/recipes"), null).status()).isEqualTo(200);
        assertThat(detail(id, null).data().path("mine").asBoolean()).isFalse();
        assertThat(comments(id, null).data().get(0).path("mine").asBoolean()).isFalse();
        Reply shown = view(token);
        assertThat(shown.status()).isEqualTo(200);
        assertThat(shown.response().getContentType()).isEqualTo("image/png");
        assertThat(shown.response().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(shown.response().getHeader("Content-Security-Policy")).isEqualTo("sandbox");
        assertThat(shown.response().getHeader("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
        assertThat(shown.response().getHeader("Content-Disposition")).isEqualTo("inline");
        assertThat(shown.response().getHeader("Cache-Control")).isEqualTo("max-age=300, private");

        String form = json.writeValueAsString(form());
        List<Reply> writes = List.of(
                sendJson(post(BASE + "/recipes"), form, null),
                sendJson(put(BASE + "/recipes/" + id), form, null),
                send(delete(BASE + "/recipes/" + id), null),
                send(put(BASE + "/recipes/" + id + "/like"), null),
                send(delete(BASE + "/recipes/" + id + "/like"), null),
                send(put(BASE + "/recipes/" + id + "/save"), null),
                send(delete(BASE + "/recipes/" + id + "/save"), null),
                ask(id, "질문", null, null),
                send(delete(BASE + "/comments/" + question), null),
                upload(png(), null),
                sendJson(post(BASE + "/secret-check"), form, null),
                sendJson(post(BASE + "/ai-check"), form, null),
                sendJson(put(BASE + "/me/avatar"), "{}", null),
                send(get(BASE + "/me"), null),
                sendJson(put(BASE + "/me"), "{\"nickname\":\"누구\"}", null),
                send(get(BASE + "/me/recipes"), null),
                send(get(BASE + "/me/saved"), null),
                send(put(BASE + "/profiles/follow?nickname=x"), null),
                send(delete(BASE + "/profiles/follow?nickname=x"), null),
                send(get(BASE + "/me/following"), null),
                sendJson(post(BASE + "/recipes/" + id + "/report"), "{\"reason\":\"SPAM\"}", null),
                sendJson(post(BASE + "/comments/" + question + "/report"), "{\"reason\":\"SPAM\"}", null));
        assertThat(writes).extracting(Reply::status).containsOnly(401);
        assertThat(adminCalls(id, question, null)).extracting(Reply::status).containsOnly(401);

        assertThat(detail(999_999_999L, null).status()).isEqualTo(404);
        assertThat(send(get(BASE + "/recipes/abc"), null).status()).isEqualTo(400);
        assertThat(view("f".repeat(32)).status()).isEqualTo(404);
        assertThat(view("nope").status()).isEqualTo(404);
    }

    // ------------------------------------------------------------ 남의 것

    @Test
    void 오래된_설계도를_저장해도_글과_사진이_남아요() throws Exception {
        long id = recipe(form(), owner);
        String base = detail(id, owner).data().path("updatedAt").asString();
        String token = image(png(), owner);
        Map<String, Object> first = form("baseUpdatedAt", base);
        first.put("imageTokens", List.of(token));
        first.put("title", "먼저 고친 글");
        assertThat(update(id, first, owner).status()).isEqualTo(200);
        Reply stale = update(id, form("baseUpdatedAt", base), owner);
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("COMMUNITY_EDIT_CONFLICT");
        JsonNode saved = detail(id, owner).data();
        assertThat(saved.path("title").asString()).isEqualTo("먼저 고친 글");
        assertThat(saved.path("images").get(0).path("token").asString()).isEqualTo(token);
        assertThat(stored(keyOf(token))).isTrue();
        assertThat(update(id, form(), owner).status()).isEqualTo(200);
    }

    @Test
    void 남의_글과_남의_사진은_못_건드려요() throws Exception {
        long id = recipe(form(), owner);
        assertThat(update(id, form(), other).status()).isEqualTo(403);
        // 남의 글인지를 내용 검사보다 먼저 봐요
        assertThat(sendJson(put(BASE + "/recipes/" + id), "{}", other).status()).isEqualTo(403);
        assertThat(send(delete(BASE + "/recipes/" + id), other).status()).isEqualTo(403);
        long question = ask(id, "질문", null, other).data().path("id").asLong();
        assertThat(send(delete(BASE + "/comments/" + question), owner).status()).isEqualTo(403);

        String mine = image(png(), owner);
        Reply stolen = create(form("imageTokens", List.of(mine)), other);
        assertThat(stolen.status()).isEqualTo(400);
        assertThat(stolen.fields()).containsExactly("imageTokens");
        assertThat(count("select count(*) from community.recipes where author_id = ?", other.id())).isZero();
        assertThat(create(form("imageTokens", List.of("f".repeat(32))), other).status()).isEqualTo(400);
        // 붙기 전 사진은 주소로도 안 열려요
        assertThat(view(mine).status()).isEqualTo(404);

        // 내 다른 글에 이미 붙은 사진도 안 돼요. 실패하면 모두 되돌려요
        recipe(form("imageTokens", List.of(mine)), owner);
        String fresh = image(png(), owner);
        Map<String, Object> next = form("title", "바뀌면 안 돼요");
        next.put("imageTokens", List.of(fresh, mine));
        assertThat(update(id, next, owner).fields()).containsExactly("imageTokens");
        assertThat(detail(id, owner).data().path("title").asString()).isEqualTo("점심 뽑기");
        assertThat(count("select count(*) from community.recipe_images where token = ? and recipe_id is null", fresh))
                .isEqualTo(1);
    }

    // ------------------------------------------------------------ 숨긴 글

    @Test
    void 숨긴_글은_남에게_모든_주소가_404() throws Exception {
        String tool = "hidden-" + (++sequence);
        String token = image(png(), owner);
        Map<String, Object> form = form("tools", List.of(tool));
        form.put("imageTokens", List.of(token));
        long id = recipe(form, owner);
        long question = ask(id, "숨기기 전 질문", null, other).data().path("id").asLong();
        send(put(BASE + "/recipes/" + id + "/save"), other);
        send(put(BASE + "/recipes/" + id + "/save"), owner);
        hide(id);

        for (User who : new User[] {other, null}) {
            assertThat(detail(id, who).status()).isEqualTo(404);
            assertThat(comments(id, who).status()).isEqualTo(404);
            assertThat(listed("?tool=" + tool, who)).isEmpty();
        }
        String body = json.writeValueAsString(form());
        List<Reply> blocked = List.of(
                sendJson(put(BASE + "/recipes/" + id), body, other),
                sendJson(put(BASE + "/recipes/" + id), "{}", other),
                send(delete(BASE + "/recipes/" + id), other),
                send(put(BASE + "/recipes/" + id + "/like"), other),
                send(delete(BASE + "/recipes/" + id + "/like"), other),
                send(put(BASE + "/recipes/" + id + "/save"), other),
                send(delete(BASE + "/recipes/" + id + "/save"), other),
                ask(id, "새 질문", null, other),
                ask(id, "", null, other),
                ask(id, "답글", question, other),
                send(delete(BASE + "/comments/" + question), other),
                sendJson(post(BASE + "/recipes/" + id + "/report"), "{\"reason\":\"SPAM\"}", other),
                sendJson(post(BASE + "/recipes/" + id + "/report"), "{}", other),
                sendJson(post(BASE + "/recipes/" + id + "/report"), "{\"reason\":\"SPAM\"}", admin),
                sendJson(post(BASE + "/comments/" + question + "/report"), "{\"reason\":\"SPAM\"}", other),
                sendJson(post(BASE + "/comments/" + question + "/report"), "{}", other),
                view(token));
        assertThat(blocked).extracting(Reply::status).containsOnly(404);
        assertThat(send(get(BASE + "/me/saved"), other).text()).doesNotContain(tool);

        // 쓴 사람: 상세는 보이고, 사진과 목록에는 안 나와요
        Reply mine = detail(id, owner);
        assertThat(mine.status()).isEqualTo(200);
        assertThat(mine.data().path("hidden").asBoolean()).isTrue();
        assertThat(comments(id, owner).status()).isEqualTo(200);
        assertThat(view(token).status()).isEqualTo(404);
        assertThat(send(get(BASE + "/images/" + token), owner).status()).isEqualTo(404);
        assertThat(listed("?tool=" + tool, owner)).isEmpty();
        assertThat(send(get(BASE + "/me/saved"), owner).text()).doesNotContain(tool);
        // 고쳐도 숨김은 안 풀려요
        assertThat(update(id, form, owner).status()).isEqualTo(200);
        assertThat(detail(id, other).status()).isEqualTo(404);
        assertThat(send(delete(BASE + "/recipes/" + id), owner).status()).isEqualTo(200);
    }

    // ------------------------------------------------------------ 개인 정보

    @Test
    void 어떤_응답에도_이메일_실명_회원_번호가_없어요() throws Exception {
        String tool = "privacy-" + (++sequence);
        String token = image(png(), owner);
        Map<String, Object> form = form("tools", List.of(tool));
        form.put("imageTokens", List.of(token));
        List<Reply> replies = new ArrayList<>();
        replies.add(create(form, owner));
        long id = replies.getFirst().data().path("id").asLong();
        long original = insertRecipe(other, "원본", tool);
        jdbc.update("insert into community.recipe_results(recipe_id,author_id,site_url,note) "
                + "values (?, ?, 'https://example.com', '결과')", original, owner.id());
        Reply question = ask(id, "질문", null, other);
        replies.add(question);
        replies.add(ask(id, "답글", question.data().path("id").asLong(), owner));
        replies.add(send(put(BASE + "/profiles/follow").param("nickname", owner.nickname()), other));
        for (User who : new User[] {null, other, owner}) {
            replies.add(send(get(BASE + "/recipes"), who));
            replies.add(send(get(BASE + "/recipes?sort=popular&tool=" + tool), who));
            replies.add(send(get(BASE + "/recipes?q=" + tool), who));
            for (String path : List.of("/profiles", "/profiles/recipes", "/profiles/results")) {
                Reply profile = send(get(BASE + path).param("nickname", owner.nickname()), who);
                assertThat(profile.status()).isEqualTo(200);
                if (!path.equals("/profiles")) {
                    assertThat(profile.data().path("items").size()).isPositive();
                }
                replies.add(profile);
            }
            replies.add(detail(id, who));
            replies.add(comments(id, who));
            replies.add(view(token));
            if (who != null) {
                // 내 설계도에는 좋아요를 누를 수 없어요
                if (who != owner) {
                    replies.add(send(put(BASE + "/recipes/" + id + "/like"), who));
                }
                replies.add(send(put(BASE + "/recipes/" + id + "/save"), who));
                replies.add(send(get(BASE + "/me"), who));
                replies.add(send(get(BASE + "/me/recipes"), who));
                replies.add(send(get(BASE + "/me/saved"), who));
                replies.add(send(get(BASE + "/me/following"), who));
            }
        }
        assertThat(replies).extracting(Reply::status).containsOnly(200);
        for (Reply reply : replies) {
            assertThat(reply.text())
                    .doesNotContain(owner.email(), owner.name(), owner.orbitNickname())
                    .doesNotContain(other.email(), other.name(), other.orbitNickname())
                    .doesNotContain("userId", "authorId", "user_id", "author_id", "email");
            if (reply.body() != null) {
                reply.body().findValues("author").stream().filter(a -> !a.isNull())
                        .forEach(a -> assertThat(a.propertyNames()).containsExactlyInAnyOrder("nickname", "avatar"));
            }
        }
    }

    // ------------------------------------------------------------ 좋아요·저장

    @Test
    void 좋아요는_두_번_눌러도_동시에_눌러도_하나() throws Exception {
        long id = recipe(form(), owner);
        String like = BASE + "/recipes/" + id + "/like";
        assertThat(send(put(like), other).data().toString()).isEqualTo("{\"on\":true,\"count\":1}");
        assertThat(send(put(like), other).data().toString()).isEqualTo("{\"on\":true,\"count\":1}");
        assertThat(send(delete(like), other).data().toString()).isEqualTo("{\"on\":false,\"count\":0}");
        assertThat(send(delete(like), other).data().toString()).isEqualTo("{\"on\":false,\"count\":0}");

        List<Callable<Integer>> presses = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            presses.add(() -> send(put(like), other).status());
            presses.add(() -> send(put(BASE + "/recipes/" + id + "/save"), other).status());
        }
        assertThat(together(presses)).containsOnly(200);
        assertThat(count("select count(*) from community.recipe_likes where recipe_id = ?", id)).isEqualTo(1);
        assertThat(count("select count(*) from community.recipe_saves where recipe_id = ?", id)).isEqualTo(1);
        // 닉네임 없이도 돼요
        User quiet = newcomer();
        assertThat(send(put(like), quiet).data().path("count").asInt()).isEqualTo(2);
    }

    @Test
    void 내_설계도에는_좋아요를_누를_수_없고_저장과_취소는_돼요() throws Exception {
        long id = recipe(form(), owner);
        String like = BASE + "/recipes/" + id + "/like";
        assertThat(send(put(like), other).data().toString()).isEqualTo("{\"on\":true,\"count\":1}");

        Reply mine = send(put(like), owner);
        assertThat(mine.status()).isEqualTo(400);
        assertThat(mine.code()).isEqualTo("INVALID_INPUT");
        assertThat(mine.text()).contains("내 설계도에는 좋아요를 누를 수 없어요");
        assertThat(count("select count(*) from community.recipe_likes where recipe_id = ?", id)).isEqualTo(1);
        assertThat(detail(id, other).data().path("likeCount").asInt()).isEqualTo(1);

        assertThat(send(put(BASE + "/recipes/" + id + "/save"), owner).data().toString())
                .isEqualTo("{\"on\":true,\"count\":1}");

        // 예전에 눌러 둔 좋아요는 지울 수 있어요
        jdbc.update("insert into community.recipe_likes (recipe_id, user_id) values (?, ?)", id, owner.id());
        assertThat(send(delete(like), owner).data().toString()).isEqualTo("{\"on\":false,\"count\":1}");
        assertThat(send(delete(like), owner).data().toString()).isEqualTo("{\"on\":false,\"count\":1}");
    }

    @Test
    void 누르는_사이_지워진_글은_404() throws Exception {
        for (int round = 0; round < 5; round++) {
            long id = insertRecipe(owner, "지워질 글", "gone");
            List<Callable<Integer>> tasks = new ArrayList<>();
            tasks.add(() -> send(delete(BASE + "/recipes/" + id), owner).status());
            for (int i = 0; i < 4; i++) {
                tasks.add(() -> send(put(BASE + "/recipes/" + id + "/like"), other).status());
            }
            tasks.add(() -> ask(id, "질문", null, other).status());
            assertThat(together(tasks)).allMatch(status -> status == 200 || status == 404);
        }
    }

    @Test
    void 내_설계도는_숨긴_글까지_최근에_올린_순으로_보여요() throws Exception {
        String token = image(png(), owner);
        long first = recipe(form("imageTokens", List.of(token)), owner);
        long second = recipe(form("imageTokens", List.of(image(png(), owner))), owner);
        insertRecipe(other, "남의 글", "mine");
        assertThat(send(put(BASE + "/recipes/" + first + "/save"), owner).status()).isEqualTo(200);
        long contest = jdbc.queryForObject("""
                insert into community.contests(title, starts_at, ends_at, judging)
                values ('내 설계도', now() - interval '1 hour', now() + interval '1 day', 'ADMIN') returning id
                """, Long.class);
        jdbc.update("insert into community.contest_entries(contest_id, recipe_id, author_id) values (?, ?, ?)",
                contest, second, owner.id());
        hide(second);

        JsonNode items = send(get(BASE + "/me/recipes"), owner).data().path("items");
        assertThat(items.size()).isEqualTo(2);
        JsonNode hidden = items.get(0);
        assertThat(hidden.path("id").asLong()).isEqualTo(second);
        assertThat(hidden.path("contest").path("id").asLong()).isEqualTo(contest);
        assertThat(hidden.path("hidden").asBoolean()).isTrue();
        assertThat(hidden.path("coverUrl").isNull()).isTrue();
        JsonNode shown = items.get(1);
        assertThat(shown.path("id").asLong()).isEqualTo(first);
        assertThat(shown.path("hidden").asBoolean()).isFalse();
        assertThat(shown.path("coverUrl").asString()).isEqualTo(BASE + "/images/" + token);
        assertThat(shown.path("saved").asBoolean()).isTrue();

        for (User who : List.of(other, admin)) {
            Reply reply = send(get(BASE + "/me/recipes"), who);
            assertThat(reply.status()).isEqualTo(200);
            for (JsonNode card : reply.data().path("items")) {
                assertThat(card.path("id").asLong()).isNotIn(first, second);
            }
        }
    }

    @Test
    void 올린_글이_없으면_닉네임이_없어도_빈_목록이에요() throws Exception {
        for (User who : List.of(owner, newcomer())) {
            Reply reply = send(get(BASE + "/me/recipes"), who);
            assertThat(reply.status()).isEqualTo(200);
            assertThat(reply.data().path("items").size()).isZero();
            assertThat(reply.data().path("hasNext").asBoolean()).isFalse();
        }
    }

    @Test
    void 내_설계도는_한_쪽에_24개씩_보여요() throws Exception {
        long oldest = insertRecipe(owner, "첫째", "mine");
        for (int i = 0; i < 24; i++) {
            insertRecipe(owner, "글 " + i, "mine");
        }
        JsonNode first = send(get(BASE + "/me/recipes?page=0"), owner).data();
        assertThat(first.path("items").size()).isEqualTo(24);
        assertThat(first.path("hasNext").asBoolean()).isTrue();
        JsonNode next = send(get(BASE + "/me/recipes?page=1"), owner).data();
        assertThat(next.path("items").size()).isEqualTo(1);
        assertThat(next.path("items").get(0).path("id").asLong()).isEqualTo(oldest);
        assertThat(next.path("hasNext").asBoolean()).isFalse();
        assertThat(send(get(BASE + "/me/recipes?page=-1"), owner).status()).isEqualTo(400);
        assertThat(send(get(BASE + "/me/recipes?page=10001"), owner).status()).isEqualTo(400);
    }

    @Test
    void 저장한_목록은_최근에_저장한_순() throws Exception {
        long first = insertRecipe(owner, "첫째", "saved");
        long second = insertRecipe(owner, "둘째", "saved");
        send(put(BASE + "/recipes/" + second + "/save"), other);
        send(put(BASE + "/recipes/" + first + "/save"), other);
        JsonNode saved = send(get(BASE + "/me/saved"), other).data();
        assertThat(saved.path("hasNext").asBoolean()).isFalse();
        assertThat(saved.path("items").size()).isEqualTo(2);
        assertThat(saved.path("items").get(0).path("id").asLong()).isEqualTo(first);
        assertThat(saved.path("items").get(1).path("id").asLong()).isEqualTo(second);
        assertThat(saved.path("items").get(0).path("saved").asBoolean()).isTrue();
        assertThat(send(get(BASE + "/me/saved"), owner).data().path("items").size()).isZero();
        assertThat(send(get(BASE + "/me/saved?page=1"), other).data().path("items").size()).isZero();
        assertThat(send(get(BASE + "/me/saved?page=-1"), other).status()).isEqualTo(400);
    }

    // ------------------------------------------------------------ 목록

    @Test
    void 쪽_나누기와_인기순() throws Exception {
        String tool = "page-" + (++sequence);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            ids.add(insertRecipe(owner, "글 " + i, tool));
        }
        Reply first = send(get(BASE + "/recipes?tool=" + tool + "&sort=unknown"), null);
        assertThat(first.data().path("items").size()).isEqualTo(24);
        assertThat(first.data().path("hasNext").asBoolean()).isTrue();
        assertThat(first.data().path("items").get(0).path("id").asLong()).isEqualTo(ids.get(24));
        Reply second = send(get(BASE + "/recipes?tool=" + tool + "&page=1"), null);
        assertThat(second.data().path("items").size()).isEqualTo(1);
        assertThat(second.data().path("hasNext").asBoolean()).isFalse();
        assertThat(second.data().path("items").get(0).path("id").asLong()).isEqualTo(ids.get(0));

        send(put(BASE + "/recipes/" + ids.get(3) + "/like"), other);
        send(put(BASE + "/recipes/" + ids.get(3) + "/like"), newcomer()); // 작성자는 자기 글에 좋아요를 못 눌러요
        send(put(BASE + "/recipes/" + ids.get(7) + "/like"), other);
        assertThat(listed("?tool=" + tool + "&sort=popular", null)).startsWith(ids.get(3), ids.get(7), ids.get(24));

        assertThat(send(get(BASE + "/recipes?page=10000"), null).status()).isEqualTo(200);
        assertThat(send(get(BASE + "/recipes?page=10001"), null).status()).isEqualTo(400);
        assertThat(send(get(BASE + "/recipes?page=-1"), null).status()).isEqualTo(400);
        assertThat(send(get(BASE + "/recipes").param("q", "a".repeat(101)), null).status()).isEqualTo(400);
    }

    @Test
    void 이번_주_인기는_좋아요와_남의_발사로_세고_활동_없는_글은_빠져요() throws Exception {
        String tool = "week-" + (++sequence);
        User u1 = newcomer();
        User u2 = newcomer();
        User u3 = newcomer();
        long a = insertRecipe(owner, "A", tool);   // 8일 전 좋아요 3 → 이번 주 0, 전체 3
        insertLike(a, u1, 8);
        insertLike(a, u2, 8);
        insertLike(a, u3, 8);
        long b = insertRecipe(owner, "B", tool);   // 이번 주 좋아요 1
        insertLike(b, u1, 0);
        long b2 = insertRecipe(owner, "B2", tool); // 이번 주 1 + 8일 전 1 → 전체 2
        insertLike(b2, u1, 0);
        insertLike(b2, u2, 8);
        long c = insertRecipe(owner, "C", tool);   // 이번 주 남의 발사 1명 → 2
        insertFollow(c, u1, 1);
        long c2 = insertRecipe(owner, "C2", tool); // 같은 사람이 세 번 → 여전히 2
        insertFollow(c2, u1, 0);
        insertFollow(c2, u1, 1);
        insertFollow(c2, u1, 2);
        long f = insertRecipe(owner, "F", tool);   // 좋아요 1 + 발사 1명 → 3
        insertLike(f, u1, 0);
        insertFollow(f, u2, 0);
        long g = insertRecipe(owner, "G", tool);   // 8일 전 발사만 → 빠짐
        insertFollow(g, u1, 8);
        long d = insertRecipe(owner, "D", tool);   // 작성자 발사만 → 빠짐
        insertFollow(d, owner, 0);
        insertRecipe(owner, "E", tool);            // 활동 없음 → 빠짐
        long h = insertRecipe(owner, "H", tool);   // 숨김 → 빠짐
        insertLike(h, u1, 0);
        hide(h);
        insertFollow(null, u1, 0);                 // 지운 설계도의 발사 기록은 어디에도 안 세요

        assertThat(listed("?tool=" + tool + "&sort=weekly", null)).containsExactly(f, c2, c, b2, b, a);
    }

    @Test
    void 카드의_발사_수는_사람_단위이고_작성자도_세요() throws Exception {
        String tool = "launch-" + (++sequence);
        long id = insertRecipe(owner, "발사 글", tool);
        insertFollow(id, other, 0);
        insertFollow(id, other, 1);
        insertFollow(id, owner, 0);

        JsonNode listCard = send(get(BASE + "/recipes?tool=" + tool), null).data().path("items").get(0);
        assertThat(listCard.path("followerCount").asLong()).isEqualTo(2);
        assertThat(send(get(BASE + "/recipes/" + id), null).data().path("followerCount").asLong()).isEqualTo(2);

        User fan = member();
        send(put(BASE + "/recipes/" + id + "/save"), fan);
        JsonNode savedCard = send(get(BASE + "/me/saved"), fan).data().path("items").get(0);
        assertThat(savedCard.path("followerCount").asLong()).isEqualTo(2);
    }

    @Test
    void 검색은_글자_그대로_찾아요() throws Exception {
        int n = ++sequence;
        long percent = insertRecipe(owner, n + " 100%확실", "s");
        long underscore = insertRecipe(owner, n + " a_b", "s");
        long backslash = insertRecipe(owner, n + " c\\d", "s");
        insertRecipe(owner, n + " 100점 확실 axb cd", "s");
        assertThat(search(n + " 100%")).containsExactly(percent);
        assertThat(search(n + " a_")).containsExactly(underscore);
        assertThat(search(n + " c\\")).containsExactly(backslash);
        assertThat(search(n + " %")).isEmpty();
        assertThat(search(n + " _")).isEmpty();

        // 도구·모델·기술 스택·설정 이름에서도 찾아요
        Map<String, Object> form = form("tools", List.of("tool" + n + "x"));
        form.put("models", List.of("model" + n + "x"));
        form.put("stacks", List.of("stack" + n + "x"));
        form.put("setups", List.of(Map.of("kind", "MCP", "name", "setup" + n + "x")));
        long id = recipe(form, owner);
        for (String word : new String[] {"TOOL", "model", "stack", "setup"}) {
            assertThat(search(word + n + "x")).as(word).containsExactly(id);
        }
        assertThat(listed("?tool=tool" + n + "x", null)).containsExactly(id);
        assertThat(listed("?tool=tool" + n, null)).isEmpty();
    }

    // ------------------------------------------------------------ 질문

    @Test
    void 질문과_답글() throws Exception {
        long id = recipe(form(), owner);
        long another = recipe(form(), owner);
        Reply asked = ask(id, "  들여 쓴 질문  \n", null, other);
        assertThat(asked.status()).isEqualTo(200);
        assertThat(asked.data().path("body").asString()).isEqualTo("  들여 쓴 질문");
        assertThat(asked.data().path("replies").size()).isZero();
        assertThat(asked.data().path("mine").asBoolean()).isTrue();
        long question = asked.data().path("id").asLong();
        Reply replied = ask(id, "답글", question, owner);
        assertThat(replied.data().has("replies")).isFalse();
        long reply = replied.data().path("id").asLong();
        long lonely = ask(id, "답글 없는 질문", null, other).data().path("id").asLong();

        assertThat(ask(another, "다른 글의 질문에", question, owner).fields()).containsExactly("parentId");
        assertThat(ask(id, "답글에 답글", reply, owner).fields()).containsExactly("parentId");
        assertThat(ask(id, "없는 질문에", 999_999_999L, owner).status()).isEqualTo(400);
        assertThat(ask(id, "  \n", null, owner).fields()).containsExactly("body");
        assertThat(ask(id, null, null, owner).fields()).containsExactly("body");
        assertThat(ask(id, "a".repeat(1001), null, owner).fields()).containsExactly("body");

        JsonNode list = comments(id, other).data();
        assertThat(list.size()).isEqualTo(2);
        assertThat(list.get(0).path("id").asLong()).isEqualTo(question);
        assertThat(list.get(0).path("replies").get(0).path("mine").asBoolean()).isFalse();
        assertThat(list.get(0).path("replies").get(0).has("replies")).isFalse();

        // 답글이 있는 질문은 "지운 질문"으로 남고, 없으면 빠져요
        assertThat(send(delete(BASE + "/comments/" + question), other).status()).isEqualTo(200);
        assertThat(send(delete(BASE + "/comments/" + question), other).status()).isEqualTo(200);
        assertThat(send(delete(BASE + "/comments/" + lonely), other).status()).isEqualTo(200);
        assertThat(ask(id, "지운 질문에", question, owner).fields()).containsExactly("parentId");
        JsonNode after = comments(id, other).data();
        assertThat(after.size()).isEqualTo(1);
        assertThat(after.get(0).path("deleted").asBoolean()).isTrue();
        assertThat(after.get(0).path("author").isNull()).isTrue();
        assertThat(after.get(0).path("body").isNull()).isTrue();
        assertThat(after.get(0).path("mine").asBoolean()).isFalse();
        assertThat(after.get(0).path("replies").size()).isEqualTo(1);
        assertThat(detail(id, null).data().path("commentCount").asInt()).isEqualTo(1);

        assertThat(send(delete(BASE + "/comments/" + reply), owner).status()).isEqualTo(200);
        assertThat(comments(id, null).data().size()).isZero();
        assertThat(send(delete(BASE + "/comments/999999999"), owner).status()).isEqualTo(404);
    }

    @Test
    void 질문의_잇따른_빈_줄은_한_줄로() throws Exception {
        long id = recipe(form(), owner);
        // 빈 줄 하나와 들여쓰기는 그대로, 둘 이상(공백만 있는 줄 포함)은 하나로
        String[][] cases = {
                {"가\n\n\n\n나", "가\n\n나"}, {"가\r\n \r\n\t\r\n나", "가\n\n나"},
                {"가\n\n나\n다", "가\n\n나\n다"}, {"가\r\n\r\n나", "가\n\n나"}, {"가\n\n\n    나", "가\n\n    나"}};
        for (String[] c : cases) {
            assertThat(ask(id, c[0], null, other).data().path("body").asString()).isEqualTo(c[1]);
        }
        long question = comments(id, null).data().get(0).path("id").asLong();
        assertThat(ask(id, "답\n\n\n글", question, owner).data().path("body").asString()).isEqualTo("답\n\n글");
    }

    @Test
    void 질문과_답글은_30줄까지() throws Exception {
        long id = recipe(form(), owner);
        String full = "줄\n".repeat(29) + "줄";
        long question = ask(id, full, null, other).data().path("id").asLong();
        assertThat(ask(id, full, question, owner).status()).isEqualTo(200);
        assertThat(ask(id, full + "\n줄", null, other).fields()).containsExactly("body");
        assertThat(ask(id, full + "\n줄", question, owner).fields()).containsExactly("body");
        // 끝의 엔터와 줄어드는 빈 줄은 세지 않아요. 남은 빈 줄은 세요
        assertThat(ask(id, full + "\n\n\n", null, other).status()).isEqualTo(200);
        assertThat(ask(id, "위" + "\n".repeat(100) + "아래", null, other).status()).isEqualTo(200);
        assertThat(ask(id, "줄\n\n".repeat(15) + "줄", null, other).fields()).containsExactly("body");
        assertThat(comments(id, null).data().size()).isEqualTo(3);
    }

    @Test
    void 질문은_지우지_않은_것_500개까지() throws Exception {
        long id = recipe(form(), owner);
        jdbc.update("""
                insert into community.recipe_comments (recipe_id, author_id, body)
                select ?, ?, 'q' from generate_series(1, 499)""", id, owner.id());
        long last = ask(id, "500번째", null, other).data().path("id").asLong();
        assertThat(ask(id, "501번째", null, other).status()).isEqualTo(400);
        send(delete(BASE + "/comments/" + last), other);
        assertThat(ask(id, "다시", null, other).status()).isEqualTo(200);
    }

    // ------------------------------------------------------------ 닉네임

    @Test
    void 닉네임_규칙() throws Exception {
        User user = newcomer();
        assertThat(send(get(BASE + "/me"), user).data().path("nickname").isNull()).isTrue();
        for (String bad : new String[] {"a", "a".repeat(21), "띄 어", "<b>", "ㄱㄴ", "admin", "A.d_m-in", "O.r.b.i.t",
                "orbit", "운영자", "최고관.리-자님", ""}) {
            assertThat(nickname(user, bad).fields()).as(bad).containsExactly("nickname");
        }
        assertThat(sendJson(put(BASE + "/me"), "{}", user).fields()).containsExactly("nickname");
        // 맥에서 쓴 한글(자모가 나뉜 글자)은 합쳐서 저장해요
        String composed = "한글이름".repeat(3) + user.id() % 1000;
        String split = java.text.Normalizer.normalize(composed, java.text.Normalizer.Form.NFD);
        assertThat(split.length()).isGreaterThan(20);
        assertThat(nickname(user, "  " + split + " ").data().path("nickname").asString()).isEqualTo(composed);
        assertThat(send(get(BASE + "/me"), user).data().path("nickname").asString()).isEqualTo(composed);
        // 같은 이름을 다시 저장해도 돼요
        assertThat(nickname(user, composed).status()).isEqualTo(200);
        // 대소문자만 다른 이름은 같은 이름
        Reply taken = nickname(user, owner.nickname().toUpperCase());
        assertThat(taken.status()).isEqualTo(409);
        assertThat(taken.code()).isEqualTo("COMMUNITY_NICKNAME_TAKEN");
    }

    @Test
    void 운영자_닉네임은_고정이에요() throws Exception {
        String saved = "select nickname from community.community_profiles where user_id = ?";
        // 닉네임을 정하지 않아도 바로 질문할 수 있어요
        long id = recipe(form(), owner);
        jdbc.update("delete from community.community_profiles where user_id = ?", admin.id());
        assertThat(ask(id, "운영자 질문", null, admin).status()).isEqualTo(200);
        assertThat(comments(id, null).data().get(0).path("author").path("nickname").asString()).isEqualTo("운영자");
        // 닉네임 없이 캐릭터부터 골라도 돼요
        jdbc.update("delete from community.community_profiles where user_id = ?", admin.id());
        assertThat(sendJson(put(BASE + "/me/avatar"), "{\"avatar\":\"alien-mint\"}", admin)
                .data().path("nickname").asString()).isEqualTo("운영자");
        // 예전에 정한 닉네임은 바뀌고 캐릭터는 그대로예요
        jdbc.update("update community.community_profiles set nickname = 'oldname' where user_id = ?", admin.id());
        JsonNode me = send(get(BASE + "/me"), admin).data();
        assertThat(me.path("nickname").asString()).isEqualTo("운영자");
        assertThat(me.path("avatar").asString()).isEqualTo("alien-mint");
        // 다른 이름을 보내도 그대로예요
        Reply changed = nickname(admin, "다른이름" + admin.id());
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.data().path("nickname").asString()).isEqualTo("운영자");
        assertThat(changed.data().path("admin").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject(saved, String.class, admin.id())).isEqualTo("운영자");
        // 다른 운영자가 이미 쓰면 다음 번호예요
        jdbc.update("delete from community.community_profiles where user_id = ?", admin.id());
        jdbc.update("update community.community_profiles set nickname = '운영자' where user_id = ?", other.id());
        try {
            assertThat(send(get(BASE + "/me"), admin).data().path("nickname").asString()).isEqualTo("운영자2");
            assertThat(send(get(BASE + "/me"), admin).data().path("nickname").asString()).isEqualTo("운영자2");
        } finally {
            jdbc.update("delete from community.community_profiles where user_id in (?, ?)", other.id(), admin.id());
        }
        // 일반 회원은 여전히 못 써요
        for (String bad : new String[] {"운영자", "운영자2", "운.영-자"}) {
            assertThat(nickname(owner, bad).fields()).as(bad).containsExactly("nickname");
        }
    }

    @Test
    void 닉네임이_없으면_올리기와_질문만_막혀요() throws Exception {
        User quiet = newcomer();
        Reply created = create(form(), quiet);
        assertThat(created.status()).isEqualTo(409);
        assertThat(created.code()).isEqualTo("COMMUNITY_NICKNAME_REQUIRED");
        long id = recipe(form(), owner);
        assertThat(ask(id, "질문", null, quiet).code()).isEqualTo("COMMUNITY_NICKNAME_REQUIRED");
        assertThat(send(put(BASE + "/recipes/" + id + "/save"), quiet).status()).isEqualTo(200);
        // 칸 오류가 닉네임보다 먼저예요
        assertThat(sendJson(post(BASE + "/recipes"), "{}", quiet).status()).isEqualTo(400);
    }

    @Test
    void 같은_닉네임을_동시에_정하면_한_명만() throws Exception {
        for (int round = 0; round < 5; round++) {
            User a = newcomer();
            User b = newcomer();
            String name = "same" + (++sequence);
            List<Integer> statuses = together(List.of(
                    () -> nickname(a, name).status(),
                    () -> nickname(b, name.toUpperCase()).status()));
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        }
    }

    // ------------------------------------------------------------ 비밀 키

    @Test
    void 비밀_키는_칸을_알려_주고_막아요() throws Exception {
        Map<String, Object> form = form("title", "제목 " + KEY);
        form.put("tools", List.of("t", KEY.substring(0, 40)));
        form.put("repoUrl", "https://user:" + "realPw123@github.com/a/b");
        form.put("prompts", List.of(Map.of("body", "\n\n  " + KEY, "resultNote", "-----BEGIN " + "PRIVATE KEY-----")));
        form.put("setups", List.of(Map.of("kind", "MCP", "name", "n", "content", "{\"k\":\"" + KEY + "\"}")));
        Reply blocked = create(form, owner);
        assertThat(blocked.status()).isEqualTo(400);
        assertThat(blocked.code()).isEqualTo("COMMUNITY_SECRET_FOUND");
        assertThat(blocked.fields()).containsExactlyInAnyOrder("title", "tools[1]", "repoUrl", "prompts[0].body",
                "prompts[0].resultNote", "setups[0].content");
        assertThat(blocked.text()).doesNotContain(KEY.substring(4), "realPw123").contains("3번째 줄");
        assertThat(blocked.body().path("error").path("fields").get(0).size()).isEqualTo(2);
        assertThat(count("select count(*) from community.recipes where author_id = ?", owner.id())).isZero();

        // 필수 칸이 비어도 비밀 키를 먼저 알려 줘요
        assertThat(sendJson(post(BASE + "/recipes"), "{\"workflow\":\"" + KEY + "\"}", owner).code())
                .isEqualTo("COMMUNITY_SECRET_FOUND");
        // 고치기·질문·답글·닉네임으로 돌아가도 막아요
        long id = recipe(form(), owner);
        assertThat(update(id, form("deployNote", KEY), owner).code()).isEqualTo("COMMUNITY_SECRET_FOUND");
        long question = ask(id, "질문", null, other).data().path("id").asLong();
        assertThat(ask(id, KEY, null, other).fields()).containsExactly("body");
        assertThat(ask(id, "답 " + KEY, question, owner).code()).isEqualTo("COMMUNITY_SECRET_FOUND");
        for (String secret : new String[] {KEY, "AKIA" + "IOSFODNN7" + "EXAMPLE"}) {
            assertThat(nickname(owner, secret).code()).isEqualTo("COMMUNITY_SECRET_FOUND");
        }
        assertThat(detail(id, owner).data().path("deployNote").isNull()).isTrue();
        assertThat(comments(id, null).text()).doesNotContain(KEY);

        // 보통 글과 도커 예시는 통과, 의심 값은 올릴 수 있어요
        Map<String, Object> ok = form("title", "task-" + "a1B2c3D4e5".repeat(4));
        ok.put("workflow", "postgres://postgres:postgres@localhost:5432/app\npassword=abcd1234efgh");
        ok.put("confirmedWarnings", List.of("workflow:2"));
        assertThat(create(ok, owner).status()).isEqualTo(200);
    }

    @Test
    void 개인정보와_비밀번호가_한_줄이면_한_번만_확인해요() throws Exception {
        String phone = "010-0000-2746";
        var one = setupForm(phone, null);
        assertThat(create(one, owner).code()).isEqualTo("COMMUNITY_SECRET_UNSURE");
        String both = warnLines(1) + " " + phone;
        var check = sendJson(post(BASE + "/secret-check"), json.writeValueAsString(setupForm(both, null)), owner);
        assertThat(check.data().size()).isEqualTo(2);
        assertThat(create(setupForm(both, lines(1)), owner).status()).isIn(200, 201);
        assertThat(create(setupForm((both + "\n").repeat(50), lines(50)), owner).code())
                .isEqualTo("COMMUNITY_SECRET_UNSURE");
        assertThat(sendJson(post(BASE + "/ai-check"), "{}", owner).data().path("status").asString()).isEqualTo("DONE");
    }

    @Test
    void 같은_지문도_위치로_구분해요() throws Exception {
        long id = recipe(form("setups", List.of(Map.of("kind", "MCP", "name", "첫째", "content", "같은 글"),
                Map.of("kind", "MCP", "name", "둘째", "content", "같은 글"))), owner);
        String key = jdbc.queryForObject("select community.setup_review_key(kind, content, url) "
                + "from community.recipe_setups where recipe_id = ? and position = 1", String.class, id);
        String base = BASE + "/admin/recipes/" + id + "/setups/";
        String url = base + key + "/ai-opinion?position=";
        assertThat(send(post(base + "a".repeat(64) + "/ai-opinion?position=1"), admin).status()).isEqualTo(404);
        assertThat(send(post(url + 3), admin).status()).isEqualTo(404);
        org.mockito.Mockito.when(ai.postShort(org.mockito.Mockito.eq("/community/setup-opinion"),
                org.mockito.Mockito.any(), org.mockito.Mockito.eq(CommunityAiCheckService.Advice.class)))
                .thenAnswer(call -> {
                    CommunityAiCheckService.Request request = call.getArgument(1);
                    return new CommunityAiCheckService.Advice("LOW", request.items().getFirst().text(), List.of());
                });
        assertThat(send(post(url + 1), admin).data().path("summary").asString()).isEqualTo("첫째");
        assertThat(send(post(url + 2), admin).data().path("summary").asString()).isEqualTo("둘째");
        hide(id);
        assertThat(send(post(url + 1), admin).status()).isEqualTo(404);
    }

    private static String warnLines(int count) {
        return String.join("\n", java.util.Collections.nCopies(count, "password=abcd1234efgh"));
    }

    private static Map<String, Object> setupForm(String content, List<String> confirmed) {
        Map<String, Object> f = form("setups", List.of(Map.of("kind", "REFERENCE", "name", "참고", "content", content)));
        if (confirmed != null) {
            f.put("confirmedWarnings", confirmed);
        }
        return f;
    }

    private static List<String> lines(int count) {
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            out.add("setups[0].content:" + i);
        }
        return out;
    }

    @Test
    void 애매한_값은_모두_확인해야_올리고_고칠_수_있어요() throws Exception {
        User user = member();
        String warn = "password=abcd1234efgh";
        String text = "첫 줄\n" + warn + "\n" + warn;
        long before = count("select count(*) from community.recipes where author_id = ?", user.id());
        for (List<String> confirmed : java.util.Arrays.asList(null, List.<String>of(), List.of("setups[0].content:1"),
                List.of("workflow:2"), List.of("setups[0].content:2"))) {
            Reply reply = create(setupForm(text, confirmed), user);
            assertThat(reply.status()).as("확인=" + confirmed).isEqualTo(400);
            assertThat(reply.code()).isEqualTo("COMMUNITY_SECRET_UNSURE");
            assertThat(reply.text()).doesNotContain("abcd1234efgh");
        }
        assertThat(create(setupForm(text, List.of()), user).fields()).containsExactly("setups[0].content",
                "setups[0].content");
        assertThat(count("select count(*) from community.recipes where author_id = ?", user.id())).isEqualTo(before);

        Reply ok = create(setupForm(text, List.of("setups[0].content:2", "setups[0].content:3")), user);
        assertThat(ok.status()).as(ok.text()).isEqualTo(200);
        long id = ok.data().path("id").asLong();
        assertThat(detail(id, user).text()).doesNotContain("confirmedWarnings");

        // 고치기도 같아요. 애매한 값이 새로 생기면 다시 체크해요
        assertThat(update(id, setupForm(text, null), user).code()).isEqualTo("COMMUNITY_SECRET_UNSURE");
        assertThat(update(id, setupForm(text, List.of("setups[0].content:2")), user).code())
                .isEqualTo("COMMUNITY_SECRET_UNSURE");
        assertThat(update(id, setupForm(text, List.of("setups[0].content:2", "setups[0].content:3")), user).status())
                .isEqualTo(200);
        assertThat(update(id, setupForm(text + "\n" + warn, List.of("setups[0].content:2", "setups[0].content:3")),
                user).code()).isEqualTo("COMMUNITY_SECRET_UNSURE");
        // 애매한 값이 없으면 확인 목록은 무시돼요
        assertThat(update(id, setupForm("깨끗한 글", List.of("setups[0].content:9")), user).status()).isEqualTo(200);
    }

    @Test
    void 확실한_키는_확인해도_막고_질문은_애매해도_통과해요() throws Exception {
        User user = member();
        String text = "password=abcd1234efgh\n" + KEY;
        Reply blocked = create(setupForm(text, List.of("setups[0].content:1", "setups[0].content:2")), user);
        assertThat(blocked.code()).isEqualTo("COMMUNITY_SECRET_FOUND");
        assertThat(blocked.text()).doesNotContain(KEY);
        long id = recipe(form(), user);
        assertThat(ask(id, "password=abcd1234efgh", null, user).status()).isEqualTo(200);
    }

    @Test
    void 애매한_값이_백개_이상이면_확인해도_막아요() throws Exception {
        User user = member();
        Reply ok = create(setupForm(warnLines(99), lines(99)), user);
        assertThat(ok.status()).as(ok.text()).isEqualTo(200);
        Reply full = create(setupForm(warnLines(100), lines(100)), user);
        assertThat(full.status()).isEqualTo(400);
        assertThat(full.code()).isEqualTo("COMMUNITY_SECRET_UNSURE");
        assertThat(full.text()).contains("애매한 값이 너무 많아요");
        assertThat(create(setupForm(warnLines(101), lines(101)), user).status()).isEqualTo(400);
        assertThat(update(ok.data().path("id").asLong(), setupForm(warnLines(100), lines(100)), user).status())
                .isEqualTo(400);
    }

    @Test
    void 미리_검사() throws Exception {
        String body = json.writeValueAsString(Map.of(
                "prompts", List.of(Map.of("body", "첫 줄\n" + KEY)),
                "setups", List.of(Map.of("content", "password=abcd1234efgh"))));
        Reply reply = sendJson(post(BASE + "/secret-check"), body, newcomer());
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.data().toString()).isEqualTo(
                "[{\"field\":\"prompts[0].body\",\"line\":2,\"kind\":\"GitHub 토큰\",\"level\":\"BLOCK\"},"
                        + "{\"field\":\"setups[0].content\",\"line\":1,\"kind\":\"비밀번호나 키로 보이는 값\",\"level\":\"WARN\"}]");
        assertThat(sendJson(post(BASE + "/secret-check"), "{}", owner).data().size()).isZero();
        assertThat(sendJson(post(BASE + "/secret-check"), json.writeValueAsString(Map.of("title", "a".repeat(81))),
                owner).fields()).containsExactly("title");
    }

    // ------------------------------------------------------------ 사진

    @Test
    void 사진_검사() throws Exception {
        assertThat(upload("<svg xmlns='http://www.w3.org/2000/svg'/>".getBytes(StandardCharsets.UTF_8), owner)
                .status()).isEqualTo(400);
        assertThat(upload(new byte[0], owner).status()).isEqualTo(400);
        assertThat(send(multipart(BASE + "/images"), owner).status()).isEqualTo(400);
        byte[] big = Arrays.copyOf(png(), 5 * 1024 * 1024 + 1);
        assertThat(upload(big, owner).text()).contains("5MB");
        byte[] wide = png();
        wide[18] = 0x20;
        wide[19] = 0x01;
        assertThat(upload(wide, owner).text()).contains("너무 커요");

        assertThat(upload(gif(8, 8), owner).status()).isEqualTo(200);
        assertThat(upload(gif(8192, 8192), owner).status()).isEqualTo(200);
        assertThat(upload(gif(8193, 8), owner).status()).isEqualTo(400);
        assertThat(upload(gif(0, 8), owner).status()).isEqualTo(400);
        assertThat(upload(gif(8, 0), owner).status()).isEqualTo(400);
        assertThat(upload(Arrays.copyOf(gif(8, 8), 9), owner).status()).isEqualTo(400);
        assertThat(upload(picture("jpg"), owner).status()).isEqualTo(200);
    }

    @Test
    void 찍은_위치를_지우고_저장해요() throws Exception {
        byte[] jpeg = picture("jpg");
        byte[] exif = "Exif\0\0GPS-SECRET-37.5665".getBytes(StandardCharsets.ISO_8859_1);
        var out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write((exif.length + 2) >> 8);
        out.write(exif.length + 2);
        out.write(exif);
        out.write(jpeg, 2, jpeg.length - 2);
        String token = image(out.toByteArray(), owner);
        recipe(form("imageTokens", List.of(token)), owner);
        Reply shown = view(token);
        assertThat(shown.response().getContentType()).isEqualTo("image/jpeg");
        assertThat(new String(shown.response().getContentAsByteArray(), StandardCharsets.ISO_8859_1))
                .doesNotContain("GPS-SECRET");
        assertThat(shown.response().getContentAsByteArray()).hasSize(jpeg.length);
    }

    @Test
    void 같은_사진을_두_글에_동시에_붙이면_하나만() throws Exception {
        for (int round = 0; round < 4; round++) {
            String token = image(png(), owner);
            String second = image(png(), owner);
            Map<String, Object> one = form("imageTokens", List.of(token, second));
            Map<String, Object> two = form("imageTokens", List.of(second, token));
            List<Integer> statuses = together(List.of(
                    () -> create(one, owner).status(),
                    () -> create(two, owner).status()));
            assertThat(statuses).containsExactlyInAnyOrder(200, 400);
            assertThat(count("select count(distinct recipe_id) from community.recipe_images where token in (?, ?)",
                    token, second)).isEqualTo(1);
        }
        assertThat(count("select count(*) from community.recipes where author_id = ?", owner.id())).isEqualTo(4);
    }

    @Test
    void 저장에_실패하면_새_파일이_안_남아요() throws Exception {
        jdbc.execute("create or replace function community.test_fail() returns trigger language plpgsql as "
                + "$$ begin raise exception 'test'; end $$");
        jdbc.execute("create trigger test_fail before insert on community.recipe_images "
                + "for each row execute function community.test_fail()");
        try {
            long blobs = count("select count(*) from file_blobs");
            long chunks = count("select count(*) from file_blob_chunks");
            assertThat(upload(png(), owner).status()).isEqualTo(500);
            assertThat(count("select count(*) from file_blobs")).isEqualTo(blobs);
            assertThat(count("select count(*) from file_blob_chunks")).isEqualTo(chunks);
        } finally {
            jdbc.execute("drop trigger test_fail on community.recipe_images");
            jdbc.execute("drop function community.test_fail()");
        }
    }

    @Test
    void 하루_넘게_안_쓰인_내_사진은_다음에_올릴_때_지워요() throws Exception {
        String old = image(png(), owner);
        String used = image(png(), owner);
        String recent = image(png(), owner);
        String others = image(png(), other);
        recipe(form("imageTokens", List.of(used)), owner);
        jdbc.update("update community.recipe_images set created_at = now() - interval '25 hours' "
                + "where token in (?, ?, ?)", old, used, others);
        String oldKey = keyOf(old);
        image(png(), owner);
        assertThat(count("select count(*) from community.recipe_images where token = ?", old)).isZero();
        assertThat(stored(oldKey)).isFalse();
        for (String kept : List.of(used, recent, others)) {
            assertThat(stored(keyOf(kept))).isTrue();
        }
    }

    // ------------------------------------------------------------ 횟수 제한

    @Test
    void 횟수_제한은_통과한_요청만_세요() throws Exception {
        User user = newcomer();
        for (int i = 0; i < 15; i++) {
            assertThat(nickname(user, "x").status()).isEqualTo(400);
        }
        for (int i = 0; i < 10; i++) {
            assertThat(nickname(user, user.nickname()).status()).isEqualTo(200);
        }
        Reply limited = nickname(user, user.nickname());
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.code()).isEqualTo("COMMUNITY_RATE_LIMITED");

        for (int i = 0; i < 15; i++) {
            assertThat(sendJson(post(BASE + "/recipes"), "{}", user).status()).isEqualTo(400);
        }
        for (int i = 0; i < 10; i++) {
            assertThat(create(form(), user).status()).isEqualTo(200);
        }
        assertThat(create(form(), user).status()).isEqualTo(429);
    }

    @Test
    void 사진과_비밀_키_검사는_검사_전에_세요() throws Exception {
        User user = newcomer();
        for (int i = 0; i < 60; i++) {
            assertThat(upload(new byte[] {1, 2, 3}, user).status()).isEqualTo(400);
            assertThat(sendJson(post(BASE + "/secret-check"), "{\"title\":\"a\\u0000\"}", user).status()).isEqualTo(400);
        }
        assertThat(upload(png(), user).status()).isEqualTo(429);
        assertThat(sendJson(post(BASE + "/secret-check"), "{}", user).status()).isEqualTo(429);
    }

    // ------------------------------------------------------------ 신고 · 운영자 (V74)

    private String reportBody(String reason, String note) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reason", reason);
        body.put("note", note);
        return json.writeValueAsString(body);
    }

    private Reply report(long recipeId, String reason, String note, User user) throws Exception {
        return sendJson(post(BASE + "/recipes/" + recipeId + "/report"), reportBody(reason, note), user);
    }

    private Reply reportComment(long commentId, String reason, String note, User user) throws Exception {
        return sendJson(post(BASE + "/comments/" + commentId + "/report"), reportBody(reason, note), user);
    }

    private Reply reports(String query, User user) throws Exception {
        return send(get(BASE + "/admin/reports" + query), user);
    }

    private Reply hideRecipe(long id, boolean on, User user) throws Exception {
        String path = BASE + "/admin/recipes/" + id + "/hidden";
        return send(on ? put(path) : delete(path), user);
    }

    private Reply hideComment(long id, boolean on, User user) throws Exception {
        String path = BASE + "/admin/comments/" + id + "/hidden";
        return send(on ? put(path) : delete(path), user);
    }

    private List<Reply> adminCalls(long recipeId, long commentId, User user) throws Exception {
        return List.of(reports("", user), hideRecipe(recipeId, true, user), hideRecipe(recipeId, false, user),
                hideComment(commentId, true, user), hideComment(commentId, false, user),
                send(post(BASE + "/admin/recipes/" + recipeId + "/dismiss"), user),
                send(post(BASE + "/admin/comments/" + commentId + "/dismiss"), user),
                send(get(BASE + "/admin/setups"), user),
                send(post(BASE + "/admin/recipes/" + recipeId + "/setups/" + "a".repeat(64)
                        + "/ai-opinion?position=1"), user),
                sendJson(put(BASE + "/admin/recipes/" + recipeId + "/setups/" + "a".repeat(64) + "/review"), "{}",
                        user));
    }

    private long openReports(long recipeId, Long commentId) {
        return count("select count(*) from community.recipe_reports where recipe_id = ? and closed_at is null "
                + "and comment_id is not distinct from ?", recipeId, commentId);
    }

    private JsonNode target(JsonNode page, long recipeId, Long commentId) {
        for (JsonNode item : page.path("items")) {
            boolean sameComment = commentId == null ? item.path("commentId").isNull()
                    : item.path("commentId").asLong() == commentId;
            if (item.path("recipeId").asLong() == recipeId && sameComment) {
                return item;
            }
        }
        return null;
    }

    @Test
    void V74_는_V73_다음에_적용돼요() {
        List<String> versions = jdbc.queryForList("select version from public.flyway_schema_history "
                + "where success order by installed_rank", String.class);
        assertThat(versions.indexOf("74")).isGreaterThan(versions.indexOf("73")).isPositive();
    }

    @Test
    void 레시피_신고() throws Exception {
        long id = recipe(form(), owner);
        assertThat(report(id, "SPAM", null, other).status()).isEqualTo(200);
        assertThat(openReports(id, null)).isEqualTo(1);
        assertThat(report(id, "SPAM", "또", other).status()).isEqualTo(200);
        assertThat(openReports(id, null)).isEqualTo(1);

        assertThat(report(id, null, null, other).fields()).containsExactly("reason");
        assertThat(report(id, "NOPE", null, other).fields()).containsExactly("reason");
        assertThat(report(id, "spam", null, other).status()).isEqualTo(400);
        assertThat(report(id, "OTHER", "a".repeat(201), other).fields()).containsExactly("note");
        User blank = member();
        assertThat(report(id, "OTHER", "   ", blank).status()).isEqualTo(200);
        assertThat(count("select count(*) from community.recipe_reports where recipe_id = ? and reporter_id = ? "
                + "and note is null", id, blank.id())).isEqualTo(1);
        Reply secret = report(id, "SECRET", "내 키 " + KEY, other);
        assertThat(secret.status()).isEqualTo(400);
        assertThat(secret.code()).isEqualTo("COMMUNITY_SECRET_FOUND");
        assertThat(secret.text()).doesNotContain(KEY.substring(4));
        Reply mine = report(id, "SPAM", null, owner);
        assertThat(mine.status()).isEqualTo(400);
        assertThat(mine.fields()).containsExactly("reason");
        assertThat(report(999_999_999L, "SPAM", null, other).status()).isEqualTo(404);

        long hidden = recipe(form(), owner);
        hide(hidden);
        assertThat(report(hidden, "SPAM", null, admin).status()).isEqualTo(404);
        assertThat(report(hidden, "SPAM", null, owner).status()).isEqualTo(404);
        assertThat(report(hidden, "SPAM", null, other).status()).isEqualTo(404);
    }

    @Test
    void 질문_신고() throws Exception {
        long id = recipe(form(), owner);
        long question = ask(id, "질문", null, owner).data().path("id").asLong();
        assertThat(reportComment(question, "ABUSE", "나쁜 말", other).status()).isEqualTo(200);
        assertThat(count("select count(*) from community.recipe_reports where comment_id = ? and recipe_id = ?",
                question, id)).isEqualTo(1);
        assertThat(reportComment(question, "ABUSE", null, other).status()).isEqualTo(200);
        assertThat(openReports(id, question)).isEqualTo(1);
        assertThat(reportComment(question, "SPAM", null, owner).status()).isEqualTo(400);
        assertThat(reportComment(999_999_999L, "SPAM", null, other).status()).isEqualTo(404);

        long deleted = ask(id, "지울 질문", null, owner).data().path("id").asLong();
        assertThat(send(delete(BASE + "/comments/" + deleted), owner).status()).isEqualTo(200);
        assertThat(reportComment(deleted, "SPAM", null, other).status()).isEqualTo(404);
        long hiddenQuestion = ask(id, "숨길 질문", null, owner).data().path("id").asLong();
        assertThat(hideComment(hiddenQuestion, true, admin).status()).isEqualTo(200);
        assertThat(reportComment(hiddenQuestion, "SPAM", null, other).status()).isEqualTo(404);
    }

    @Test
    void 운영자_API_는_일반_회원에게_403() throws Exception {
        long id = recipe(form(), owner);
        long question = ask(id, "질문", null, owner).data().path("id").asLong();
        assertThat(adminCalls(id, question, other)).extracting(Reply::status).containsOnly(403);
        assertThat(adminCalls(id, question, owner)).extracting(Reply::status).containsOnly(403);
        assertThat(detail(id, other).data().path("hidden").asBoolean()).isFalse();
    }

    @Test
    void 운영자_목록은_대상별로_묶고_신고한_사람을_안_알려_줘요() throws Exception {
        long id = recipe(form(), owner);
        long question = ask(id, "질문 내용", null, owner).data().path("id").asLong();
        User a = member();
        User b = member();
        User c = member();
        report(id, "SPAM", "광고예요", a);
        report(id, "SPAM", null, b);
        report(id, "ABUSE", "욕설", c);
        reportComment(question, "OTHER", "이상해요", a);

        Reply page = reports("", admin);
        assertThat(page.status()).isEqualTo(200);
        JsonNode recipeTarget = target(page.data(), id, null);
        assertThat(recipeTarget).isNotNull();
        assertThat(recipeTarget.path("type").asString()).isEqualTo("RECIPE");
        assertThat(recipeTarget.path("reportCount").asInt()).isEqualTo(3);
        assertThat(recipeTarget.path("reasons").path("SPAM").asInt()).isEqualTo(2);
        assertThat(recipeTarget.path("reasons").path("ABUSE").asInt()).isEqualTo(1);
        assertThat(recipeTarget.path("reasons").has("SECRET")).isFalse();
        assertThat(recipeTarget.path("notes").size()).isEqualTo(2);
        assertThat(recipeTarget.path("author").path("nickname").asString()).isEqualTo(owner.nickname());
        assertThat(recipeTarget.path("recipeTitle").asString()).isEqualTo("점심 뽑기");
        assertThat(recipeTarget.path("hidden").asBoolean()).isFalse();
        JsonNode commentTarget = target(page.data(), id, question);
        assertThat(commentTarget.path("type").asString()).isEqualTo("COMMENT");
        assertThat(commentTarget.path("commentBody").asString()).isEqualTo("질문 내용");
        assertThat(commentTarget.path("reportCount").asInt()).isEqualTo(1);
        assertThat(page.text()).doesNotContain("reporter", "email", a.email(), a.nickname(), b.nickname());

        assertThat(reports("?status=nope", admin).status()).isEqualTo(400);
        assertThat(reports("?page=-1", admin).status()).isEqualTo(400);
        assertThat(reports("?page=10001", admin).status()).isEqualTo(400);
        assertThat(reports("?status=closed", admin).status()).isEqualTo(200);
        assertThat(target(reports("?status=closed", admin).data(), id, null)).isNull();

        // 처리 뒤 다시 신고되면 open · closed 에 따로 나오고 숫자가 안 섞여요
        assertThat(send(post(BASE + "/admin/recipes/" + id + "/dismiss"), admin).status()).isEqualTo(200);
        assertThat(report(id, "SECRET", "또", a).status()).isEqualTo(200);
        JsonNode open = target(reports("?status=open", admin).data(), id, null);
        JsonNode closed = target(reports("?status=closed", admin).data(), id, null);
        assertThat(open.path("reportCount").asInt()).isEqualTo(1);
        assertThat(open.path("reasons").has("SPAM")).isFalse();
        assertThat(open.path("reasons").path("SECRET").asInt()).isEqualTo(1);
        assertThat(closed.path("reportCount").asInt()).isEqualTo(3);
        assertThat(closed.path("reasons").has("SECRET")).isFalse();
        assertThat(closed.path("notes").size()).isEqualTo(2);
        // 같은 사람이 처리된 뒤 다시 신고하면 새 줄이 생겨요
        assertThat(count("select count(*) from community.recipe_reports where recipe_id = ? and comment_id is null "
                + "and reporter_id = ?", id, a.id())).isEqualTo(2);
    }

    @Test
    void 레시피를_숨기고_되살려요() throws Exception {
        String tool = "hide-" + (++sequence);
        long id = recipe(form("tools", List.of(tool)), owner);
        long question = ask(id, "질문", null, other).data().path("id").asLong();
        report(id, "SPAM", null, other);
        reportComment(question, "SPAM", null, owner);

        assertThat(hideRecipe(id, true, admin).status()).isEqualTo(200);
        assertThat(hideRecipe(id, true, admin).status()).isEqualTo(200);
        assertThat(hideRecipe(999_999_999L, true, admin).status()).isEqualTo(404);
        assertThat(openReports(id, null)).isZero();
        assertThat(openReports(id, question)).isEqualTo(1);
        assertThat(listed("?tool=" + tool, other)).isEmpty();
        assertThat(listed("?tool=" + tool, admin)).isEmpty();
        assertThat(detail(id, other).status()).isEqualTo(404);
        for (User who : new User[] {owner, admin}) {
            Reply seen = detail(id, who);
            assertThat(seen.status()).isEqualTo(200);
            assertThat(seen.data().path("hidden").asBoolean()).isTrue();
            assertThat(comments(id, who).status()).isEqualTo(200);
        }
        assertThat(send(put(BASE + "/recipes/" + id + "/like"), admin).status()).isEqualTo(404);
        assertThat(ask(id, "운영자 질문", null, admin).status()).isEqualTo(404);
        assertThat(send(delete(BASE + "/comments/" + question), admin).status()).isEqualTo(403);
        assertThat(send(delete(BASE + "/comments/" + question), other).status()).isEqualTo(404);

        assertThat(hideRecipe(id, false, admin).status()).isEqualTo(200);
        assertThat(hideRecipe(id, false, admin).status()).isEqualTo(200);
        assertThat(listed("?tool=" + tool, other)).containsExactly(id);
        assertThat(detail(id, other).data().path("hidden").asBoolean()).isFalse();
    }

    @Test
    void 질문을_숨기고_되살려요() throws Exception {
        long id = recipe(form(), owner);
        long question = ask(id, "숨길 질문", null, other).data().path("id").asLong();
        ask(id, "답글", question, owner);
        long plain = ask(id, "그냥 질문", null, owner).data().path("id").asLong();
        assertThat(detail(id, null).data().path("commentCount").asInt()).isEqualTo(3);

        assertThat(hideComment(question, true, admin).status()).isEqualTo(200);
        assertThat(hideComment(question, true, admin).status()).isEqualTo(200);
        assertThat(hideComment(999_999_999L, true, admin).status()).isEqualTo(404);
        assertThat(detail(id, null).data().path("commentCount").asInt()).isEqualTo(2);

        JsonNode forOthers = comments(id, owner).data().get(0);
        assertThat(forOthers.path("hidden").asBoolean()).isTrue();
        assertThat(forOthers.path("author").isNull()).isTrue();
        assertThat(forOthers.path("body").isNull()).isTrue();
        assertThat(forOthers.path("mine").asBoolean()).isFalse();
        assertThat(forOthers.path("replies").size()).isEqualTo(1);
        for (User who : new User[] {other, admin}) {
            JsonNode seen = comments(id, who).data().get(0);
            assertThat(seen.path("hidden").asBoolean()).isTrue();
            assertThat(seen.path("body").asString()).isEqualTo("숨길 질문");
            assertThat(seen.path("author").path("nickname").asString()).isEqualTo(other.nickname());
        }
        assertThat(comments(id, other).data().get(0).path("mine").asBoolean()).isTrue();
        assertThat(comments(id, null).data().get(0).path("body").isNull()).isTrue();
        assertThat(ask(id, "숨긴 질문에 답글", question, owner).fields()).containsExactly("parentId");
        assertThat(ask(id, "그냥 질문에 답글", plain, owner).status()).isEqualTo(200);

        assertThat(hideComment(question, false, admin).status()).isEqualTo(200);
        assertThat(hideComment(question, false, admin).status()).isEqualTo(200);
        JsonNode back = comments(id, null).data().get(0);
        assertThat(back.path("hidden").asBoolean()).isFalse();
        assertThat(back.path("body").asString()).isEqualTo("숨길 질문");
        assertThat(detail(id, null).data().path("commentCount").asInt()).isEqualTo(4);

        // 숨긴 뒤 쓴 사람이 지우면 남에게는 지운 글이고 숨김 이력은 안 보여요
        assertThat(hideComment(question, true, admin).status()).isEqualTo(200);
        assertThat(send(delete(BASE + "/comments/" + question), other).status()).isEqualTo(200);
        JsonNode erased = comments(id, owner).data().get(0);
        assertThat(erased.path("deleted").asBoolean()).isTrue();
        assertThat(erased.path("hidden").asBoolean()).isFalse();
        assertThat(erased.path("body").isNull()).isTrue();
        assertThat(hideComment(question, true, admin).status()).isEqualTo(404);
    }

    @Test
    void 숨기지_않고_신고만_넘겨요() throws Exception {
        long id = recipe(form(), owner);
        long question = ask(id, "질문", null, other).data().path("id").asLong();
        report(id, "SPAM", null, other);
        reportComment(question, "SPAM", null, owner);

        assertThat(send(post(BASE + "/admin/recipes/" + id + "/dismiss"), admin).status()).isEqualTo(200);
        assertThat(send(post(BASE + "/admin/recipes/" + id + "/dismiss"), admin).status()).isEqualTo(200);
        assertThat(openReports(id, null)).isZero();
        assertThat(openReports(id, question)).isEqualTo(1);
        assertThat(detail(id, other).data().path("hidden").asBoolean()).isFalse();

        // 지운 질문의 신고도 넘길 수 있어요
        assertThat(send(delete(BASE + "/comments/" + question), other).status()).isEqualTo(200);
        assertThat(send(post(BASE + "/admin/comments/" + question + "/dismiss"), admin).status()).isEqualTo(200);
        assertThat(openReports(id, question)).isZero();
        assertThat(send(post(BASE + "/admin/recipes/999999999/dismiss"), admin).status()).isEqualTo(404);
        assertThat(send(post(BASE + "/admin/comments/999999999/dismiss"), admin).status()).isEqualTo(404);
    }

    @Test
    void 상세를_읽는_사이_숨기고_고쳐도_숨긴_내용이_섞이지_않아요() throws Exception {
        long id = insertRecipe(owner, "숨기기 전", "Cursor");
        var pool = Executors.newSingleThreadExecutor();
        try (var holder = jdbc.getDataSource().getConnection(); var sql = holder.createStatement()) {
            holder.setAutoCommit(false);
            // 상세가 "볼 수 있는지"를 확인한 뒤 본문을 읽다가 여기서 기다려요
            sql.execute("lock table community.recipe_likes in access exclusive mode");
            var reading = pool.submit(() -> detail(id, other));
            for (int i = 0; count("select count(*) from pg_stat_activity where datname = current_database() "
                    + "and wait_event_type = 'Lock'") == 0; i++) {
                assertThat(i).as("상세가 기다리지 않았어요").isLessThan(200);
                Thread.sleep(50);
            }
            sql.execute("update community.recipes set title = '숨긴 뒤', hidden_at = now() where id = " + id);
            holder.commit();
            Reply reply = reading.get(10, TimeUnit.SECONDS);
            assertThat(reply.status()).as(reply.text()).isEqualTo(200);
            assertThat(reply.data().path("title").asString()).isEqualTo("숨기기 전");
            assertThat(reply.data().path("hidden").asBoolean()).isFalse();
        } finally {
            pool.shutdownNow();
        }
        assertThat(detail(id, other).status()).isEqualTo(404);
    }

    @Test
    void 내_정보에_운영자_여부가_있어요() throws Exception {
        assertThat(send(get(BASE + "/me"), admin).data().path("admin").asBoolean()).isTrue();
        assertThat(send(get(BASE + "/me"), other).data().path("admin").asBoolean()).isFalse();
        assertThat(nickname(other, other.nickname()).data().path("admin").asBoolean()).isFalse();
        assertThat(new CommunityAdmins(jdbc, "").isAdmin(admin.id())).isFalse();
        assertThat(new CommunityAdmins(jdbc, " , ").isAdmin(admin.id())).isFalse();
        assertThat(new CommunityAdmins(jdbc, ADMIN_EMAIL).isAdmin(admin.id())).isTrue();
        assertThat(new CommunityAdmins(jdbc, ADMIN_EMAIL).isAdmin(null)).isFalse();
        assertThat(new CommunityAdmins(jdbc, ADMIN_EMAIL).isAdmin(999_999_999L)).isFalse();
    }
}

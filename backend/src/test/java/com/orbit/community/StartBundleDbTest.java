package com.orbit.community;

import static com.orbit.community.FollowTestData.KEY;
import static com.orbit.community.FollowTestData.ZWSP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.auth.UserTokens;
import com.orbit.task.TaskDetailRepository;
import com.orbit.task.TaskService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * "AI로 바로 시작" 묶음을 진짜 DB 로 확인해요. 설계: docs/커뮤니티-AI로-바로-시작-설계.md 5-1 · 11
 * 설정 · 속성 · spy 는 FollowDbTest 와 똑같이 맞춰 같은 컨텍스트를 써요. ORBIT_TEST_DB 가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0", "orbit.community.admin-emails= , Community-Admin@X.com "
})
class StartBundleDbTest {

    private static final String BASE = "/api/community";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @MockitoSpyBean StorageService storage;
    @MockitoSpyBean TaskService taskService;
    @MockitoSpyBean TaskDetailRepository details;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000) + 9_000_000;

    private record User(long id, String token) {
    }

    private record Reply(int status, JsonNode body, MockHttpServletResponse response) {
        JsonNode data() {
            return body.path("data");
        }

        String text() {
            return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        }
    }

    private User author;
    private String address;

    @BeforeEach
    void setUp() throws Exception {
        author = member();
        // 횟수 제한이 시험끼리 섞이지 않게 시험마다 다른 주소
        address = nextAddress();
    }

    private static String nextAddress() {
        int n = ++sequence;
        return "10." + (n / 65536 % 250) + "." + (n / 256 % 256) + "." + (n % 256);
    }

    // ------------------------------------------------------------ 도우미

    private User member() throws Exception {
        int n = ++sequence;
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, "sb-mail-" + n + "@x.com", "실명" + n, "오빗" + n);
        User user = new User(id, tokens.issue(id).value());
        assertThat(sendJson(put(BASE + "/me"), "{\"nickname\":\"s" + n + "\"}", user.token()).status()).isEqualTo(200);
        return user;
    }

    private Reply send(AbstractMockHttpServletRequestBuilder<?> request, String bearer) throws Exception {
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        }
        String from = address;
        request.with(r -> {
            r.setRemoteAddr(from);
            return r;
        });
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        JsonNode body = null;
        if (response.getContentType() != null && response.getContentType().contains("json")) {
            body = json.readTree(response.getContentAsByteArray());
        }
        return new Reply(response.getStatus(), body, response);
    }

    private Reply sendJson(AbstractMockHttpServletRequestBuilder<?> request, String body, String bearer) throws Exception {
        return send(request.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8)), bearer);
    }

    private Reply bundle(long recipeId, String bearer) throws Exception {
        return send(get(BASE + "/recipes/" + recipeId + "/start-bundle"), bearer);
    }

    private long recipe(String title, List<Map<String, Object>> setups) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", title);
        form.put("category", "APP");
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("workflow", "1. 화면\n2. 서버");
        form.put("prompts", List.of(Map.of("body", "만들어 줘"), Map.of("body", "고쳐 줘")));
        form.put("setups", setups);
        Reply reply = sendJson(post(BASE + "/recipes"), json.writeValueAsString(form), author.token());
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("id").asLong();
    }

    private void review(long recipeId, String kind, String status, String reason) {
        jdbc.update("insert into community.recipe_setup_reviews (recipe_id, review_key, status, reason) "
                + "select s.recipe_id, community.setup_review_key(s.kind, s.content, s.url), ?, ? "
                + "from community.recipe_setups s where s.recipe_id = ? and s.kind = ?", status, reason, recipeId, kind);
    }

    private static List<String> names(Reply reply) {
        List<String> names = new ArrayList<>();
        reply.data().path("files").forEach(f -> names.add(f.path("name").asString()));
        return names;
    }

    private static String text(Reply reply, String name) {
        for (JsonNode f : reply.data().path("files")) {
            if (f.path("name").asString().equals(name)) {
                return f.path("text").asString();
            }
        }
        throw new AssertionError("파일이 없어요: " + name);
    }

    // ------------------------------------------------------------ 시험

    @Test
    void 로그인_없이_받고_저장해_두지_말라고_해요() throws Exception {
        long id = recipe("시작 묶음", List.of(Map.of("kind", "RULE_FILE", "name", "CLAUDE.md", "content", "규칙 본문")));
        review(id, "RULE_FILE", "APPROVED", null);
        Reply reply = bundle(id, null);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        assertThat(reply.response().getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(reply.data().path("recipeId").asLong()).isEqualTo(id);
        assertThat(reply.data().path("title").asString()).isEqualTo("시작 묶음");
        assertThat(reply.data().path("folderName").asString()).isEqualTo("시작 묶음");
        assertThat(reply.data().path("url").asString()).endsWith("/community/blueprint/" + id);
        assertThat(names(reply)).containsExactly("시작하기.md", "프롬프트.md", "CLAUDE.md");
        assertThat(reply.data().path("files").get(0).path("kind").asString()).isEqualTo("START");
        assertThat(reply.data().path("files").get(1).path("kind").asString()).isEqualTo("PROMPTS");
        assertThat(reply.data().path("files").get(2).path("kind").asString()).isEqualTo("SETUP");
        assertThat(reply.data().path("files").get(2).path("caution").asBoolean()).isTrue();
        assertThat(reply.data().path("skippedSetups").size()).isZero();
        assertThat(reply.data().path("skippedPrompts").asInt()).isZero();
        // 끝난 출입증이 실려 와도 같아요
        Reply stale = bundle(id, "x");
        assertThat(stale.status()).as(stale.text()).isEqualTo(200);
        assertThat(stale.data()).isEqualTo(reply.data());
    }

    @Test
    void 숨긴_것과_없는_것은_작성자와_운영자에게도_404() throws Exception {
        long id = recipe("숨김", List.of());
        jdbc.update("update community.recipes set hidden_at = now() where id = ?", id);
        List<Long> ids = jdbc.queryForList("select id from users where email = 'community-admin@x.com'", Long.class);
        long admin = ids.isEmpty() ? jdbc.queryForObject("insert into users (email, name, nickname) values "
                + "('community-admin@x.com', '운영자실명', '운영자별명') returning id", Long.class) : ids.get(0);
        for (String bearer : new String[] {null, author.token(), tokens.issue(admin).value()}) {
            assertThat(bundle(id, bearer).status()).isEqualTo(404);
        }
        assertThat(bundle(Long.MAX_VALUE, null).status()).isEqualTo(404);
    }

    @Test
    void 확인_전_거절된_설정의_내용은_어디에도_없고_키와_숨긴_글자는_걸러요() throws Exception {
        long id = recipe("비공개", List.of(
                Map.of("kind", "MCP", "name", "비공개 MCP", "content", "{\"a\":\"표시내용A\"}", "url", "https://표시링크.test",
                        "source", "표시출처A", "note", "표시메모A"),
                Map.of("kind", "SKILL", "name", "거절 스킬", "content", "표시내용B", "note", "표시메모B"),
                Map.of("kind", "RULE_FILE", "name", "CLAUDE.md", "content", "규칙"),
                Map.of("kind", "SUBAGENT", "name", "리뷰어", "content", "에이전트")));
        review(id, "SKILL", "REJECTED", "표시이유C");
        // 올릴 때의 검사를 지나온 옛 글처럼 직접 넣어요
        jdbc.update("update community.recipe_setups set content = ? where recipe_id = ? and kind = 'RULE_FILE'",
                "본문 " + KEY, id);
        jdbc.update("update community.recipe_setups set content = ? where recipe_id = ? and kind = 'SUBAGENT'",
                "에이" + ZWSP + "전트", id);
        review(id, "RULE_FILE", "APPROVED", null);
        review(id, "SUBAGENT", "APPROVED", null);
        for (String bearer : new String[] {null, author.token()}) {
            Reply reply = bundle(id, bearer);
            assertThat(reply.status()).as(reply.text()).isEqualTo(200);
            assertThat(names(reply)).containsExactly("시작하기.md", "프롬프트.md");
            assertThat(reply.text()).doesNotContain("표시내용", "표시링크", "표시출처", "표시메모", "표시이유", KEY, ZWSP);
            List<String> reasons = new ArrayList<>();
            reply.data().path("skippedSetups").forEach(s -> reasons.add(s.path("reason").asString()));
            assertThat(reasons).containsExactly("REVIEW", "REVIEW", "SECRET", "HIDDEN");
        }
    }

    @Test
    void 프롬프트가_모두_걸러지거나_고친_것만_있거나_설정이_링크뿐일_때() throws Exception {
        long id = recipe("가장자리",
                List.of(Map.of("kind", "MCP", "name", "링크만", "url", "https://only-link.test")));
        review(id, "MCP", "APPROVED", null);
        Reply linkOnly = bundle(id, null);
        assertThat(names(linkOnly)).containsExactly("시작하기.md", "프롬프트.md");
        assertThat(text(linkOnly, "시작하기.md")).contains("https://only-link.test").doesNotContain("설정 파일은 다른 사람이");

        jdbc.update("update community.recipe_prompts set body = ? where recipe_id = ?", "키 " + KEY, id);
        Reply filtered = bundle(id, null);
        assertThat(filtered.data().path("skippedPrompts").asInt()).isEqualTo(2);
        assertThat(filtered.text()).doesNotContain(KEY);
        assertThat(text(filtered, "프롬프트.md")).contains(FollowSafe.SKIPPED_PROMPT);

        jdbc.update("delete from community.recipe_prompts where recipe_id = ?", id);
        jdbc.update("update community.recipes set stuck_fixed = '고친 글' where id = ?", id);
        Reply fixed = bundle(id, null);
        assertThat(names(fixed)).containsExactly("시작하기.md", "프롬프트.md");
        assertThat(text(fixed, "프롬프트.md")).contains("## 고친 프롬프트", "고친 글");
    }

    @Test
    void 같은_설계도의_묶음과_발사_파일은_글이_같아요() throws Exception {
        long id = recipe("같은 글", List.of(Map.of("kind", "SKILL", "name", "스킬", "content", "스킬\r\n본문")));
        review(id, "SKILL", "APPROVED", null);
        Reply reply = bundle(id, null);
        Reply launched = sendJson(post(BASE + "/recipes/" + id + "/follow"), "{}", member().token());
        assertThat(launched.status()).as(launched.text()).isEqualTo(200);
        long folderId = launched.data().path("folderId").asLong();
        List<String> stored = jdbc.queryForList("select name from files where folder_id = ? order by id", String.class,
                folderId);
        assertThat(names(reply)).isEqualTo(stored);
        for (String name : stored) {
            String key = jdbc.queryForObject("select v.storage_key from files f join file_versions v "
                    + "on v.id = f.current_version_id where f.folder_id = ? and f.name = ?", String.class, folderId, name);
            try (var in = storage.load(key).getInputStream()) {
                assertThat(text(reply, name)).isEqualTo(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    @Test
    void 한_주소는_1분에_20번_21번째는_로그인해도_429() throws Exception {
        long id = recipe("횟수", List.of());
        for (int i = 0; i < 20; i++) {
            assertThat(bundle(id, null).status()).isEqualTo(200);
        }
        Reply limited = bundle(id, author.token());
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.body().path("error").path("code").asString()).isEqualTo("COMMUNITY_RATE_LIMITED");
        assertThat(limited.response().getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("60");
        address = nextAddress();
        assertThat(bundle(id, null).status()).isEqualTo(200);
    }
}

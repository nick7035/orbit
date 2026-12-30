package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 커뮤니티 API 를 진짜 DB 로 확인해요 (설계 8장). ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
/** 설계도의 "역할 · 모델" 칸 (V88). ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요. */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0"
})
class RecipeRolesDbTest {

    private static final String KEY = "ghp_" + "a1B2c3D4e5".repeat(4);
    private static final String BASE = "/api/community";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private record User(long id, String token, String nickname) {
    }

    private record Reply(int status, JsonNode body, MockHttpServletResponse response) {
        JsonNode data() {
            return body.path("data");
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

    private User owner;
    private User other;

    @BeforeEach
    void setUp() throws Exception {
        owner = member();
        other = member();
    }

    // ------------------------------------------------------------ 도우미

    private User member() throws Exception {
        int n = ++sequence;
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, "roles-mail-" + n + "@x.com", "실명" + n, "오빗" + n);
        User user = new User(id, tokens.issue(id).value(), "r" + n);
        Reply reply = sendJson(put(BASE + "/me"), json.writeValueAsString(Map.of("nickname", user.nickname())), user);
        assertThat(reply.status()).isEqualTo(200);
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

    private static Map<String, Object> form() {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", "역할 시험");
        form.put("category", "APP");
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("prompts", List.of(Map.of("body", "만들어 줘")));
        return form;
    }

    private static Map<String, Object> form(Object roles) {
        Map<String, Object> form = form();
        form.put("roles", roles);
        return form;
    }

    private static Map<String, Object> role(String role, String tool, String model) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("role", role);
        r.put("tool", tool);
        r.put("model", model);
        return r;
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

    private JsonNode detail(long id, User user) throws Exception {
        Reply reply = send(get(BASE + "/recipes/" + id), user);
        assertThat(reply.status()).isEqualTo(200);
        return reply.data();
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private List<Long> listed(String query, User user) throws Exception {
        Reply reply = send(get(BASE + "/recipes" + query), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        List<Long> ids = new ArrayList<>();
        reply.data().path("items").forEach(card -> ids.add(card.path("id").asLong()));
        return ids;
    }

    /** 역할 줄을 DB 에 바로 넣어요 (횟수 제한을 타지 않게) */
    private long insertRecipe(User author, String title, String tool, int roles) {
        long id = jdbc.queryForObject("""
                insert into community.recipes (author_id, title, site_url, tools, models)
                values (?, ?, 'https://example.com', array[?], array['m']) returning id""",
                Long.class, author.id(), title, tool);
        jdbc.update("insert into community.recipe_prompts (recipe_id, position, body) values (?, 1, 'p')", id);
        for (int i = 1; i <= roles; i++) {
            jdbc.update("insert into community.recipe_roles (recipe_id, position, role, tool) values (?, ?, ?, 'T')",
                    id, i, "역할" + i);
        }
        return id;
    }

    // ------------------------------------------------------------ 올리기 · 읽기 · 고치기

    @Test
    void 올리고_읽으면_순서와_값이_같고_고치면_통째로_바뀌어요() throws Exception {
        Map<String, Object> first = role(" 설계 ", " Codex ", "GPT 6");
        first.put("effort", "HIGH");
        first.put("note", " 구조 잡기 ");
        long id = recipe(form(List.of(first, role("검수", "Antigravity", null), role("구현", null, "Gemini 4"))), owner);

        JsonNode roles = detail(id, null).path("roles");
        assertThat(roles).hasSize(3);
        assertThat(roles.get(0).path("role").asString()).isEqualTo("설계");
        assertThat(roles.get(0).path("tool").asString()).isEqualTo("Codex");
        assertThat(roles.get(0).path("model").asString()).isEqualTo("GPT 6");
        assertThat(roles.get(0).path("effort").asString()).isEqualTo("HIGH");
        assertThat(roles.get(0).path("note").asString()).isEqualTo("구조 잡기");
        assertThat(roles.get(1).path("model").isNull()).isTrue();
        assertThat(roles.get(1).path("effort").isNull()).isTrue();
        assertThat(roles.get(2).path("role").asString()).isEqualTo("구현");
        assertThat(count("select count(*) from community.recipe_roles where recipe_id = ?", id)).isEqualTo(3);

        assertThat(update(id, form(List.of(role("테스트", "Cursor", "Auto"))), owner).status()).isEqualTo(200);
        roles = detail(id, null).path("roles");
        assertThat(roles).hasSize(1);
        assertThat(roles.get(0).path("role").asString()).isEqualTo("테스트");

        // 남의 글은 그대로 거절
        assertThat(update(id, form(List.of()), other).status()).isEqualTo(403);
        assertThat(detail(id, null).path("roles")).hasSize(1);

        // 설계도를 지우면 줄도 지워져요
        assertThat(send(delete(BASE + "/recipes/" + id), owner).status()).isEqualTo(200);
        assertThat(count("select count(*) from community.recipe_roles where recipe_id = ?", id)).isZero();
    }

    @Test
    void 역할_칸이_없거나_null_이면_새_글은_빈_목록() throws Exception {
        long none = recipe(form(), owner);
        Map<String, Object> nulled = form();
        nulled.put("roles", null);
        long isNull = recipe(nulled, owner);
        long empty = recipe(form(List.of()), owner);
        for (long id : List.of(none, isNull, empty)) {
            assertThat(detail(id, null).path("roles")).isEmpty();
            assertThat(count("select count(*) from community.recipe_roles where recipe_id = ?", id)).isZero();
        }
    }

    @Test
    void 고치기는_칸이_없으면_있던_역할을_두고_빈_목록이면_지워요() throws Exception {
        long id = recipe(form(List.of(role("설계", "Codex", "GPT 6"), role("검수", "Gemini CLI", null))), owner);
        // 칸이 없는 요청 (예전 화면): 역할은 그대로, 도구 · 모델은 역할의 것까지 다시 합쳐져요
        Map<String, Object> old = form();
        old.put("title", "제목만 바꿔요");
        assertThat(update(id, old, owner).status()).isEqualTo(200);
        JsonNode data = detail(id, null);
        assertThat(data.path("title").asString()).isEqualTo("제목만 바꿔요");
        assertThat(data.path("roles")).hasSize(2);
        assertThat(texts(data.path("tools"))).containsExactly("Claude Code", "Codex", "Gemini CLI");
        assertThat(texts(data.path("models"))).containsExactly("Claude Sonnet", "GPT 6");

        // null 도 칸이 없는 것과 같아요
        Map<String, Object> nulled = form();
        nulled.put("roles", null);
        assertThat(update(id, nulled, owner).status()).isEqualTo(200);
        assertThat(detail(id, null).path("roles")).hasSize(2);

        // 칸이 없는 요청이어도 남의 글은 거절
        assertThat(update(id, old, other).status()).isEqualTo(403);
        assertThat(detail(id, null).path("roles")).hasSize(2);

        // [] 는 모두 지우기. 이미 더해진 도구 · 모델은 보낸 값만 남아요
        assertThat(update(id, form(List.of()), owner).status()).isEqualTo(200);
        data = detail(id, null);
        assertThat(data.path("roles")).isEmpty();
        assertThat(texts(data.path("tools"))).containsExactly("Claude Code");
    }

    // ------------------------------------------------------------ 도구 · 모델 합치기

    @Test
    void 역할에만_있는_도구_모델이_더해지고_대소문자만_다르면_하나로() throws Exception {
        Map<String, Object> f = form(List.of(role("설계", "codex", "claude sonnet"), role("구현", "CODEX", "GPT 6"),
                role("검수", "Cursor", "gpt 6")));
        long id = recipe(f, owner);
        JsonNode data = detail(id, null);
        // 이미 있는 표기가 먼저 (Claude Sonnet), 역할 줄끼리는 앞 표기 (codex, GPT 6)
        assertThat(texts(data.path("tools"))).containsExactly("Claude Code", "codex", "Cursor");
        assertThat(texts(data.path("models"))).containsExactly("Claude Sonnet", "GPT 6");
        JsonNode roles = data.path("roles");
        assertThat(roles.get(0).path("model").asString()).isEqualTo("Claude Sonnet");
        assertThat(roles.get(1).path("tool").asString()).isEqualTo("codex");
        assertThat(roles.get(2).path("model").asString()).isEqualTo("GPT 6");
    }

    @Test
    void 도구가_비어도_역할에_도구가_있으면_통과() throws Exception {
        Map<String, Object> f = form(List.of(role("설계", "Codex", "GPT 6")));
        f.put("tools", List.of());
        f.put("models", List.of());
        long id = recipe(f, owner);
        JsonNode data = detail(id, null);
        assertThat(texts(data.path("tools"))).containsExactly("Codex");
        assertThat(texts(data.path("models"))).containsExactly("GPT 6");

        // 역할도 없으면 지금처럼 400
        Map<String, Object> bare = form();
        bare.put("tools", List.of());
        Reply reply = create(bare, owner);
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.fields()).contains("tools");
    }

    @Test
    void 합쳐서_10개까지는_통과하고_11개면_400_저장_안_됨() throws Exception {
        List<String> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ten.add("도구" + i);
        }
        // 고른 것 10개 + 표기만 다른 역할은 10개
        Map<String, Object> ok = form(List.of(role("설계", "도구0".toLowerCase(), "Claude Sonnet".toUpperCase())));
        ok.put("tools", ten);
        long id = recipe(ok, owner);
        assertThat(detail(id, null).path("tools")).hasSize(10);

        long before = count("select count(*) from community.recipes where author_id = ?", owner.id());
        Map<String, Object> over = form(List.of(role("설계", "새 도구", "Claude Sonnet")));
        over.put("tools", ten);
        Reply reply = create(over, owner);
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.fields()).contains("tools");
        assertThat(reply.text()).contains("역할에 적은 것까지 합쳐 10개까지");
        assertThat(count("select count(*) from community.recipes where author_id = ?", owner.id())).isEqualTo(before);
    }

    // ------------------------------------------------------------ 400

    @Test
    void 잘못된_역할은_400() throws Exception {
        Map<String, Object> blankRole = role("   ", "Codex", null);
        assertThat(create(form(List.of(blankRole)), owner).fields()).contains("roles[0].role");
        Map<String, Object> noRole = role(null, "Codex", null);
        assertThat(create(form(List.of(noRole)), owner).fields()).contains("roles[0].role");

        Reply nobody = create(form(List.of(role("설계", " ", ""))), owner);
        assertThat(nobody.status()).isEqualTo(400);
        assertThat(nobody.fields()).contains("roles[0].model");
        assertThat(nobody.text()).contains("도구나 모델 중 하나는 적어 주세요");

        Map<String, Object> badEffort = role("설계", "Codex", null);
        badEffort.put("effort", "EXTREME");
        assertThat(create(form(List.of(badEffort)), owner).fields()).contains("roles[0].effort");

        List<Object> eleven = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            eleven.add(role("역할" + i, "Codex", null));
        }
        Reply many = create(form(eleven), owner);
        assertThat(many.status()).isEqualTo(400);
        assertThat(many.fields()).contains("roles");

        assertThat(create(form(List.of(role("가".repeat(41), "Codex", null))), owner).fields())
                .contains("roles[0].role");
        assertThat(create(form(List.of(role("설계", "나".repeat(41), null))), owner).fields())
                .contains("roles[0].tool");
        Map<String, Object> longNote = role("설계", "Codex", null);
        longNote.put("note", "다".repeat(201));
        assertThat(create(form(List.of(longNote)), owner).fields()).contains("roles[0].note");
        Map<String, Object> lines = role("설계", "Codex", null);
        lines.put("note", "한 줄\n두 줄");
        assertThat(create(form(List.of(lines)), owner).fields()).contains("roles[0].note");

        List<Object> withNull = new ArrayList<>();
        withNull.add(null);
        Reply empty = create(form(withNull), owner);
        assertThat(empty.status()).isEqualTo(400);
        assertThat(empty.fields()).contains("roles[0]");
        assertThat(count("select count(*) from community.recipes where author_id = ?", owner.id())).isZero();
    }

    @Test
    void 역할의_비밀_키는_칸_이름으로_알려_줘요() throws Exception {
        Map<String, Object> secret = role("설계", "Codex", null);
        secret.put("note", KEY);
        Reply reply = create(form(List.of(secret)), owner);
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.fields()).contains("roles[0].note");
        assertThat(reply.text()).doesNotContain(KEY);
    }

    @Test
    void DB_는_빈_글과_도구_모델이_모두_없는_줄을_막아요() {
        long id = insertRecipe(owner, "표 시험", "T", 0);
        for (String sql : List.of(
                "insert into community.recipe_roles (recipe_id, position, role, tool) values (?, 1, ' ', 'T')",
                "insert into community.recipe_roles (recipe_id, position, role) values (?, 1, '설계')",
                "insert into community.recipe_roles (recipe_id, position, role, tool, note) values (?, 1, '설계', 'T', ' ')",
                "insert into community.recipe_roles (recipe_id, position, role, tool, effort) values (?, 1, '설계', 'T', 'X')",
                "insert into community.recipe_roles (recipe_id, position, role, tool) values (?, 11, '설계', 'T')")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(sql, id))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }

    // ------------------------------------------------------------ 거르기 · 카드

    @Test
    void 멀티_에이전트만_거르고_다른_조건과_함께_써요() throws Exception {
        String tool = "multi-" + (++sequence);
        long zero = insertRecipe(owner, "역할 없음 " + tool, tool, 0);
        long one = insertRecipe(owner, "역할 하나 " + tool, tool, 1);
        long two = insertRecipe(owner, "two-roles " + tool, tool, 2);
        long three = insertRecipe(other, "역할 셋 " + tool, tool, 3);
        long hidden = insertRecipe(other, "숨김 " + tool, tool, 2);
        jdbc.update("update community.recipes set hidden_at = now() where id = ?", hidden);
        insertRecipe(other, "다른 도구", "other-" + sequence, 2);

        assertThat(listed("?tool=" + tool, null)).containsExactlyInAnyOrder(zero, one, two, three);
        assertThat(listed("?tool=" + tool + "&multi=true", null)).containsExactly(three, two);
        assertThat(listed("?tool=" + tool + "&multi=false", null)).hasSize(4);
        assertThat(listed("?tool=" + tool + "&multi=true&q=two-roles", null)).containsExactly(two);

        // 인기 · 이번 주 · 다음 쪽
        jdbc.update("insert into community.recipe_likes (recipe_id, user_id) values (?, ?)", two, other.id());
        jdbc.update("insert into community.recipe_likes (recipe_id, user_id) values (?, ?)", one, owner.id());
        assertThat(listed("?tool=" + tool + "&multi=true&sort=popular", null)).containsExactly(two, three);
        assertThat(listed("?tool=" + tool + "&multi=true&sort=weekly", null)).containsExactly(two);
        assertThat(listed("?tool=" + tool + "&multi=true&page=1", null)).isEmpty();

        assertThat(send(get(BASE + "/recipes?multi=abc"), null).status()).isEqualTo(400);
    }

    @Test
    void 멀티_에이전트_다음_쪽은_겹치지_않고_한_줄_글은_없어요() throws Exception {
        String tool = "paged-" + (++sequence);
        List<Long> multi = new ArrayList<>();
        List<Long> single = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            multi.add(insertRecipe(owner, "둘 " + i, tool, 2));
            if (i % 5 == 0) {
                single.add(insertRecipe(owner, "하나 " + i, tool, 1));
            }
        }
        Reply first = send(get(BASE + "/recipes?tool=" + tool + "&multi=true&page=0"), null);
        Reply second = send(get(BASE + "/recipes?tool=" + tool + "&multi=true&page=1"), null);
        assertThat(first.data().path("items")).hasSize(24);
        assertThat(first.data().path("hasNext").asBoolean()).isTrue();
        assertThat(second.data().path("items")).hasSize(1);
        assertThat(second.data().path("hasNext").asBoolean()).isFalse();
        List<Long> all = new ArrayList<>(listed("?tool=" + tool + "&multi=true&page=0", null));
        all.addAll(listed("?tool=" + tool + "&multi=true&page=1", null));
        assertThat(all).hasSize(25).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(multi)
                .doesNotContainAnyElementsOf(single);
    }

    @Test
    void 카드의_roleCount_는_목록_저장_목록_콘테스트에서_같아요() throws Exception {
        String tool = "count-" + (++sequence);
        long two = insertRecipe(owner, "둘 " + tool, tool, 2);
        long none = insertRecipe(owner, "없음 " + tool, tool, 0);

        Reply list = send(get(BASE + "/recipes?tool=" + tool), null);
        assertThat(roleCount(list.data().path("items"), two)).isEqualTo(2);
        assertThat(roleCount(list.data().path("items"), none)).isZero();

        assertThat(send(put(BASE + "/recipes/" + two + "/save"), other).status()).isEqualTo(200);
        Reply saved = send(get(BASE + "/me/saved"), other);
        assertThat(roleCount(saved.data().path("items"), two)).isEqualTo(2);

        long contest = jdbc.queryForObject("insert into community.contests (title, starts_at, ends_at) "
                + "values ('역할 회차', now() - interval '2 days', now() + interval '2 days') returning id", Long.class);
        jdbc.update("insert into community.contest_entries (contest_id, recipe_id, author_id) values (?, ?, ?)",
                contest, two, owner.id());
        Reply entries = send(get(BASE + "/contests/" + contest + "/entries"), null);
        assertThat(entries.status()).as(entries.text()).isEqualTo(200);
        assertThat(roleCount(entries.data().path("items"), two)).isEqualTo(2);
    }

    private static int roleCount(JsonNode items, long id) {
        for (JsonNode card : items) {
            if (card.path("id").asLong() == id) {
                return card.path("roleCount").asInt(-1);
            }
        }
        return -1;
    }
}

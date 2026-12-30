package com.orbit.community;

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
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 설계도의 카테고리 칸 (V90). ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요. */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0"
})
class RecipeCategoryDbTest {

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
                Long.class, "cat-mail-" + n + "@x.com", "실명" + n, "오빗" + n);
        User user = new User(id, tokens.issue(id).value(), "c" + n);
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

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }


    private Map<String, Object> form(String title, String category, String tag) {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", title);
        if (category != null) {
            form.put("category", category);
        }
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of(tag));
        form.put("models", List.of("Claude Sonnet"));
        form.put("prompts", List.of(Map.of("body", "만들어 줘")));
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

    private JsonNode detail(long id, User user) throws Exception {
        Reply reply = send(get(BASE + "/recipes/" + id), user);
        assertThat(reply.status()).isEqualTo(200);
        return reply.data();
    }

    private String tag() {
        return "cattool" + (++sequence);
    }

    /** 목록의 번호들 (새 글이 앞) */
    private List<Long> listed(String query, User user) throws Exception {
        Reply reply = send(get(BASE + "/recipes" + query), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        List<Long> ids = new ArrayList<>();
        reply.data().path("items").forEach(card -> ids.add(card.path("id").asLong()));
        return ids;
    }

    /** 글을 DB 에 바로 넣어요 (카테고리 null 도 가능) */
    private long insertRecipe(User author, String title, String category, String tag) {
        long id = jdbc.queryForObject("""
                insert into community.recipes (author_id, title, category, site_url, tools, models)
                values (?, ?, ?, 'https://example.com', array[?], array['m']) returning id""",
                Long.class, author.id(), title, category, tag);
        jdbc.update("insert into community.recipe_prompts (recipe_id, position, body) values (?, 1, 'p')", id);
        return id;
    }

    private String stored(long id) {
        return jdbc.queryForObject("select category from community.recipes where id = ?", String.class, id);
    }

    // ------------------------------------------------------------ 올리기 · 읽기

    @Test
    void 올린_카테고리는_상세_목록_저장_목록_콘테스트_카드에서_읽혀요() throws Exception {
        String tag = tag();
        long id = recipe(form("카테고리 읽기 " + tag, "GAME", tag), owner);
        assertThat(stored(id)).isEqualTo("GAME");
        assertThat(detail(id, other).path("category").asString()).isEqualTo("GAME");

        JsonNode card = send(get(BASE + "/recipes?tool=" + tag), other).data().path("items").get(0);
        assertThat(card.path("id").asLong()).isEqualTo(id);
        assertThat(card.path("category").asString()).isEqualTo("GAME");

        send(put(BASE + "/recipes/" + id + "/save"), other);
        JsonNode saved = send(get(BASE + "/me/saved"), other).data().path("items");
        assertThat(saved.get(0).path("category").asString()).isEqualTo("GAME");

        long contest = jdbc.queryForObject("""
                insert into community.contests (title, starts_at, ends_at)
                values ('카테고리 콘테스트', now() - interval '2 day', now() + interval '2 day') returning id""", Long.class);
        jdbc.update("insert into community.contest_entries (contest_id, recipe_id, author_id) values (?, ?, ?)",
                contest, id, owner.id());
        JsonNode entry = send(get(BASE + "/contests/" + contest + "/entries"), other).data().path("items").get(0);
        assertThat(entry.path("id").asLong()).isEqualTo(id);
        assertThat(entry.path("category").asString()).isEqualTo("GAME");
    }

    @Test
    void 값마다_올라가고_앞뒤_공백은_지워요() throws Exception {
        for (String value : List.of("GAME", "WEBSITE", "APP", "ETC")) {
            assertThat(stored(recipe(form("값 " + value, value, tag()), owner))).isEqualTo(value);
        }
        assertThat(stored(recipe(form("공백", "  WEBSITE ", tag()), owner))).isEqualTo("WEBSITE");
    }

    @Test
    void 새_글은_카테고리가_없거나_비었거나_모르는_값이면_400이고_오류는_하나예요() throws Exception {
        String tag = tag();
        Map<String, Object> noField = form("없음", null, tag);
        Map<String, Object> nul = form("널", null, tag);
        nul.put("category", null);
        for (Object value : new Object[] {"", "   ", "\t"}) {
            Map<String, Object> blank = form("빈칸", null, tag);
            blank.put("category", value);
            Reply reply = create(blank, owner);
            assertThat(reply.status()).as(reply.text()).isEqualTo(400);
            assertThat(reply.fields()).containsExactly("category");
        }
        for (Map<String, Object> bad : List.of(noField, nul)) {
            Reply reply = create(bad, owner);
            assertThat(reply.status()).isEqualTo(400);
            assertThat(reply.fields()).containsExactly("category");
            assertThat(reply.text()).contains("새로고침");
        }
        for (String value : List.of("game", "SPORTS", "GAME,APP")) {
            Reply reply = create(form("모르는 값", value, tag), owner);
            assertThat(reply.status()).isEqualTo(400);
            assertThat(reply.fields()).containsExactly("category");
            assertThat(reply.text()).doesNotContain("새로고침");
        }
        Reply tooLong = create(form("긴 값", "G".repeat(21), tag), owner);
        assertThat(tooLong.fields()).containsExactly("category");
        // 다른 칸 오류와는 한 번에 알려요
        Map<String, Object> both = form("   ", null, tag);
        assertThat(create(both, owner).fields()).containsExactlyInAnyOrder("title", "category");
        assertThat(count("select count(*) from community.recipes where tools @> array[?]::text[]", tag)).isZero();
    }

    // ------------------------------------------------------------ 고치기

    @Test
    void 고치기는_카테고리를_바꾸고_칸이_없거나_비면_있던_값을_둬요() throws Exception {
        String tag = tag();
        long id = recipe(form("고치기 " + tag, "GAME", tag), owner);

        assertThat(update(id, form("고치기 " + tag, "WEBSITE", tag), owner).status()).isEqualTo(200);
        assertThat(stored(id)).isEqualTo("WEBSITE");

        Map<String, Object> nul = form("널", null, tag);
        nul.put("category", null);
        Map<String, Object> blank = form("공백", null, tag);
        blank.put("category", "  ");
        Map<String, Object> empty = form("빈 글자", null, tag);
        empty.put("category", "");
        for (Map<String, Object> keep : List.of(form("없음", null, tag), nul, blank, empty)) {
            assertThat(update(id, keep, owner).status()).isEqualTo(200);
            assertThat(stored(id)).isEqualTo("WEBSITE");
            assertThat(detail(id, owner).path("category").asString()).isEqualTo("WEBSITE");
        }

        Reply bad = update(id, form("바뀌면 안 돼요", "SPORTS", tag), owner);
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.fields()).containsExactly("category");
        assertThat(stored(id)).isEqualTo("WEBSITE");
        assertThat(detail(id, owner).path("title").asString()).isEqualTo("빈 글자");
    }

    @Test
    void 카테고리가_null_인_옛_글도_칸_없이_고칠_수_있어요() throws Exception {
        String tag = tag();
        long id = insertRecipe(owner, "옛 글 " + tag, null, tag);
        assertThat(update(id, form("고친 옛 글", null, tag), owner).status()).isEqualTo(200);
        assertThat(stored(id)).isNull();
        assertThat(update(id, form("고친 옛 글", "ETC", tag), owner).status()).isEqualTo(200);
        assertThat(stored(id)).isEqualTo("ETC");
    }

    // ------------------------------------------------------------ 거르기

    @Test
    void 카테고리로_거르고_null_글은_전체에만_나와요() throws Exception {
        String tag = tag();
        long game = insertRecipe(owner, "게임", "GAME", tag);
        long web = insertRecipe(owner, "웹", "WEBSITE", tag);
        long app = insertRecipe(owner, "앱", "APP", tag);
        long etc = insertRecipe(owner, "기타", "ETC", tag);
        long none = insertRecipe(owner, "없음", null, tag);

        assertThat(listed("?tool=" + tag, null)).containsExactly(none, etc, app, web, game);
        assertThat(listed("?tool=" + tag + "&category=GAME", null)).containsExactly(game);
        assertThat(listed("?tool=" + tag + "&category=WEBSITE", null)).containsExactly(web);
        assertThat(listed("?tool=" + tag + "&category=APP", null)).containsExactly(app);
        assertThat(listed("?tool=" + tag + "&category=ETC", null)).containsExactly(etc);
        // 도구 없이 걸어도 맞는 글이 나와요 (다른 글이 있어도 이 글은 포함, 다른 값 글은 없음)
        List<Long> onlyGame = listed("?category=GAME", null);
        assertThat(onlyGame).contains(game).doesNotContain(web, app, etc, none);
        // 빈 값은 전체
        assertThat(listed("?tool=" + tag + "&category=", null)).containsExactly(none, etc, app, web, game);
        assertThat(listed("?tool=" + tag + "&category= ", null)).containsExactly(none, etc, app, web, game);
        // 모르는 값은 400
        Reply bad = send(get(BASE + "/recipes?category=SPORTS"), null);
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.fields()).containsExactly("category");
        assertThat(send(get(BASE + "/recipes?category=game"), null).status()).isEqualTo(400);
    }

    @Test
    void 거르기는_검색_도구_multi_정렬_쪽과_함께_써요() throws Exception {
        String tag = tag();
        long gameA = insertRecipe(owner, "별빛 게임 " + tag, "GAME", tag);
        long gameB = insertRecipe(owner, "달빛 게임 " + tag, "GAME", tag);
        long app = insertRecipe(owner, "별빛 앱 " + tag, "APP", tag);
        // 검색어
        assertThat(listed("?tool=" + tag + "&category=GAME&q=" + "별빛", null)).containsExactly(gameA);
        assertThat(listed("?tool=" + tag + "&category=APP&q=" + "별빛", null)).containsExactly(app);
        assertThat(listed("?tool=" + tag + "&category=APP&q=" + "달빛", null)).isEmpty();
        // 다른 도구
        assertThat(listed("?tool=" + tag + "x&category=GAME", null)).isEmpty();
        // multi: 역할이 2줄 이상인 글만
        for (long id : List.of(gameB, app)) {
            jdbc.update("insert into community.recipe_roles (recipe_id, position, role, tool) values (?, 1, '설계', 'a')", id);
            jdbc.update("insert into community.recipe_roles (recipe_id, position, role, tool) values (?, 2, '구현', 'b')", id);
        }
        assertThat(listed("?tool=" + tag + "&category=GAME&multi=true", null)).containsExactly(gameB);
        assertThat(listed("?tool=" + tag + "&category=APP&multi=true", null)).containsExactly(app);
        assertThat(listed("?tool=" + tag + "&category=GAME&multi=false", null)).containsExactly(gameB, gameA);
        // 좋아요 순 · 이번 주
        insertLike(gameA, other, 0);
        assertThat(listed("?tool=" + tag + "&category=GAME&sort=popular", null)).containsExactly(gameA, gameB);
        assertThat(listed("?tool=" + tag + "&category=GAME&sort=weekly", null)).containsExactly(gameA);
        assertThat(listed("?tool=" + tag + "&category=APP&sort=weekly", null)).isEmpty();
    }

    private void insertLike(long recipeId, User who, int daysAgo) {
        jdbc.update("insert into community.recipe_likes (recipe_id, user_id, created_at)"
                + " values (?, ?, now() - make_interval(days => ?))", recipeId, who.id(), daysAgo);
    }

    @Test
    void 거르기는_다음_쪽에서도_이어져요() throws Exception {
        String tag = tag();
        List<Long> games = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            games.add(insertRecipe(owner, "게임 " + i, "GAME", tag));
        }
        insertRecipe(owner, "앱 하나", "APP", tag);
        insertRecipe(owner, "없음 하나", null, tag);
        Reply first = send(get(BASE + "/recipes?tool=" + tag + "&category=GAME"), null);
        assertThat(first.data().path("items").size()).isEqualTo(24);
        assertThat(first.data().path("hasNext").asBoolean()).isTrue();
        Reply second = send(get(BASE + "/recipes?tool=" + tag + "&category=GAME&page=1"), null);
        assertThat(second.data().path("items").size()).isEqualTo(1);
        assertThat(second.data().path("hasNext").asBoolean()).isFalse();
        assertThat(second.data().path("items").get(0).path("id").asLong()).isEqualTo(games.get(0));
    }

    @Test
    void 숨긴_글은_카테고리로_걸어도_안_나와요() throws Exception {
        String tag = tag();
        long shown = insertRecipe(owner, "보이는 글", "GAME", tag);
        long hidden = insertRecipe(owner, "숨긴 글", "GAME", tag);
        jdbc.update("update community.recipes set hidden_at = now() where id = ?", hidden);
        assertThat(listed("?tool=" + tag + "&category=GAME", other)).containsExactly(shown);
        assertThat(listed("?tool=" + tag + "&category=GAME", owner)).containsExactly(shown);
    }
}

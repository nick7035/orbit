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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * "이 설계도로 만들었어요" 결과물(V87)과 사진(V89) · 도구(V93)를 진짜 DB 로 확인해요.
 * 설정 · 속성은 CommunityDbTest 와 똑같이 맞춰 같은 컨텍스트를 써요. ORBIT_TEST_DB 가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0", "orbit.community.admin-emails= , Community-Admin@X.com "
})
class ResultDbTest {

    private static final String BASE = "/api/community";
    private static final String ADMIN_EMAIL = "community-admin@x.com";
    private static final String KEY = "ghp_" + "a1B2c3D4e5".repeat(4);

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000) + 8_000_000;

    private record User(long id, String token, String email) {
    }

    private record Reply(int status, JsonNode body, MockHttpServletResponse response) {
        JsonNode data() {
            return body.path("data");
        }

        String code() {
            return body.path("error").path("code").asString();
        }

        String text() {
            return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        }
    }

    private User author;
    private User me;
    private User other;
    private User admin;
    private long recipeId;

    @BeforeEach
    void setUp() throws Exception {
        author = member();
        me = member();
        other = member();
        admin = admin();
        recipeId = recipe(author);
        followed(recipeId, me);
    }

    // ------------------------------------------------------------ 도우미

    private User member() throws Exception {
        int n = ++sequence;
        String email = "rs-mail-" + n + "@x.com";
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, email, "실명" + n, "오빗" + n);
        User user = new User(id, tokens.issue(id).value(), email);
        assertThat(sendJson(put(BASE + "/me"), "{\"nickname\":\"r" + n + "\"}", user).status()).isEqualTo(200);
        return user;
    }

    private User admin() throws Exception {
        List<Long> ids = jdbc.queryForList("select id from users where email = ?", Long.class, ADMIN_EMAIL);
        long id = ids.isEmpty()
                ? jdbc.queryForObject("insert into users (email, name, nickname) values (?, '운영자실명', '운영자별명') "
                        + "returning id", Long.class, ADMIN_EMAIL)
                : ids.get(0);
        User user = new User(id, tokens.issue(id).value(), ADMIN_EMAIL);
        if (jdbc.queryForList("select nickname from community.community_profiles where user_id = ? "
                + "and nickname is not null", String.class, id).isEmpty()) {
            assertThat(sendJson(put(BASE + "/me"), "{\"nickname\":\"adminnick\"}", user).status()).isEqualTo(200);
        }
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

    private long recipe(User user) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", "결과물 시험 설계도");
        form.put("category", "APP");
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("durationNote", "3일");
        form.put("workflow", "1. 화면 만들기\n2. 서버 붙이기");
        form.put("prompts", List.of(Map.of("body", "만들어 줘")));
        form.put("setups", List.of());
        Reply reply = sendJson(post(BASE + "/recipes"), json.writeValueAsString(form), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("id").asLong();
    }

    /** 발사 기록만 넣어요 (발사 자체는 FollowDbTest 가 봐요) */
    private void followed(long recipe, User user) {
        jdbc.update("insert into community.recipe_follows (recipe_id, user_id, team_id, milestone_id, task_count) "
                + "values (?, ?, 0, 0, 0)", recipe, user.id());
    }

    private Reply list(long recipe, int page, User user) throws Exception {
        return send(get(BASE + "/recipes/" + recipe + "/results?page=" + page), user);
    }

    /** 지금 올라간 내 결과물의 수정 시각. 없으면 null (화면도 창을 열 때 이 값을 기억해요) */
    private String baseOf(long recipe, User user) {
        return user == null ? null : jdbc.queryForList("select updated_at from community.recipe_results "
                + "where recipe_id = ? and author_id = ?", java.sql.Timestamp.class, recipe, user.id())
                .stream().findFirst().map(t -> t.toInstant().toString()).orElse(null);
    }

    /** 방금 창을 열어 올리거나 고쳐요 */
    private Reply save(long recipe, String siteUrl, String note, User user) throws Exception {
        return save(recipe, siteUrl, note, baseOf(recipe, user), user);
    }

    private Reply save(long recipe, String siteUrl, String note, String base, User user) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("baseUpdatedAt", base);
        form.put("siteUrl", siteUrl);
        form.put("note", note);
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Opus 5.6"));
        form.put("effort", "HIGH");
        return sendJson(put(BASE + "/recipes/" + recipe + "/results/mine"), json.writeValueAsString(form), user);
    }

    private Reply save(User user) throws Exception {
        return save(recipeId, "https://made.example.com", "할 일 앱을 만들었어요", user);
    }

    private Reply remove(long recipe, long resultId, User user) throws Exception {
        return send(delete(BASE + "/recipes/" + recipe + "/results/mine?resultId=" + resultId), user);
    }

    private Reply remove(long recipe, User user) throws Exception {
        return send(delete(BASE + "/recipes/" + recipe + "/results/mine"), user);
    }

    private Reply report(String path, User user) throws Exception {
        return sendJson(post(BASE + path), "{\"reason\":\"SPAM\",\"note\":\"광고 같아요\"}", user);
    }

    private long rows(long recipe) {
        return jdbc.queryForObject("select count(*) from community.recipe_results where recipe_id = ?", Long.class, recipe);
    }

    /** 처리 전 신고 목록에서 이 설계도의 대상들 */
    private List<JsonNode> openTargets(long recipe) throws Exception {
        Reply reply = send(get(BASE + "/admin/reports?status=open"), admin);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        List<JsonNode> out = new ArrayList<>();
        reply.data().path("items").forEach(t -> {
            if (t.path("recipeId").asLong() == recipe) {
                out.add(t);
            }
        });
        return out;
    }

    private JsonNode target(List<JsonNode> targets, String type) {
        return targets.stream().filter(t -> t.path("type").asString().equals(type)).findFirst().orElse(null);
    }

    // ------------------------------------------------------------ 로그인 · 자격

    @Test
    void 로그인_안_하면_읽기는_되고_쓰기는_401() throws Exception {
        Reply read = list(recipeId, 0, null);
        assertThat(read.status()).as(read.text()).isEqualTo(200);
        assertThat(read.data().path("canAdd").asBoolean()).isFalse();
        assertThat(read.data().path("mine").isNull()).isTrue();
        assertThat(save(null).status()).isEqualTo(401);
        assertThat(remove(recipeId, null).status()).isEqualTo(401);
    }

    @Test
    void 발사한_사람만_올리고_쓴_사람은_못_올려요() throws Exception {
        assertThat(list(recipeId, 0, other).data().path("canAdd").asBoolean()).isFalse();
        Reply notFollowed = save(other);
        assertThat(notFollowed.status()).isEqualTo(400);
        assertThat(notFollowed.text()).contains("발사한 뒤에");

        followed(recipeId, author);
        assertThat(list(recipeId, 0, author).data().path("canAdd").asBoolean()).isFalse();
        Reply own = save(author);
        assertThat(own.status()).isEqualTo(400);
        assertThat(own.text()).contains("내 설계도에는");

        assertThat(list(recipeId, 0, me).data().path("canAdd").asBoolean()).isTrue();
        Reply ok = save(me);
        assertThat(ok.status()).as(ok.text()).isEqualTo(200);
        assertThat(ok.data().path("mine").asBoolean()).isTrue();
        assertThat(ok.data().path("author").path("nickname").asString()).startsWith("r");

        Reply after = list(recipeId, 0, me);
        assertThat(after.data().path("canAdd").asBoolean()).isFalse();
        assertThat(after.data().path("mine").path("id").asLong()).isEqualTo(ok.data().path("id").asLong());
        assertThat(after.data().path("total").asLong()).isEqualTo(1);
    }

    @Test
    void 두_번_올리면_하나만_있고_내용이_바뀌어요() throws Exception {
        long first = save(me).data().path("id").asLong();
        Reply second = save(recipeId, "https://second.example.com", "고친 소개", me);
        assertThat(second.status()).isEqualTo(200);
        assertThat(second.data().path("id").asLong()).isEqualTo(first);
        assertThat(rows(recipeId)).isEqualTo(1);
        JsonNode mine = list(recipeId, 0, null).data().path("items").get(0);
        assertThat(mine.path("siteUrl").asString()).isEqualTo("https://second.example.com");
        assertThat(mine.path("note").asString()).isEqualTo("고친 소개");
    }

    @Test
    void 동시에_눌러도_하나() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Integer>> jobs = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                int n = i;
                jobs.add(() -> save(recipeId, "https://same.example.com/" + n, "동시에 " + n, null, me).status());
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(jobs, 60, TimeUnit.SECONDS)) {
                statuses.add(f.get());
            }
            // 먼저 들어간 하나만 올라가고, 나머지는 덮지 않고 알려 줘요
            assertThat(statuses).containsExactlyInAnyOrder(200, 409, 409, 409, 409, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(rows(recipeId)).isEqualTo(1);
    }

    // ------------------------------------------------------------ 칸 검사

    @Test
    void 주소와_소개를_검사해요() throws Exception {
        assertThat(save(recipeId, "javascript:alert(1)", "소개", me).status()).isEqualTo(400);
        assertThat(save(recipeId, "", "소개", me).status()).isEqualTo(400);
        assertThat(save(recipeId, null, "소개", me).status()).isEqualTo(400);
        assertThat(save(recipeId, "https://x.com/" + "a".repeat(500), "소개", me).status()).isEqualTo(400);
        assertThat(save(recipeId, "https://x.com", "", me).status()).isEqualTo(400);
        assertThat(save(recipeId, "https://x.com", "가".repeat(101), me).status()).isEqualTo(400);
        assertThat(save(recipeId, "https://x.com", "두\n줄", me).status()).isEqualTo(400);
        assertThat(save(recipeId, "https://x.com", "가".repeat(100), me).status()).isEqualTo(200);

        Reply secretNote = save(recipeId, "https://x.com", "키는 " + KEY, me);
        assertThat(secretNote.code()).isEqualTo("COMMUNITY_SECRET_FOUND");
        Reply secretUrl = save(recipeId, "https://x.com/?token=" + KEY, "소개", me);
        assertThat(secretUrl.code()).isEqualTo("COMMUNITY_SECRET_FOUND");
        assertThat(list(recipeId, 0, null).data().path("items").get(0).path("note").asString())
                .isEqualTo("가".repeat(100));
    }

    // ------------------------------------------------------------ 설계도 숨김 · 지움

    @Test
    void 숨긴_설계도는_404_설계도를_지우면_결과물도_지워져요() throws Exception {
        assertThat(save(me).status()).isEqualTo(200);
        assertThat(send(put(BASE + "/admin/recipes/" + recipeId + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(save(me).status()).isEqualTo(404);
        assertThat(list(recipeId, 0, me).status()).isEqualTo(404);
        assertThat(list(recipeId, 0, author).data().path("canAdd").asBoolean()).isFalse();
        assertThat(send(delete(BASE + "/admin/recipes/" + recipeId + "/hidden"), admin).status()).isEqualTo(200);

        assertThat(send(delete(BASE + "/recipes/" + recipeId), author).status()).isEqualTo(200);
        assertThat(rows(recipeId)).isZero();
    }

    // ------------------------------------------------------------ 결과물 숨김 · 지움

    @Test
    void 숨긴_결과물은_남에게_안_보이고_지웠다가_다시_올릴_수_없어요() throws Exception {
        long id = save(me).data().path("id").asLong();
        followed(recipeId, other);
        assertThat(save(other).status()).isEqualTo(200);

        assertThat(send(put(BASE + "/admin/results/" + id + "/hidden"), admin).status()).isEqualTo(200);

        JsonNode seen = list(recipeId, 0, other).data();
        assertThat(seen.path("total").asLong()).isEqualTo(1);
        assertThat(seen.path("items")).hasSize(1);
        assertThat(seen.path("items").get(0).path("id").asLong()).isNotEqualTo(id);

        JsonNode mine = list(recipeId, 0, me).data();
        assertThat(mine.path("mine").path("hidden").asBoolean()).isTrue();
        assertThat(mine.path("canAdd").asBoolean()).isFalse();

        JsonNode byAdmin = list(recipeId, 0, admin).data();
        assertThat(byAdmin.path("items")).hasSize(2);

        // 숨긴 것은 못 고쳐요
        Reply edit = save(me);
        assertThat(edit.status()).isEqualTo(400);
        assertThat(edit.text()).contains("수정할 수 없어요");

        // 숨긴 것을 지우면 줄은 남고, 다시 올리기는 막혀요
        assertThat(remove(recipeId, me).status()).isEqualTo(200);
        assertThat(rows(recipeId)).isEqualTo(2);
        JsonNode afterDelete = list(recipeId, 0, me).data();
        assertThat(afterDelete.path("mine").isNull()).isTrue();
        assertThat(afterDelete.path("canAdd").asBoolean()).isFalse();
        assertThat(list(recipeId, 0, admin).data().path("items")).hasSize(1);
        Reply again = save(me);
        assertThat(again.status()).isEqualTo(400);
        assertThat(again.text()).contains("다시 올릴 수 없어요");
        assertThat(remove(recipeId, me).status()).isEqualTo(404);
        // 지운 것은 되살리지 못해요
        assertThat(send(delete(BASE + "/admin/results/" + id + "/hidden"), admin).status()).isEqualTo(404);

        // 안 숨긴 것은 줄을 바로 지워요
        assertThat(remove(recipeId, other).status()).isEqualTo(200);
        assertThat(rows(recipeId)).isEqualTo(1);
        assertThat(save(other).status()).isEqualTo(200);
    }

    @Test
    void 되살리면_다시_보여요() throws Exception {
        long id = save(me).data().path("id").asLong();
        assertThat(send(put(BASE + "/admin/results/" + id + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(list(recipeId, 0, null).data().path("total").asLong()).isZero();
        assertThat(send(delete(BASE + "/admin/results/" + id + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(list(recipeId, 0, null).data().path("total").asLong()).isEqualTo(1);
        assertThat(send(put(BASE + "/admin/results/" + id + "/hidden"), me).status()).isEqualTo(403);
    }

    // ------------------------------------------------------------ 신고

    @Test
    void 결과물_신고와_설계도_신고는_따로예요() throws Exception {
        long id = save(me).data().path("id").asLong();

        assertThat(report("/results/" + id + "/report", me).status()).isEqualTo(400); // 내 결과물
        assertThat(report("/results/" + id + "/report", other).status()).isEqualTo(200);
        assertThat(report("/results/" + id + "/report", other).status()).isEqualTo(200); // 중복은 조용히 무시
        assertThat(report("/results/999999999/report", other).status()).isEqualTo(404);

        List<JsonNode> targets = openTargets(recipeId);
        assertThat(target(targets, "RECIPE")).isNull();
        JsonNode result = target(targets, "RESULT");
        assertThat(result.path("resultId").asLong()).isEqualTo(id);
        assertThat(result.path("reportCount").asLong()).isEqualTo(1);
        assertThat(result.path("resultNote").asString()).isEqualTo("할 일 앱을 만들었어요");
        assertThat(result.path("resultUrl").asString()).isEqualTo("https://made.example.com");
        assertThat(result.path("author").path("nickname").asString())
                .isEqualTo(list(recipeId, 0, null).data().path("items").get(0).path("author").path("nickname").asString());
        assertThat(result.path("notes").get(0).path("note").asString()).isEqualTo("광고 같아요");

        // 설계도 신고를 닫아도 결과물 신고는 남아요
        assertThat(report("/recipes/" + recipeId + "/report", other).status()).isEqualTo(200);
        targets = openTargets(recipeId);
        assertThat(target(targets, "RECIPE").path("reportCount").asLong()).isEqualTo(1);
        assertThat(send(post(BASE + "/admin/recipes/" + recipeId + "/dismiss"), admin).status()).isEqualTo(200);
        targets = openTargets(recipeId);
        assertThat(target(targets, "RECIPE")).isNull();
        assertThat(target(targets, "RESULT")).isNotNull();

        // 반대로: 결과물 신고를 닫아도 설계도 신고는 남아요
        User third = member();
        assertThat(report("/recipes/" + recipeId + "/report", third).status()).isEqualTo(200);
        assertThat(send(post(BASE + "/admin/results/" + id + "/dismiss"), admin).status()).isEqualTo(200);
        targets = openTargets(recipeId);
        assertThat(target(targets, "RESULT")).isNull();
        assertThat(target(targets, "RECIPE").path("reportCount").asLong()).isEqualTo(1);

        // 결과물을 숨기면 그 신고만 닫혀요
        assertThat(report("/results/" + id + "/report", third).status()).isEqualTo(200);
        assertThat(send(put(BASE + "/admin/results/" + id + "/hidden"), admin).status()).isEqualTo(200);
        targets = openTargets(recipeId);
        assertThat(target(targets, "RESULT")).isNull();
        assertThat(target(targets, "RECIPE")).isNotNull();
        // 숨긴 결과물은 신고할 수 없어요
        assertThat(report("/results/" + id + "/report", third).status()).isEqualTo(404);
    }

    @Test
    void 안_숨긴_결과물을_지우면_신고도_지워져요() throws Exception {
        long id = save(me).data().path("id").asLong();
        assertThat(report("/results/" + id + "/report", other).status()).isEqualTo(200);
        assertThat(remove(recipeId, me).status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from community.recipe_reports where result_id = ?",
                Long.class, id)).isZero();
    }

    @Test
    void 예전_설계도_질문_신고가_그대로예요() throws Exception {
        Reply question = sendJson(post(BASE + "/recipes/" + recipeId + "/comments"), "{\"body\":\"질문이에요\"}", me);
        assertThat(question.status()).isEqualTo(200);
        long commentId = question.data().path("id").asLong();
        assertThat(report("/comments/" + commentId + "/report", other).status()).isEqualTo(200);
        assertThat(report("/recipes/" + recipeId + "/report", other).status()).isEqualTo(200);

        List<JsonNode> targets = openTargets(recipeId);
        assertThat(targets).hasSize(2);
        JsonNode comment = target(targets, "COMMENT");
        assertThat(comment.path("commentId").asLong()).isEqualTo(commentId);
        assertThat(comment.path("resultId").isNull()).isTrue();
        assertThat(target(targets, "RECIPE").path("commentId").isNull()).isTrue();

        assertThat(send(put(BASE + "/admin/comments/" + commentId + "/hidden"), admin).status()).isEqualTo(200);
        targets = openTargets(recipeId);
        assertThat(targets).hasSize(1);
        assertThat(send(put(BASE + "/admin/recipes/" + recipeId + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(openTargets(recipeId)).isEmpty();
    }

    // ------------------------------------------------------------ 횟수 제한

    @Test
    void 거절된_요청은_세지_않고_넘으면_429() throws Exception {
        User user = member();
        for (int i = 0; i < 25; i++) {
            assertThat(save(recipeId, "https://x.com", "소개", user).status()).isEqualTo(400); // 발사 안 함
            assertThat(save(recipeId, "javascript:x", "소개", user).status()).isEqualTo(400);
        }
        followed(recipeId, user);
        for (int i = 0; i < 20; i++) {
            assertThat(save(recipeId, "https://x.com/" + i, "소개 " + i, user).status()).isEqualTo(200);
        }
        Reply limited = save(recipeId, "https://x.com", "소개", user);
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.code()).isEqualTo("COMMUNITY_RATE_LIMITED");
    }

    // ------------------------------------------------------------ 목록

    @Test
    void 열두_개씩_더_보기에_빠지거나_겹치는_것이_없어요() throws Exception {
        List<Long> made = new ArrayList<>();
        for (int i = 0; i < 27; i++) {
            User user = member();
            followed(recipeId, user);
            made.add(save(recipeId, "https://x.com/" + i, "결과물 " + i, user).data().path("id").asLong());
        }
        Set<Long> seen = new HashSet<>();
        List<Long> order = new ArrayList<>();
        int page = 0;
        while (true) {
            JsonNode data = list(recipeId, page, null).data();
            assertThat(data.path("total").asLong()).isEqualTo(27);
            assertThat(data.path("items").size()).isLessThanOrEqualTo(12);
            data.path("items").forEach(t -> {
                assertThat(seen.add(t.path("id").asLong())).isTrue();
                order.add(t.path("id").asLong());
            });
            if (!data.path("hasNext").asBoolean()) {
                break;
            }
            page++;
        }
        assertThat(page).isEqualTo(2);
        assertThat(seen).containsExactlyInAnyOrderElementsOf(made);
        assertThat(order).isSortedAccordingTo((a, b) -> Long.compare(b, a));
        assertThat(list(recipeId, -1, null).status()).isEqualTo(400);
    }

    @Test
    void 응답에_회원_번호와_이메일이_없어요() throws Exception {
        save(me);
        followed(recipeId, other);
        long id = save(other).data().path("id").asLong();
        assertThat(report("/results/" + id + "/report", me).status()).isEqualTo(200);
        recipe(me);
        String name = send(get(BASE + "/me"), me).data().path("nickname").asString();
        Reply recipes = send(get(BASE + "/profiles/recipes").param("nickname", name), null);
        Reply results = send(get(BASE + "/profiles/results").param("nickname", name), null);
        assertThat(recipes.data().path("items").size()).isPositive();
        assertThat(results.data().path("items").size()).isPositive();
        for (Reply reply : List.of(list(recipeId, 0, null), list(recipeId, 0, me), list(recipeId, 0, admin),
                send(get(BASE + "/profiles").param("nickname", name), null),
                recipes, results,
                send(get(BASE + "/admin/reports?status=open"), admin))) {
            assertThat(reply.status()).isEqualTo(200);
            String text = reply.text();
            assertThat(text).doesNotContain(me.email()).doesNotContain(other.email()).doesNotContain("실명")
                    .doesNotContain("authorId").doesNotContain("userId").doesNotContain("email");
        }
        JsonNode item = list(recipeId, 0, null).data().path("items").get(0);
        Set<String> fields = new HashSet<>();
        item.propertyNames().forEach(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("id", "author", "siteUrl", "note", "images", "tools", "models", "effort",
                "createdAt", "mine", "hidden");
        Set<String> authorFields = new HashSet<>();
        item.path("author").propertyNames().forEach(authorFields::add);
        assertThat(authorFields).containsExactlyInAnyOrder("nickname", "avatar");
    }

    // ------------------------------------------------------------ 사진 (V89)

    private String photo(User user) throws Exception {
        var out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", out)).isTrue();
        Reply reply = upload(out.toByteArray(), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("token").asString();
    }

    private Reply upload(byte[] bytes, User user) throws Exception {
        return send(multipart(BASE + "/results/images")
                .file(new MockMultipartFile("file", "a.bin", "application/octet-stream", bytes)), user);
    }

    private Reply savePhotos(User user, List<String> tokens) throws Exception {
        return savePhotos(user, tokens, baseOf(recipeId, user));
    }

    private Reply savePhotos(User user, List<String> tokens, String base) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("siteUrl", "https://made.example.com");
        form.put("note", "사진도 올려요");
        form.put("baseUpdatedAt", base);
        form.put("imageTokens", tokens);
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Opus 5.6"));
        form.put("effort", "HIGH");
        return sendJson(put(BASE + "/recipes/" + recipeId + "/results/mine"), json.writeValueAsString(form), user);
    }

    private int open(String token) throws Exception {
        return send(get(BASE + "/images/" + token), null).status();
    }

    private static List<String> tokensOf(JsonNode result) {
        List<String> out = new ArrayList<>();
        result.path("images").forEach(i -> out.add(i.path("token").asString()));
        return out;
    }

    private String keyOf(String token) {
        return jdbc.queryForObject("select storage_key from community.recipe_result_images where token = ?",
                String.class, token);
    }

    private boolean stored(String key) {
        return jdbc.queryForObject("select count(*) from file_blobs where storage_key = ?", Long.class, key) == 1;
    }

    private long photoRows(String token) {
        return jdbc.queryForObject("select count(*) from community.recipe_result_images where token = ?", Long.class, token);
    }

    @Test
    void 결과물_수정_시각은_나만_받고_오래된_저장은_막아요() throws Exception {
        String base = save(me).data().path("updatedAt").asString();
        String token = photo(me);
        Reply saved = savePhotos(me, List.of(token), base);
        assertThat(saved.status()).isEqualTo(200);
        assertThat(list(recipeId, 0, admin).data().path("items").get(0).has("updatedAt")).isFalse();
        Reply stale = savePhotos(me, List.of(), base);
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("COMMUNITY_EDIT_CONFLICT");
        assertThat(list(recipeId, 0, me).data().path("mine")).isEqualTo(saved.data());
        assertThat(open(token)).isEqualTo(200);
        remove(recipeId, me);
        assertThat(savePhotos(me, List.of(), base).code()).isEqualTo("COMMUNITY_EDIT_CONFLICT");
        assertThat(save(me).status()).isEqualTo(200);
    }

    @Test
    void 두_창에서_처음_올리면_뒤의_것이_앞의_글과_사진을_덮지_않아요() throws Exception {
        String token = photo(me);
        Reply first = savePhotos(me, List.of(token), null);
        assertThat(first.status()).as(first.text()).isEqualTo(200);
        Reply second = savePhotos(me, List.of(), null);
        assertThat(second.status()).isEqualTo(409);
        assertThat(second.code()).isEqualTo("COMMUNITY_EDIT_CONFLICT");
        assertThat(list(recipeId, 0, me).data().path("mine")).isEqualTo(first.data());
        assertThat(open(token)).isEqualTo(200);
        // 알고도 "그래도 저장"을 누르면 화면이 새 시각을 받아 보내요
        assertThat(savePhotos(me, List.of(), first.data().path("updatedAt").asString()).status()).isEqualTo(200);
    }

    @Test
    void 옛_창에서_지워도_새로_올린_결과물은_남아요() throws Exception {
        long old = save(me).data().path("id").asLong();
        assertThat(remove(recipeId, old, me).status()).isEqualTo(200);
        long now = save(me).data().path("id").asLong();
        assertThat(now).isNotEqualTo(old);
        assertThat(remove(recipeId, old, me).status()).isEqualTo(404);
        assertThat(rows(recipeId)).isEqualTo(1);
        assertThat(remove(recipeId, now, me).status()).isEqualTo(200);
        assertThat(rows(recipeId)).isZero();
    }

    @Test
    void 사진은_저장한_순서로_보이고_저장하기_전에는_안_열려요() throws Exception {
        String a = photo(me);
        String b = photo(me);
        assertThat(open(a)).isEqualTo(404);
        Reply saved = savePhotos(me, List.of(b, a, b));
        assertThat(saved.status()).as(saved.text()).isEqualTo(200);
        assertThat(tokensOf(saved.data())).containsExactly(b, a);
        JsonNode page = list(recipeId, 0, null).data();
        assertThat(tokensOf(page.path("items").get(0))).containsExactly(b, a);
        assertThat(page.path("items").get(0).path("images").get(0).path("url").asString())
                .isEqualTo(BASE + "/images/" + b);
        assertThat(tokensOf(list(recipeId, 0, me).data().path("mine"))).containsExactly(b, a);
        assertThat(open(a)).isEqualTo(200);
    }

    @Test
    void 고치면_뺀_사진만_파일까지_지우고_안_보내면_그대로_둬요() throws Exception {
        String a = photo(me);
        String b = photo(me);
        savePhotos(me, List.of(a, b));
        String keyA = keyOf(a);
        assertThat(stored(keyA)).isTrue();
        // 사진 칸이 없는 예전 화면
        assertThat(tokensOf(save(me).data())).containsExactly(a, b);
        String c = photo(me);
        assertThat(tokensOf(savePhotos(me, List.of(c, b)).data())).containsExactly(c, b);
        assertThat(photoRows(a)).isZero();
        assertThat(stored(keyA)).isFalse();
        assertThat(open(a)).isEqualTo(404);
        String keyB = keyOf(b);
        assertThat(tokensOf(savePhotos(me, List.of()).data())).isEmpty();
        assertThat(stored(keyB)).isFalse();
    }

    @Test
    void 여섯_장이거나_남의_사진이거나_없는_사진이면_400_이고_아무것도_안_바뀌어요() throws Exception {
        List<String> six = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            six.add(photo(me));
        }
        assertThat(savePhotos(me, six).status()).isEqualTo(400);
        assertThat(savePhotos(me, List.of(photo(other))).status()).isEqualTo(400);
        assertThat(savePhotos(me, List.of("0".repeat(32))).status()).isEqualTo(400);
        assertThat(savePhotos(me, java.util.Arrays.asList((String) null)).status()).isEqualTo(400);
        assertThat(rows(recipeId)).isZero();
        assertThat(savePhotos(me, six.subList(0, 5)).status()).isEqualTo(200);
        // 다른 설계도의 결과물에 이미 붙은 사진
        long second = recipe(author);
        followed(second, me);
        Map<String, Object> form = Map.of("siteUrl", "https://a.example.com", "note", "둘째", "imageTokens", List.of(six.get(0)),
                "tools", List.of("Cursor"), "models", List.of("GPT-6 Luna"), "effort", "LOW");
        assertThat(sendJson(put(BASE + "/recipes/" + second + "/results/mine"), json.writeValueAsString(form), me).status())
                .isEqualTo(400);
        assertThat(tokensOf(list(recipeId, 0, null).data().path("items").get(0))).hasSize(5);
    }

    @Test
    void 사진_올리기는_로그인해야_하고_사진만_돼요() throws Exception {
        assertThat(upload(new byte[] {1, 2, 3}, null).status()).isEqualTo(401);
        assertThat(upload(new byte[] {1, 2, 3}, me).status()).isEqualTo(400);
        assertThat(send(multipart(BASE + "/results/images"), me).status()).isEqualTo(400);
        assertThat(upload("<svg xmlns='http://www.w3.org/2000/svg'/>".getBytes(StandardCharsets.UTF_8), me).status())
                .isEqualTo(400);
    }

    @Test
    void 숨긴_결과물과_숨긴_설계도의_사진은_안_열려요() throws Exception {
        String a = photo(me);
        long id = savePhotos(me, List.of(a)).data().path("id").asLong();
        report("/results/" + id + "/report", other);
        assertThat(resultImagesOf(target(openTargets(recipeId), "RESULT"))).containsExactly(a);
        assertThat(send(put(BASE + "/admin/results/" + id + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(open(a)).isEqualTo(404);
        assertThat(tokensOf(list(recipeId, 0, me).data().path("mine"))).isEmpty();
        assertThat(send(delete(BASE + "/admin/results/" + id + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(open(a)).isEqualTo(200);
        assertThat(send(put(BASE + "/admin/recipes/" + recipeId + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(open(a)).isEqualTo(404);
    }

    private static List<String> resultImagesOf(JsonNode target) {
        List<String> out = new ArrayList<>();
        target.path("resultImages").forEach(i -> out.add(i.path("token").asString()));
        return out;
    }

    @Test
    void 결과물이나_설계도를_지우면_사진_파일도_지워요() throws Exception {
        String a = photo(me);
        savePhotos(me, List.of(a));
        String key = keyOf(a);
        assertThat(remove(recipeId, me).status()).isEqualTo(200);
        assertThat(photoRows(a)).isZero();
        assertThat(stored(key)).isFalse();

        String b = photo(me);
        long id = savePhotos(me, List.of(b)).data().path("id").asLong();
        String keyB = keyOf(b);
        assertThat(send(put(BASE + "/admin/results/" + id + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(remove(recipeId, me).status()).isEqualTo(200);
        assertThat(stored(keyB)).isFalse();

        followed(recipeId, other);
        String c = photo(other);
        savePhotos(other, List.of(c));
        String keyC = keyOf(c);
        assertThat(send(delete(BASE + "/recipes/" + recipeId), author).status()).isEqualTo(200);
        assertThat(photoRows(c)).isZero();
        assertThat(stored(keyC)).isFalse();
    }

    @Test
    void 저장하지_않은_사진은_하루_뒤_다음에_올릴_때_지우고_붙은_사진은_남겨요() throws Exception {
        String unused = photo(me);
        String used = photo(me);
        savePhotos(me, List.of(used));
        String key = keyOf(unused);
        jdbc.update("update community.recipe_result_images set created_at = now() - interval '25 hours' where token in (?, ?)",
                unused, used);
        photo(me);
        assertThat(photoRows(unused)).isZero();
        assertThat(stored(key)).isFalse();
        assertThat(photoRows(used)).isEqualTo(1);
    }

    // ------------------------------------------------------------ 도구 · 모델 · 생각 깊이 (V93)

    private Reply saveUsed(Object tools, Object models, String effort) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("siteUrl", "https://made.example.com");
        form.put("note", "도구도 적어요");
        form.put("baseUpdatedAt", baseOf(recipeId, me));
        form.put("tools", tools);
        form.put("models", models);
        form.put("effort", effort);
        return sendJson(put(BASE + "/recipes/" + recipeId + "/results/mine"), json.writeValueAsString(form), me);
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(x -> out.add(x.asString()));
        return out;
    }

    @Test
    void 도구_모델_생각_깊이는_필수이고_고치면_바뀌어요() throws Exception {
        for (Reply missing : List.of(saveUsed(List.of(), List.of("Claude Opus 5.6"), "HIGH"),
                saveUsed(null, List.of("Claude Opus 5.6"), "HIGH"), saveUsed(List.of(" "), List.of("Claude Opus 5.6"), "HIGH"),
                saveUsed(List.of("Cursor"), List.of(), "HIGH"), saveUsed(List.of("Cursor"), null, "HIGH"),
                saveUsed(List.of("Cursor"), List.of("Claude Opus 5.6"), ""),
                saveUsed(List.of("Cursor"), List.of("Claude Opus 5.6"), null))) {
            assertThat(missing.status()).as(missing.text()).isEqualTo(400);
            assertThat(missing.text()).contains("골라 주세요");
        }
        assertThat(rows(recipeId)).isZero();

        Reply saved = saveUsed(List.of(" Claude Code ", "claude code", "Cursor", " "), List.of("Claude Opus 5.6"), "HIGH");
        assertThat(saved.status()).as(saved.text()).isEqualTo(200);
        JsonNode shown = list(recipeId, 0, null).data().path("items").get(0);
        assertThat(texts(shown.path("tools"))).containsExactly("Claude Code", "Cursor");
        assertThat(texts(shown.path("models"))).containsExactly("Claude Opus 5.6");
        assertThat(shown.path("effort").asString()).isEqualTo("HIGH");

        JsonNode changed = saveUsed(List.of("Codex"), List.of("GPT-6 Luna"), "MAX").data();
        assertThat(texts(changed.path("tools"))).containsExactly("Codex");
        assertThat(texts(changed.path("models"))).containsExactly("GPT-6 Luna");
        assertThat(changed.path("effort").asString()).isEqualTo("MAX");
    }

    @Test
    void 이_칸이_생기기_전에_올린_결과물도_그대로_보여요() throws Exception {
        jdbc.update("insert into community.recipe_results (recipe_id, author_id, site_url, note) values (?, ?, ?, ?)",
                recipeId, me.id(), "https://old.example.com", "예전 결과물");
        JsonNode old = list(recipeId, 0, null).data().path("items").get(0);
        assertThat(texts(old.path("tools"))).isEmpty();
        assertThat(texts(old.path("models"))).isEmpty();
        assertThat(old.path("effort").isNull()).isTrue();
    }

    @Test
    void 도구_모델_생각_깊이가_잘못되면_400() throws Exception {
        List<String> ok = List.of("이름");
        List<String> many = java.util.stream.IntStream.range(0, 11).mapToObj(i -> "도구" + i).toList();
        assertThat(saveUsed(many, ok, "LOW").status()).isEqualTo(400);
        assertThat(saveUsed(ok, many, "LOW").status()).isEqualTo(400);
        assertThat(saveUsed(List.of("가".repeat(41)), ok, "LOW").status()).isEqualTo(400);
        assertThat(saveUsed(List.of("두\n줄"), ok, "LOW").status()).isEqualTo(400);
        assertThat(saveUsed(java.util.Arrays.asList((String) null), ok, "LOW").status()).isEqualTo(400);
        assertThat(saveUsed(ok, ok, "SUPER").status()).isEqualTo(400);
        assertThat(saveUsed(List.of(KEY), ok, "LOW").status()).isGreaterThanOrEqualTo(400);
        assertThat(rows(recipeId)).isZero();
    }

    @Test
    void 운영자_신고_목록에_도구와_모델이_보여요() throws Exception {
        long id = saveUsed(List.of("Cursor"), List.of("GPT-6 Luna"), "LOW").data().path("id").asLong();
        report("/results/" + id + "/report", other);
        report("/recipes/" + recipeId + "/report", other);
        assertThat(texts(target(openTargets(recipeId), "RESULT").path("resultTags"))).containsExactly("Cursor", "GPT-6 Luna");
        assertThat(texts(target(openTargets(recipeId), "RECIPE").path("resultTags"))).isEmpty();
    }
}

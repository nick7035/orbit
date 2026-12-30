package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.cloud.storage.StorageService;
import com.orbit.task.TaskDetailRepository;
import com.orbit.task.TaskService;
import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 발사(따라 만들기, V77)를 진짜 DB 로 확인해요. 설계: docs/커뮤니티-따라만들기-설계.md 3-4 · 6-11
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
class FollowDbTest {

    private static final String BASE = "/api/community";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @MockitoSpyBean StorageService storage;
    @MockitoSpyBean TaskService taskService;
    @MockitoSpyBean TaskDetailRepository details;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000) + 7_000_000;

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
    private User me;

    @BeforeEach
    void setUp() throws Exception {
        author = member();
        me = member();
    }

    // ------------------------------------------------------------ 도우미

    private User member() throws Exception {
        int n = ++sequence;
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, "fw-mail-" + n + "@x.com", "실명" + n, "오빗" + n);
        User user = new User(id, tokens.issue(id).value());
        assertThat(sendJson(put(BASE + "/me"), "{\"nickname\":\"f" + n + "\"}", user).status()).isEqualTo(200);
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

    private long recipe(User user, String title, String workflow, List<Map<String, Object>> setups) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", title);
        form.put("category", "APP");
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("durationNote", "3일");
        form.put("workflow", workflow);
        form.put("prompts", List.of(Map.of("body", "만들어 줘"), Map.of("body", "고쳐 줘")));
        form.put("setups", setups);
        Reply reply = sendJson(post(BASE + "/recipes"), json.writeValueAsString(form), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("id").asLong();
    }

    private long recipe(String title) throws Exception {
        return recipe(author, title, "1. 화면 만들기\n2. 서버 붙이기 → 배포", List.of());
    }

    private Reply follow(long recipeId, Long teamId, User user) throws Exception {
        String body = teamId == null ? "{}" : "{\"teamId\":" + teamId + "}";
        return sendJson(post(BASE + "/recipes/" + recipeId + "/follow"), body, user);
    }

    private Reply repeat(long recipeId, Long teamId, User user, long after) throws Exception {
        return sendJson(post(BASE + "/recipes/" + recipeId + "/follow"),
                "{\"teamId\":" + teamId + ",\"after\":" + after + "}", user);
    }

    private JsonNode existing(long recipeId, User user) throws Exception {
        Reply response = preview(recipeId, user);
        assertThat(response.status()).as(response.text()).isEqualTo(200);
        JsonNode rows = response.data().path("existing");
        assertThat(rows.size()).isEqualTo(1);
        return rows.path(0);
    }

    @Test
    void 미리보기를_읽는_사이_숨기고_고쳐도_숨긴_내용이_안_나와요() throws Exception {
        long id = recipe("숨기기 전 제목");
        assertThat(preview(id, me).text()).contains("숨기기 전 제목");
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var holder = jdbc.getDataSource().getConnection(); var sql = holder.createStatement()) {
            holder.setAutoCommit(false);
            sql.execute("lock table community.recipe_likes in access exclusive mode");
            var reading = pool.submit(() -> preview(id, me));
            for (int i = 0; jdbc.queryForObject("select count(*) from pg_stat_activity where datname = "
                    + "current_database() and wait_event_type = 'Lock'", Long.class) == 0; i++) {
                assertThat(i).as("미리보기가 기다리지 않았어요").isLessThan(200);
                Thread.sleep(50);
            }
            sql.execute("update community.recipes set title = '숨긴 뒤', hidden_at = now() where id = " + id);
            holder.commit();
            Reply reply = reading.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(reply.text()).contains("숨기기 전 제목").doesNotContain("숨긴 뒤");
        } finally {
            pool.shutdownNow();
        }
        assertThat(preview(id, me).status()).isEqualTo(404);
    }

    private Reply preview(long recipeId, User user) throws Exception {
        return send(get(BASE + "/recipes/" + recipeId + "/follow"), user);
    }

    /** API 로 팀 만들기 (만든 사람이 팀장, 보드 칸도 생겨요) */
    private long team(String template, User leader) throws Exception {
        Reply reply = sendJson(post("/api/teams"),
                "{\"name\":\"팀" + (++sequence) + "\",\"template\":\"" + template + "\"}", leader);
        assertThat(reply.status()).as(reply.text()).isEqualTo(201);
        return reply.data().path("team").path("id").asLong();
    }

    private void join(long teamId, User user, String role) {
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, ?)", teamId, user.id(), role);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private List<Long> personalTeams(User user) {
        return jdbc.queryForList("select id from teams where created_by = ? and personal", Long.class, user.id());
    }

    // ------------------------------------------------------------ 발사

    @Test
    void 개인_공간에서_바로_완료하고_가져오면_설정_안내_없이_작업_순서가_돌아와요() throws Exception {
        long id = recipe(author, "다시 가져오기", "1. 화면 만들기\n2. 서버 붙이기",
                List.of(Map.of("kind", "MCP", "name", "깃허브 MCP", "content", "{}")));
        Reply launched = follow(id, null, me);
        assertThat(launched.status()).as(launched.text()).isEqualTo(200);
        long teamId = launched.data().path("teamId").asLong();
        long taskId = launched.data().path("taskId").asLong();
        assertThat(count("select count(*) from task_checklist_items where task_id = ? and title = ? and not done",
                taskId, FollowCards.SETUP_TITLE)).isOne();
        Reply done = send(post("/api/teams/" + teamId + "/tasks/" + taskId + "/complete"), me);
        assertThat(done.status()).as(done.text()).isEqualTo(200);
        Reply imported = send(get(BASE + "/import?teamId=" + teamId), me);
        assertThat(imported.status()).as(imported.text()).isEqualTo(200);
        JsonNode cards = imported.data().path("cards");
        assertThat(cards).hasSize(1);
        assertThat(cards.get(0).path("steps")).extracting(JsonNode::asString).containsExactly("화면 만들기", "서버 붙이기");
    }

    @Test
    void 처음_발사하면_개인_공간_마일스톤_카드가_생기고_두_번째는_같은_공간에() throws Exception {
        long first = recipe("첫 설계도");
        Reply before = preview(first, me);
        assertThat(before.status()).as(before.text()).isEqualTo(200);
        assertThat(before.data().path("personal").isNull()).isTrue();
        assertThat(before.data().path("card").path("items")).hasSize(3);
        assertThat(before.data().path("period").path("days").asInt()).isEqualTo(3);
        assertThat(before.data().path("remainingToday").asInt()).isEqualTo(5);

        Reply one = follow(first, null, me);
        assertThat(one.status()).as(one.text()).isEqualTo(200);
        long teamId = one.data().path("teamId").asLong();
        long milestoneId = one.data().path("milestoneId").asLong();
        assertThat(one.data().path("personalCreated").asBoolean()).isTrue();
        assertThat(one.data().path("taskCount").asInt()).isEqualTo(1);
        assertThat(one.data().path("teamName").asString()).isEqualTo("개인 공간");
        assertThat(personalTeams(me)).containsExactly(teamId);

        // 카드: 할 일 단계 칸에, 마일스톤에 묶여서, 출처 줄과 함께
        List<Map<String, Object>> tasks = jdbc.queryForList("""
                select t.id, t.title, t.description, t.milestone_id, c.stage from tasks t join task_columns c on c.id = t.column_id
                 where t.team_id = ? order by t.number""", teamId);
        assertThat(tasks).extracting(t -> t.get("title")).containsExactly("첫 설계도");
        long taskId = one.data().path("taskId").asLong();
        assertThat(tasks.getFirst().get("id")).isEqualTo(taskId);
        assertThat(existing(first, me).path("cards").path("taskId").asLong()).isEqualTo(taskId);
        assertThat(jdbc.queryForObject("select task_count from community.recipe_follows where milestone_id = ?",
                Integer.class, milestoneId)).isOne();
        var items = jdbc.queryForList("""
                select id, title, done, created_by from task_checklist_items where task_id = ? order by position
                """, taskId);
        assertThat(items).extracting(i -> i.get("title")).containsExactly("화면 만들기", "서버 붙이기", "배포");
        assertThat(items).allSatisfy(i -> {
            assertThat(i.get("done")).isEqualTo(false);
            assertThat(i.get("created_by")).isEqualTo(me.id());
        });
        var check = sendJson(patch("/api/teams/" + teamId + "/tasks/" + taskId + "/checklist/"
                + items.getFirst().get("id")), "{\"done\":true}", me);
        assertThat(check.status()).as(check.text()).isEqualTo(200);
        assertThat(check.data().path(0).path("done").asBoolean()).isTrue();
        assertThat(tasks).allSatisfy(t -> {
            assertThat(((Number) t.get("milestone_id")).longValue()).isEqualTo(milestoneId);
            assertThat(t.get("stage")).isEqualTo("TODO");
            assertThat((String) t.get("description")).isEqualTo("Launchpad 설계도 「첫 설계도」 /community/blueprint/" + first);
        });
        Map<String, Object> milestone = jdbc.queryForMap(
                "select title, end_date - start_date as span from task_milestones where id = ?", milestoneId);
        assertThat(milestone.get("title")).isEqualTo("첫 설계도");
        assertThat(((Number) milestone.get("span")).intValue()).isEqualTo(2);
        // 메뉴: 회의 · 보고서 · 기여도는 꺼져요
        Reply detail = send(get("/api/teams/" + teamId), me);
        assertThat(detail.data().path("team").path("personal").asBoolean()).isTrue();

        long second = recipe("둘째 설계도");
        Reply two = follow(second, null, me);
        assertThat(two.status()).as(two.text()).isEqualTo(200);
        assertThat(two.data().path("teamId").asLong()).isEqualTo(teamId);
        assertThat(two.data().path("personalCreated").asBoolean()).isFalse();
        assertThat(count("select count(*) from task_milestones where team_id = ?", teamId)).isEqualTo(2);

        Reply after = preview(second, me);
        assertThat(after.data().path("personal").path("teamId").asLong()).isEqualTo(teamId);
        assertThat(after.data().path("remainingToday").asInt()).isEqualTo(3);
    }

    @Test
    void 내_팀_목록에_personal_이_나오고_맨_위() throws Exception {
        long normal = team("DEV", me);
        long recipeId = recipe("목록 확인");
        long personal = follow(recipeId, null, me).data().path("teamId").asLong();

        Reply teams = send(get("/api/teams"), me);
        assertThat(teams.data().get(0).path("id").asLong()).isEqualTo(personal);
        assertThat(teams.data().get(0).path("personal").asBoolean()).isTrue();
        for (JsonNode t : teams.data()) {
            if (t.path("id").asLong() == normal) {
                assertThat(t.path("personal").asBoolean()).isFalse();
            }
        }
        Reply mine = send(get("/api/users/me/teams"), me);
        List<Long> personalIds = new ArrayList<>();
        mine.data().forEach(t -> {
            if (t.path("personal").asBoolean()) {
                personalIds.add(t.path("teamId").asLong());
            }
        });
        assertThat(personalIds).containsExactly(personal);
    }

    @Test
    void 개인_공간_직접_만들기는_있으면_그대로_발사와_같은_팀() throws Exception {
        Reply made = send(post("/api/teams/personal"), me);
        assertThat(made.status()).as(made.text()).isEqualTo(200);
        long teamId = made.data().path("team").path("id").asLong();
        assertThat(made.data().path("team").path("personal").asBoolean()).isTrue();
        assertThat(made.data().path("team").path("name").asString()).isEqualTo("개인 공간");
        assertThat(send(post("/api/teams/personal"), me).data().path("team").path("id").asLong()).isEqualTo(teamId);
        // 메뉴: 개인 공간 메뉴만 (팀 대화 · 회의 · 리포트 · 기여도는 아예 없어요)
        String menus = jdbc.queryForObject("select features -> 'menus' from teams where id = ?", String.class, teamId);
        assertThat(menus.replace(" ", "")).contains("{\"on\":true,\"key\":\"calendar\"}", "{\"on\":true,\"key\":\"code\"}")
                .doesNotContain("\"chat\"", "\"meeting\"", "\"reports\"", "\"contribution\"");
        assertThat(made.data().path("team").path("menus").toString()).doesNotContain("\"chat\"", "\"meeting\"");

        Reply launched = follow(recipe("직접 만든 뒤 발사"), null, me);
        assertThat(launched.data().path("teamId").asLong()).isEqualTo(teamId);
        assertThat(launched.data().path("personalCreated").asBoolean()).isFalse();
        assertThat(personalTeams(me)).containsExactly(teamId);
    }

    @Test
    void 개인_공간은_보관_초대_주소_바꾸기_참여를_막아요() throws Exception {
        long teamId = send(post("/api/teams/personal"), me).data().path("team").path("id").asLong();
        String slug = jdbc.queryForObject("select slug from teams where id = ?", String.class, teamId);

        Reply archive = send(post("/api/teams/" + teamId + "/archive"), me);
        assertThat(archive.status()).isEqualTo(400);
        assertThat(archive.text()).contains("개인 공간은 보관할 수 없어요");
        assertThat(send(post("/api/teams/" + teamId + "/unarchive"), me).status()).isEqualTo(200);

        Reply remove = send(delete("/api/teams/" + teamId), me);
        assertThat(remove.status()).isEqualTo(400);
        assertThat(remove.text()).contains("개인 공간은 지울 수 없어요");
        assertThat(personalTeams(me)).containsExactly(teamId);

        assertThat(send(get("/api/join/" + slug), null).status()).isEqualTo(404);
        assertThat(send(get("/api/join/" + slug), author).status()).isEqualTo(404);
        assertThat(send(post("/api/join/" + slug + "/requests"), author).status()).isEqualTo(404);
        assertThat(sendJson(patch("/api/teams/" + teamId + "/slug"), "{\"slug\":\"my-own-space-" + sequence + "\"}", me)
                .status()).isEqualTo(404);
        assertThat(send(get("/api/teams/" + teamId + "/join-requests"), me).status()).isEqualTo(404);
        assertThat(send(post("/api/teams/" + teamId + "/join-requests/1/approve"), me).status()).isEqualTo(404);
        assertThat(count("select count(*) from team_members where team_id = ?", teamId)).isEqualTo(1);
    }

    @Test
    void 내가_팀장_관리자인_팀에도_넣어요() throws Exception {
        long led = team("DEV", me);
        long managed = team("STUDY", author);
        join(managed, me, "MANAGER");
        long recipeId = recipe("팀에 넣기");

        Reply preview = preview(recipeId, me);
        List<Long> ids = new ArrayList<>();
        preview.data().path("teams").forEach(t -> ids.add(t.path("teamId").asLong()));
        assertThat(ids).contains(led, managed);

        Reply into = follow(recipeId, managed, me);
        assertThat(into.status()).as(into.text()).isEqualTo(200);
        assertThat(into.data().path("teamId").asLong()).isEqualTo(managed);
        assertThat(into.data().path("personalCreated").asBoolean()).isFalse();
        assertThat(personalTeams(me)).isEmpty();
        assertThat(count("select count(*) from tasks where team_id = ? and milestone_id = ?", managed,
                into.data().path("milestoneId").asLong())).isEqualTo(1);
    }

    @Test
    void 넣을_수_없는_팀은_모두_403_이고_미리보기에도_없어요() throws Exception {
        long asMember = team("DEV", author);
        join(asMember, me, "MEMBER");
        long archived = team("DEV", me);
        jdbc.update("update teams set archived_at = now() where id = ?", archived);
        long travel = team("TRAVEL", me);
        long workspace = team("DEV", me);
        // 외주 작업 공간 팀: 외래 키 확인을 잠깐 끄고 contracts 한 줄을 넣어요 (시험 DB 에서만)
        jdbc.execute((ConnectionCallback<Void>) c -> {
            try (var s = c.createStatement()) {
                s.execute("set session_replication_role = replica");
                s.execute("insert into contracts (client_id, profile_id, source, total_amount, workspace_team_id) "
                        + "values (" + me.id() + ", 0, 'QUOTE', 0, " + workspace + ")");
                s.execute("set session_replication_role = origin");
            }
            return null;
        });
        try {
            long others = team("DEV", author);
            long personal = send(post("/api/teams/personal"), me).data().path("team").path("id").asLong();
            long recipeId = recipe("막기");

            Reply preview = preview(recipeId, me);
            List<Long> ids = new ArrayList<>();
            preview.data().path("teams").forEach(t -> ids.add(t.path("teamId").asLong()));
            assertThat(ids).doesNotContain(asMember, archived, travel, workspace, others, personal);

            for (long teamId : List.of(asMember, archived, travel, workspace, others, personal, 999_999_999L)) {
                assertThat(follow(recipeId, teamId, me).status()).as("team " + teamId).isEqualTo(403);
            }
            assertThat(count("select count(*) from community.recipe_follows where user_id = ?", me.id())).isZero();
        } finally {
            // 가짜 외주 줄은 지워요 (남으면 다른 시험의 "사용자 모두 지우기"가 외래 키에 막혀요)
            jdbc.update("delete from contracts where workspace_team_id = ?", workspace);
        }
    }

    @Test
    void 숨긴_설계도는_작성자도_404_로그인_없으면_401() throws Exception {
        long recipeId = recipe("숨김");
        jdbc.update("update community.recipes set hidden_at = now() where id = ?", recipeId);
        assertThat(follow(recipeId, null, author).status()).isEqualTo(404);
        assertThat(preview(recipeId, author).status()).isEqualTo(404);
        long open = recipe("열림");
        assertThat(follow(open, null, null).status()).isEqualTo(401);
        assertThat(preview(open, null).status()).isEqualTo(401);
    }

    @Test
    void 십분_안_같은_요청은_앞의_결과_마일스톤을_지우면_새로() throws Exception {
        long recipeId = recipe("중복");
        Reply one = follow(recipeId, null, me);
        Reply again = follow(recipeId, null, me);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.data().path("taskId")).isEqualTo(one.data().path("taskId"));
        assertThat(again.data().path("milestoneId").asLong()).isEqualTo(one.data().path("milestoneId").asLong());
        long teamId = one.data().path("teamId").asLong();
        assertThat(count("select count(*) from tasks where team_id = ?", teamId)).isEqualTo(1);
        assertThat(count("select count(*) from community.recipe_follows where user_id = ?", me.id())).isEqualTo(1);

        jdbc.update("delete from task_milestones where id = ?", one.data().path("milestoneId").asLong());
        long folderId = one.data().path("folderId").asLong();
        jdbc.update("delete from files where folder_id = ?", folderId);
        jdbc.update("delete from folders where id = ?", folderId);
        Reply fresh = follow(recipeId, null, me);
        assertThat(fresh.data().path("milestoneId").asLong()).isNotEqualTo(one.data().path("milestoneId").asLong());
        assertThat(count("select count(*) from tasks where team_id = ?", teamId)).isEqualTo(2);
    }

    @Test
    void 하루_6번째는_429() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(follow(recipe("횟수 " + i), null, me).status()).isEqualTo(200);
        }
        Reply sixth = follow(recipe("횟수 6"), null, me);
        assertThat(sixth.status()).isEqualTo(429);
        assertThat(sixth.text()).contains("발사는 하루 5번까지예요");
        assertThat(preview(recipe("남은 횟수"), me).data().path("remainingToday").asInt()).isZero();
    }

    @Test
    void 설정_목록은_이름만_거절된_설정은_빼요() throws Exception {
        List<Map<String, Object>> setups = List.of(
                Map.of("kind", "MCP", "name", "깃허브 MCP", "content", "{\"secret-ish\":\"mcp-content\"}"),
                Map.of("kind", "SKILL", "name", "거절된 스킬", "content", "skill-content"),
                Map.of("kind", "RULE_FILE", "name", "CLAUDE.md", "content", "rule-content"));
        long recipeId = recipe(author, "설정 있는 설계도", "가 → 나", setups);
        jdbc.update("insert into community.recipe_setup_reviews (recipe_id, review_key, status, reason) "
                + "select s.recipe_id, community.setup_review_key(s.kind, s.content, s.url), 'REJECTED', '안 돼요' "
                + "from community.recipe_setups s where s.recipe_id = ? and s.kind = 'SKILL'", recipeId);

        Reply preview = preview(recipeId, me);
        assertThat(preview.data().path("card").path("setupItem").asBoolean()).isTrue();
        assertThat(preview.data().path("card").path("items")).hasSize(3);
        assertThat(send(get(BASE + "/recipes/" + recipeId), null).data().path("checkCount").asInt()).isEqualTo(3);

        long teamId = follow(recipeId, null, me).data().path("teamId").asLong();
        String last = jdbc.queryForObject("select description from tasks where team_id = ? and title = ?",
                String.class, teamId, "설정 있는 설계도");
        assertThat(jdbc.queryForList("""
                select i.title from task_checklist_items i join tasks t on t.id = i.task_id
                where t.team_id = ? order by i.position
                """, String.class, teamId)).containsExactly("가", "나", "설계도의 설정 확인하기");
        assertThat(last).contains("- [MCP] 깃허브 MCP", "- [규칙 파일] CLAUDE.md")
                .doesNotContain("거절된 스킬", "mcp-content", "rule-content", "skill-content", "안 돼요");
    }

    @Test
    void 상세의_발사한_사람_수는_사람_단위() throws Exception {
        long recipeId = recipe("사람 수");
        assertThat(send(get(BASE + "/recipes/" + recipeId), null).data().path("followerCount").asLong()).isZero();
        follow(recipeId, null, me);
        jdbc.update("update community.recipe_follows set created_at = now() - interval '1 hour' where user_id = ?",
                me.id());
        follow(recipeId, team("DEV", me), me);
        follow(recipeId, null, author);
        JsonNode detail = send(get(BASE + "/recipes/" + recipeId), null).data();
        assertThat(detail.path("followerCount").asLong()).isEqualTo(2);
        assertThat(detail.toString()).doesNotContain("fw-mail-", "실명");
    }

    // ------------------------------------------------------------ 클라우드 파일 (V83)

    private static final String KEY = "sk-" + "proj-" + "a1B2c3D4e5".repeat(4);

    private Reply followWith(long recipeId, Long teamId, Boolean cards, Boolean files, User user) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        if (teamId != null) {
            form.put("teamId", teamId);
        }
        if (cards != null) {
            form.put("cards", cards);
        }
        if (files != null) {
            form.put("files", files);
        }
        return sendJson(post(BASE + "/recipes/" + recipeId + "/follow"), json.writeValueAsString(form), user);
    }

    private List<String> fileNames(long folderId) {
        return jdbc.queryForList("select name from files where folder_id = ? order by id", String.class, folderId);
    }

    private String content(long folderId, String name) throws Exception {
        String key = jdbc.queryForObject("select v.storage_key from files f join file_versions v on v.id = f.current_version_id "
                + "where f.folder_id = ? and f.name = ?", String.class, folderId, name);
        return new String(storage.load(key).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    /** 운영자가 확인한 것으로 (확인 대상 설정은 처음에 PENDING 이라 파일이 되지 않아요) */
    private void approve(long recipeId) {
        jdbc.update("insert into community.recipe_setup_reviews (recipe_id, review_key, status) "
                + "select s.recipe_id, community.setup_review_key(s.kind, s.content, s.url), 'APPROVED' "
                + "from community.recipe_setups s where s.recipe_id = ? and s.kind in ('MCP','SKILL','PLUGIN','RULE_FILE','SUBAGENT') "
                + "and (s.content is not null or s.url is not null) on conflict do nothing", recipeId);
    }

    private long skillRecipe(String title) throws Exception {
        long id = recipe(author, title, "1. 화면\n2. 서버", List.of(
                Map.of("kind", "SKILL", "name", ".claude/skills/foo/SKILL.md", "content", "스킬 본문"),
                Map.of("kind", "RULE_FILE", "name", "CLAUDE.md", "content", "규칙 본문")));
        approve(id);
        return id;
    }

    @Test
    void 기본_발사는_폴더_두_단_파일_카드가_함께_생겨요() throws Exception {
        long recipeId = skillRecipe("파일 설계도");
        Reply pre = preview(recipeId, me);
        assertThat(pre.data().path("folderName").asString()).isEqualTo("파일 설계도");
        List<String> previewNames = new ArrayList<>();
        pre.data().path("files").forEach(f -> previewNames.add(f.path("name").asString()));
        assertThat(previewNames).containsExactly("시작하기.md", "프롬프트.md", "foo-SKILL.md", "CLAUDE.md");
        assertThat(pre.data().path("files").get(3).path("caution").asBoolean()).isTrue();

        Reply one = follow(recipeId, null, me);
        assertThat(one.status()).as(one.text()).isEqualTo(200);
        long teamId = one.data().path("teamId").asLong();
        long folderId = one.data().path("folderId").asLong();
        assertThat(one.data().path("fileCount").asInt()).isEqualTo(4);
        assertThat(one.data().path("milestoneId").isNull()).isFalse();
        assertThat(fileNames(folderId)).isEqualTo(previewNames);
        Map<String, Object> folder = jdbc.queryForMap("select f.name, p.name as parent, p.parent_id from folders f "
                + "join folders p on p.id = f.parent_id where f.id = ?", folderId);
        assertThat(folder.get("name")).isEqualTo("파일 설계도");
        assertThat(folder.get("parent")).isEqualTo("Launchpad 설계도");
        assertThat(folder.get("parent_id")).isNull();
        assertThat(content(folderId, "foo-SKILL.md")).isEqualTo("스킬 본문");
        assertThat(content(folderId, "프롬프트.md")).contains("## 프롬프트 1", "만들어 줘");
        assertThat(count("select count(*) from files f where f.folder_id = ? and f.current_version_id is not null "
                + "and exists (select 1 from file_versions v where v.id = f.current_version_id and v.file_id = f.id)",
                folderId)).isEqualTo(4);
        assertThat(count("select count(*) from tasks where team_id = ?", teamId)).isEqualTo(1);
        assertThat(count("select count(*) from notifications where team_id = ?", teamId)).isZero();
        Map<String, Object> row = jdbc.queryForMap("select folder_id, file_count from community.recipe_follows "
                + "where user_id = ?", me.id());
        assertThat(((Number) row.get("folder_id")).longValue()).isEqualTo(folderId);
        assertThat(((Number) row.get("file_count")).intValue()).isEqualTo(4);
        // 파일은 클라우드 API 로 미리볼 수 있는 글이에요
        assertThat(count("select count(*) from activity_logs where team_id = ? and type = 'UPLOAD'", teamId)).isZero();
    }

    @Test
    void 카드만_파일만_둘_다_끔() throws Exception {
        long recipeId = skillRecipe("고르기");
        Reply none = followWith(recipeId, null, false, false, me);
        assertThat(none.status()).isEqualTo(400);
        assertThat(none.text()).contains("할 일 카드나 파일 중 하나는 골라 주세요");
        assertThat(personalTeams(me)).isEmpty();

        Reply cards = followWith(recipeId, null, true, false, me);
        assertThat(cards.status()).as(cards.text()).isEqualTo(200);
        assertThat(cards.data().path("folderId").isNull()).isTrue();
        assertThat(cards.data().path("fileCount").asInt()).isZero();
        long teamId = cards.data().path("teamId").asLong();
        assertThat(count("select count(*) from folders where team_id = ?", teamId)).isZero();

        // 카드만 다음의 파일만은 중복이 아니에요
        Reply files = followWith(recipeId, null, false, true, me);
        assertThat(files.status()).as(files.text()).isEqualTo(200);
        assertThat(files.data().path("milestoneId").isNull()).isTrue();
        assertThat(files.data().path("taskId").isNull()).isTrue();
        Reply retry = followWith(recipeId, null, false, true, me);
        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.data().path("taskId").isNull()).isTrue();
        assertThat(retry.data().path("folderId")).isEqualTo(files.data().path("folderId"));
        assertThat(files.data().path("taskCount").asInt()).isZero();
        assertThat(files.data().path("folderId").asLong()).isPositive();
        assertThat(count("select count(*) from community.recipe_follows where user_id = ?", me.id())).isEqualTo(2);
        assertThat(count("select count(*) from tasks where team_id = ?", teamId)).isEqualTo(1);

        // 빈 요청은 둘 다 켜진 것
        long other = skillRecipe("빈 요청");
        Reply both = send(post(BASE + "/recipes/" + other + "/follow").contentType(MediaType.APPLICATION_JSON)
                .content("{}".getBytes(StandardCharsets.UTF_8)), me);
        assertThat(both.data().path("folderId").asLong()).isPositive();
        assertThat(both.data().path("milestoneId").asLong()).isPositive();
    }

    @Test
    void 확인_전_규칙_파일과_서브에이전트는_발사에서_빠지고_승인하면_들어가요() throws Exception {
        long recipeId = recipe(author, "규칙 확인", "1. 만들기", List.of(
                Map.of("kind", "RULE_FILE", "name", "CLAUDE.md", "content", "규칙 본문"),
                Map.of("kind", "SUBAGENT", "name", ".claude/agents/reviewer.md", "content", "에이전트 본문")));
        Reply before = preview(recipeId, me);
        assertThat(before.data().path("files")).hasSize(2);
        assertThat(before.data().path("skippedSetups")).hasSize(2);
        before.data().path("skippedSetups").forEach(s -> assertThat(s.path("reason").asString()).isEqualTo("REVIEW"));
        assertThat(before.text()).doesNotContain("규칙 본문").doesNotContain("에이전트 본문");
        Reply none = follow(recipeId, null, me);
        assertThat(none.status()).as(none.text()).isEqualTo(200);
        assertThat(none.data().path("fileCount").asInt()).isEqualTo(2);

        approve(recipeId);
        Reply after = preview(recipeId, me);
        assertThat(after.data().path("files")).hasSize(4);
        assertThat(after.data().path("skippedSetups")).isEmpty();
        long caution = 0;
        for (JsonNode f : after.data().path("files")) {
            if (f.path("caution").asBoolean()) {
                caution++;
            }
        }
        assertThat(caution).isEqualTo(2);
    }

    @Test
    void 검사_전에_올라온_키와_숨긴_글자는_이름만_들어가요() throws Exception {
        long recipeId = skillRecipe("직접 넣기");
        jdbc.update("update community.recipe_setups set content = ? where recipe_id = ? and kind = 'SKILL'",
                "본문 " + KEY, recipeId);
        jdbc.update("update community.recipe_setups set content = ? where recipe_id = ? and kind = 'RULE_FILE'",
                "규\u200B칙", recipeId);
        approve(recipeId);
        Reply pre = preview(recipeId, me);
        assertThat(pre.data().path("files")).hasSize(2);
        assertThat(pre.data().path("skippedSetups")).hasSize(2);
        assertThat(pre.data().path("skippedSetups").get(0).path("reason").asString()).isEqualTo("SECRET");
        assertThat(pre.data().path("skippedSetups").get(1).path("reason").asString()).isEqualTo("HIDDEN");
        assertThat(pre.text()).doesNotContain(KEY);

        Reply one = follow(recipeId, null, me);
        long folderId = one.data().path("folderId").asLong();
        assertThat(fileNames(folderId)).containsExactly("시작하기.md", "프롬프트.md");
        assertThat(one.text()).doesNotContain(KEY);
        assertThat(content(folderId, "시작하기.md")).doesNotContain(KEY, "\u200B");
    }

    @Test
    void 두_번_발사하면_번호가_붙은_새_폴더() throws Exception {
        long recipeId = skillRecipe("두 번");
        Reply one = follow(recipeId, null, me);
        jdbc.update("update community.recipe_follows set created_at = now() - interval '1 hour' where user_id = ?", me.id());
        long teamId = one.data().path("teamId").asLong();
        var before = footprint(teamId, me.id());
        assertThat(follow(recipeId, null, me).status()).isEqualTo(409);
        assertThat(footprint(teamId, me.id())).isEqualTo(before);
        Reply two = repeat(recipeId, null, me, existing(recipeId, me).path("lastId").asLong());
        assertThat(two.status()).as(two.text()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select title from task_milestones where id = ?", String.class,
                two.data().path("milestoneId").asLong())).isEqualTo("두 번 (2)");
        assertThat(jdbc.queryForObject("select title from tasks where id = ?", String.class,
                two.data().path("taskId").asLong())).isEqualTo("두 번 (2)");
        long first = one.data().path("folderId").asLong();
        long second = two.data().path("folderId").asLong();
        assertThat(second).isNotEqualTo(first);
        assertThat(jdbc.queryForObject("select name from folders where id = ?", String.class, second)).isEqualTo("두 번 (2)");
        assertThat(fileNames(first)).hasSize(4);
        assertThat(fileNames(second)).hasSize(4);
        assertThat(count("select count(*) from folders where name = 'Launchpad 설계도' and team_id = ?",
                one.data().path("teamId").asLong())).isEqualTo(1);
    }

    @Test
    void 십분_안_같은_요청은_폴더가_안_늘고_지웠으면_새로() throws Exception {
        long recipeId = skillRecipe("중복 파일");
        Reply one = follow(recipeId, null, me);
        Reply again = follow(recipeId, null, me);
        assertThat(again.data().path("folderId").asLong()).isEqualTo(one.data().path("folderId").asLong());
        long teamId = one.data().path("teamId").asLong();
        assertThat(count("select count(*) from files where team_id = ?", teamId)).isEqualTo(4);

        // 둘 다 지우면 다시 넣을 수 있어요
        long folderId = one.data().path("folderId").asLong();
        jdbc.update("delete from files where folder_id = ?", folderId);
        jdbc.update("delete from folders where id = ?", folderId);
        jdbc.update("delete from task_milestones where id = ?", one.data().path("milestoneId").asLong());
        assertThat(preview(recipeId, me).data().path("existing").size()).isZero();
        Reply fresh = follow(recipeId, null, me);
        assertThat(fresh.data().path("folderId").asLong()).isNotEqualTo(folderId);
        assertThat(fresh.data().path("milestoneId").asLong()).isNotEqualTo(one.data().path("milestoneId").asLong());
    }

    @Test
    void 확인_전_거절된_설정은_누가_발사해도_내용이_없어요() throws Exception {
        List<Map<String, Object>> setups = List.of(
                Map.of("kind", "MCP", "name", "비공개 MCP", "content", "{\"a\":\"표시내용A\"}", "url", "https://표시링크.test",
                        "source", "표시출처A", "note", "표시메모A"),
                Map.of("kind", "SKILL", "name", "거절 스킬", "content", "표시내용B", "note", "표시메모B"));
        long recipeId = recipe(author, "비공개", "가 → 나", setups);
        jdbc.update("insert into community.recipe_setup_reviews (recipe_id, review_key, status, reason) "
                + "select s.recipe_id, community.setup_review_key(s.kind, s.content, s.url), 'REJECTED', '표시이유C' "
                + "from community.recipe_setups s where s.recipe_id = ? and s.kind = 'SKILL'", recipeId);
        for (User who : List.of(author, me, adminUser())) {
            Reply pre = preview(recipeId, who);
            Reply done = follow(recipeId, null, who);
            assertThat(done.status()).as(done.text()).isEqualTo(200);
            long folderId = done.data().path("folderId").asLong();
            List<String> everything = new ArrayList<>(List.of(pre.text(), done.text()));
            for (String name : fileNames(folderId)) {
                everything.add(content(folderId, name));
            }
            everything.addAll(jdbc.queryForList("select coalesce(description, '') || title from tasks where team_id = ?",
                    String.class, done.data().path("teamId").asLong()));
            everything.addAll(jdbc.queryForList("select title from task_checklist_items where task_id = ?",
                    String.class, done.data().path("taskId").asLong()));
            assertThat(String.join("\n", everything)).doesNotContain("표시내용", "표시링크", "표시출처", "표시메모", "표시이유");
            assertThat(fileNames(folderId)).containsExactly("시작하기.md", "프롬프트.md");
        }
        // 팀에 발사해도 알림 글에 내용이 없어요
        long teamId = team("DEV", me);
        join(teamId, member(), "MEMBER");
        Reply toTeam = follow(recipeId, teamId, me);
        assertThat(toTeam.status()).as(toTeam.text()).isEqualTo(200);
        List<Map<String, Object>> notices = jdbc.queryForList(
                "select coalesce(title, '') || coalesce(body, '') || coalesce(link_url, '') as text from notifications where team_id = ?",
                teamId);
        assertThat(notices).hasSize(1);
        assertThat(notices.get(0).get("text").toString()).doesNotContain("표시내용", "표시링크", "표시출처", "표시메모", "표시이유");
    }

    @Test
    void 팀_발사는_다른_팀원에게_알림_하나_업로드_기록과_요약은_없어요() throws Exception {
        long teamId = team("DEV", me);
        User mate = member();
        join(teamId, mate, "MEMBER");
        long recipeId = skillRecipe("팀에 발사");
        Reply one = follow(recipeId, teamId, me);
        assertThat(one.status()).as(one.text()).isEqualTo(200);
        long folderId = one.data().path("folderId").asLong();
        List<Map<String, Object>> notices = jdbc.queryForList(
                "select user_id, title, body, link_url from notifications where team_id = ?", teamId);
        assertThat(notices).hasSize(1);
        assertThat(((Number) notices.get(0).get("user_id")).longValue()).isEqualTo(mate.id());
        assertThat(notices.get(0).get("title").toString()).contains("님이 설계도를 발사했어요: 「팀에 발사」");
        assertThat(notices.get(0).get("body")).isEqualTo("파일 4개");
        assertThat(notices.get(0).get("link_url")).isEqualTo("/teams/" + teamId + "/cloud?folder=" + folderId);
        assertThat(count("select count(*) from activity_logs where team_id = ? and type = 'UPLOAD'", teamId)).isZero();
        assertThat(count("select count(*) from files where team_id = ? and ai_status is not null", teamId))
                .isZero();
    }

    @Test
    void 저장_중간에_실패하면_앞서_쓴_내용을_지우고_남는_것이_없어요() throws Exception {
        long recipeId = skillRecipe("중간 실패");
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            if (calls.incrementAndGet() == 3) {
                throw new IllegalStateException("저장 실패");
            }
            return inv.callRealMethod();
        }).when(storage).save(org.mockito.ArgumentMatchers.any());
        try {
            Reply failed = follow(recipeId, null, me);
            assertThat(failed.status()).isEqualTo(500);
            org.mockito.Mockito.verify(storage, org.mockito.Mockito.times(2))
                    .deleteQuietly(org.mockito.ArgumentMatchers.anyString());
        } finally {
            org.mockito.Mockito.reset(storage);
        }
        assertThat(count("select count(*) from community.recipe_follows where user_id = ?", me.id())).isZero();
        assertThat(personalTeams(me)).isEmpty();
    }

    @Test
    void 관리자_두_명이_같은_팀에_동시에_발사해도_둘_다_성공() throws Exception {
        long teamId = team("DEV", me);
        User other = member();
        join(teamId, other, "MANAGER");
        long recipeId = skillRecipe("동시 관리자");
        long second = skillRecipe("동시 관리자 둘");
        List<Reply> replies = together(2, i -> i == 0 ? follow(recipeId, teamId, me) : follow(second, teamId, other));
        assertThat(replies).allSatisfy(r -> assertThat(r.status()).as(r.text()).isEqualTo(200));
        assertThat(count("select count(*) from folders where team_id = ? and name like '동시 관리자%'", teamId)).isEqualTo(2);
        assertThat(count("select count(*) from folders where team_id = ? and name = 'Launchpad 설계도'", teamId)).isEqualTo(1);
    }

    @Test
    void 발사와_같은_이름_폴더_만들기_업로드가_동시에_와도_멈추지_않아요() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = skillRecipe("폴더 경쟁");
        List<Reply> replies = together(4, i -> i % 2 == 0 ? follow(recipeId, teamId, me)
                : sendJson(post("/api/teams/" + teamId + "/folders"), "{\"name\":\"Launchpad 설계도\"}", me));
        assertThat(replies).allSatisfy(r -> assertThat(r.status()).as(r.text()).isIn(200, 201, 409));
        assertThat(count("select count(*) from folders where team_id = ? and parent_id is null and name = 'Launchpad 설계도'",
                teamId)).isEqualTo(1);
    }

    @Test
    void 개인_공간_발사는_알림이_없어요() throws Exception {
        Reply one = follow(skillRecipe("개인"), null, me);
        assertThat(count("select count(*) from notifications where user_id = ?", me.id())).isZero();
        assertThat(one.data().path("fileCount").asInt()).isEqualTo(4);
    }

    // ------------------------------------------------------------ 저장소에 쓰는 사이에 바뀌면 (설계 5-2 의 8번)

    private User adminUser() throws Exception {
        String email = "community-admin@x.com";
        List<Long> ids = jdbc.queryForList("select id from users where email = ?", Long.class, email);
        long id = ids.isEmpty() ? jdbc.queryForObject("insert into users (email, name, nickname) values (?, '운영자실명', "
                + "'운영자별명') returning id", Long.class, email) : ids.get(0);
        User user = new User(id, tokens.issue(id).value());
        sendJson(put(BASE + "/me"), "{\"nickname\":\"fadm" + (++sequence) + "\"}", user); // 이미 있으면 그대로예요
        return user;
    }

    /** 발사하는 사람이 보는 줄 수 (남은 것이 없는지 앞뒤로 비교해요) */
    private List<Long> footprint(long teamId, long userId) {
        return List.of(
                count("select count(*) from folders where team_id = ?", teamId),
                count("select count(*) from files where team_id = ?", teamId),
                count("select count(*) from task_milestones where team_id = ?", teamId),
                count("select count(*) from tasks where team_id = ?", teamId),
                count("select count(*) from notifications where team_id = ?", teamId),
                count("select count(*) from community.recipe_follows where user_id = ?", userId));
    }

    private record Mid(Reply reply, List<String> keys, List<String> deleted) {
    }

    /**
     * 저장소 spy 의 첫 save 가 불릴 때 action 을 다른 연결로 바로 커밋해서 "저장소에 쓰는 사이"를 흉내 내요.
     * save 가 돌려준 키와 deleteQuietly 로 지운 키를 모아 돌려줘요. spy 는 끝나면 되돌려요
     */
    private Mid duringSave(Runnable action, Callable<Reply> call) throws Exception {
        List<String> keys = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.atomic.AtomicBoolean first = new java.util.concurrent.atomic.AtomicBoolean();
        org.mockito.Mockito.doAnswer(inv -> {
            if (first.compareAndSet(false, true)) {
                action.run();
            }
            Object saved = inv.callRealMethod();
            keys.add(((StorageService.StoredObject) saved).key());
            return saved;
        }).when(storage).save(org.mockito.ArgumentMatchers.any());
        try {
            Reply reply = call.call();
            var captor = org.mockito.ArgumentCaptor.forClass(String.class);
            org.mockito.Mockito.verify(storage, org.mockito.Mockito.atLeast(0)).deleteQuietly(captor.capture());
            return new Mid(reply, List.copyOf(keys), List.copyOf(captor.getAllValues()));
        } finally {
            org.mockito.Mockito.reset(storage);
        }
    }

    /** 실패한 발사: 남은 줄이 없고, 저장소에 쓴 키마다 지웠어요 */
    private void assertRolledBack(Mid mid, long teamId, long userId, List<Long> before) {
        assertThat(mid.keys()).isNotEmpty();
        assertThat(mid.deleted()).containsExactlyInAnyOrderElementsOf(mid.keys());
        assertThat(footprint(teamId, userId)).isEqualTo(before);
    }

    private long managerTeam(User manager) throws Exception {
        long teamId = team("DEV", me);
        join(teamId, manager, "MANAGER");
        return teamId;
    }

    @Test
    void 저장_중에_강등되면_403_남는_것이_없어요() throws Exception {
        User manager = member();
        long teamId = managerTeam(manager);
        long recipeId = skillRecipe("강등");
        List<Long> before = footprint(teamId, manager.id());
        Mid mid = duringSave(() -> jdbc.update("update team_members set role = 'MEMBER' where team_id = ? and user_id = ?",
                teamId, manager.id()), () -> follow(recipeId, teamId, manager));
        assertThat(mid.reply().status()).as(mid.reply().text()).isEqualTo(403);
        assertRolledBack(mid, teamId, manager.id(), before);
    }

    @Test
    void 저장_중에_팀에서_빠지면_403() throws Exception {
        User manager = member();
        long teamId = managerTeam(manager);
        long recipeId = skillRecipe("탈퇴");
        List<Long> before = footprint(teamId, manager.id());
        Mid mid = duringSave(() -> jdbc.update("delete from team_members where team_id = ? and user_id = ?",
                teamId, manager.id()), () -> follow(recipeId, teamId, manager));
        assertThat(mid.reply().status()).as(mid.reply().text()).isEqualTo(403);
        assertRolledBack(mid, teamId, manager.id(), before);
    }

    @Test
    void 저장_중에_팀이_보관되면_403() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = skillRecipe("보관");
        List<Long> before = footprint(teamId, me.id());
        Mid mid = duringSave(() -> jdbc.update("update teams set archived_at = now() where id = ?", teamId),
                () -> follow(recipeId, teamId, me));
        assertThat(mid.reply().status()).as(mid.reply().text()).isEqualTo(403);
        assertRolledBack(mid, teamId, me.id(), before);
    }

    @Test
    void 저장_중에_작성자가_설정_내용을_고치면_409() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = skillRecipe("내용 수정");
        List<Long> before = footprint(teamId, me.id());
        Mid mid = duringSave(() -> jdbc.update("update community.recipe_setups set content = '바뀐 규칙' "
                + "where recipe_id = ? and kind = 'RULE_FILE'", recipeId), () -> follow(recipeId, teamId, me));
        assertThat(mid.reply().status()).as(mid.reply().text()).isEqualTo(409);
        assertThat(mid.reply().text()).contains("방금 설계도가 바뀌었어요");
        assertRolledBack(mid, teamId, me.id(), before);
    }

    private long rolesRecipe(String title) throws Exception {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", title);
        form.put("category", "APP");
        form.put("siteUrl", "https://example.com");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("durationNote", "3일");
        form.put("workflow", "1. 화면 만들기\n2. 서버 붙이기");
        form.put("prompts", List.of(Map.of("body", "만들어 줘")));
        form.put("roles", List.of(
                Map.of("role", "검수", "tool", "Antigravity", "model", "Gemini 4 Neon", "effort", "HIGH",
                        "note", "설계서와 코드 대조"),
                Map.of("role", "구현", "tool", "Codex")));
        Reply reply = sendJson(post(BASE + "/recipes"), json.writeValueAsString(form), author);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("id").asLong();
    }

    @Test
    void 발사한_시작하기_파일에_역할이_들어가요() throws Exception {
        long recipeId = rolesRecipe("역할 설계도");
        Reply one = follow(recipeId, null, me);
        assertThat(one.status()).as(one.text()).isIn(200, 201);
        long folderId = one.data().path("folderId").asLong();
        String text = content(folderId, "시작하기.md");
        assertThat(text).contains("## 역할 나누기");
        assertThat(text).contains("- 검수: Antigravity · Gemini 4 Neon · 생각 깊이 높음 — 설계서와 코드 대조");
        assertThat(text).contains("- 구현: Codex");
        // 역할이 없는 설계도는 제목째 빠져요
        Reply plain = follow(recipe("역할 없는 설계도"), null, me);
        assertThat(content(plain.data().path("folderId").asLong(), "시작하기.md")).doesNotContain("역할 나누기");
    }

    @Test
    void 저장_중에_역할만_바뀌어도_409() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = rolesRecipe("역할 수정");
        List<Long> before = footprint(teamId, me.id());
        Mid mid = duringSave(() -> jdbc.update("update community.recipe_roles set note = '바뀐 설명' "
                + "where recipe_id = ? and position = 1", recipeId), () -> follow(recipeId, teamId, me));
        assertThat(mid.reply().status()).as(mid.reply().text()).isEqualTo(409);
        assertThat(mid.reply().text()).contains("방금 설계도가 바뀌었어요");
        assertRolledBack(mid, teamId, me.id(), before);
    }

    @Test
    void 저장_중에_운영자가_승인된_설정을_거절하면_409() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = skillRecipe("거절로 변경");
        List<Long> before = footprint(teamId, me.id());
        Mid mid = duringSave(() -> jdbc.update("update community.recipe_setup_reviews set status = 'REJECTED', "
                + "reason = '안 돼요' where recipe_id = ?", recipeId), () -> follow(recipeId, teamId, me));
        assertThat(mid.reply().status()).as(mid.reply().text()).isEqualTo(409);
        assertRolledBack(mid, teamId, me.id(), before);
    }

    @Test
    void 저장_중에_설계도가_숨겨지거나_지워지면_404() throws Exception {
        long teamId = team("DEV", me);
        long hiddenId = skillRecipe("숨김");
        List<Long> before = footprint(teamId, me.id());
        Mid hidden = duringSave(() -> jdbc.update("update community.recipes set hidden_at = now() where id = ?", hiddenId),
                () -> follow(hiddenId, teamId, me));
        assertThat(hidden.reply().status()).as(hidden.reply().text()).isEqualTo(404);
        assertRolledBack(hidden, teamId, me.id(), before);

        long goneId = skillRecipe("삭제");
        Mid gone = duringSave(() -> jdbc.update("delete from community.recipes where id = ?", goneId),
                () -> follow(goneId, teamId, me));
        assertThat(gone.reply().status()).as(gone.reply().text()).isEqualTo(404);
        assertRolledBack(gone, teamId, me.id(), before);
    }

    @Test
    void 파일을_다_넣은_뒤_카드_만들기가_실패하면_모두_되돌려요() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = skillRecipe("카드 실패");
        List<Long> before = footprint(teamId, me.id());
        org.mockito.Mockito.doThrow(new IllegalStateException("카드 실패")).when(taskService)
                .create(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyLong());
        Mid mid;
        try {
            mid = duringSave(() -> { }, () -> follow(recipeId, teamId, me));
        } finally {
            org.mockito.Mockito.reset(taskService);
        }
        assertThat(mid.reply().status()).isEqualTo(500);
        assertRolledBack(mid, teamId, me.id(), before);
        assertThat(mid.keys()).hasSize(4);
    }

    @Test
    void 파일을_다_넣은_뒤_체크리스트_저장이_실패하면_모두_되돌려요() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = skillRecipe("항목 실패");
        List<Long> before = footprint(teamId, me.id());
        org.mockito.Mockito.doThrow(new IllegalStateException("항목 실패")).when(details)
                .insertChecklistItem(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyLong());
        Mid mid;
        try {
            mid = duringSave(() -> { }, () -> follow(recipeId, teamId, me));
        } finally {
            org.mockito.Mockito.reset(details);
        }
        assertThat(mid.reply().status()).isEqualTo(500);
        assertRolledBack(mid, teamId, me.id(), before);
        assertThat(mid.keys()).hasSize(4);
    }

    @Test
    void 여러_장이거나_빈_마일스톤도_이미_넣은_것으로_봐요() throws Exception {
        long id = recipe("예전 발사");
        var result = follow(id, null, me).data();
        long teamId = result.path("teamId").asLong();
        long milestone = result.path("milestoneId").asLong();
        for (int i = 0; i < 2; i++) {
            taskService.create(teamId, new com.orbit.task.TaskDtos.CreateRequest("추가", null, null, null), me.id());
        }
        jdbc.update("update tasks set milestone_id = ? where team_id = ?", milestone, teamId);
        jdbc.update("update community.recipe_follows set task_count = 3, created_at = now() - interval '1 hour' "
                + "where milestone_id = ?", milestone);
        assertThat(existing(id, me).path("cards").path("taskId").isNull()).isTrue();
        assertThat(followWith(id, null, true, false, me).status()).isEqualTo(409);
        jdbc.update("update tasks set milestone_id = null where team_id = ?", teamId);
        assertThat(existing(id, me).path("cards").path("taskId").isNull()).isTrue();
        assertThat(followWith(id, null, true, false, me).status()).isEqualTo(409);
    }

    @Test
    void 키가_든_단계와_프롬프트는_카드에도_남지_않아요() throws Exception {
        long step = recipe("단계");
        jdbc.update("update community.recipes set workflow = ? where id = ?", KEY, step);
        long prompt = recipe("프롬프트");
        jdbc.update("update community.recipes set workflow = null where id = ?", prompt);
        jdbc.update("update community.recipe_prompts set body = case when body = '고쳐 줘' then ? else ? end "
                + "where recipe_id = ?", KEY, "가".repeat(210), prompt);
        for (long id : List.of(step, prompt)) {
            assertThat(preview(id, me).text()).doesNotContain(KEY);
            Reply launch = follow(id, null, me);
            assertThat(launch.status()).as(launch.text()).isEqualTo(200);
            long task = launch.data().path("taskId").asLong();
            assertThat(jdbc.queryForObject("select title || description from tasks where id = ?", String.class, task))
                    .doesNotContain(KEY);
            var items = jdbc.queryForList("select title from task_checklist_items where task_id = ? order by position",
                    String.class, task);
            assertThat(items).hasSize(id == step ? 1 : 2).allSatisfy(item -> assertThat(item).doesNotContain(KEY));
            if (id == prompt) {
                assertThat(items.getFirst()).hasSize(200).endsWith("…");
            }
        }
    }

    // ── 폴더 · 팀을 건드리는 요청과 동시에 ──

    private void assertFolderIntact(Reply follow, long teamId) {
        long folderId = follow.data().path("folderId").asLong();
        assertThat(count("select count(*) from folders f join folders p on p.id = f.parent_id "
                + "where f.id = ? and f.team_id = ? and p.team_id = ?", folderId, teamId, teamId)).isEqualTo(1);
        assertThat(count("select count(*) from files where folder_id = ?", folderId)).isEqualTo(4);
    }

    @Test
    void 발사와_Launchpad_폴더_이름_바꾸기가_동시에_와도_멈추지_않아요() throws Exception {
        long teamId = team("DEV", me);
        Reply first = follow(skillRecipe("먼저"), teamId, me);
        assertThat(first.status()).as(first.text()).isEqualTo(200);
        long rootId = jdbc.queryForObject("select parent_id from folders where id = ?", Long.class,
                first.data().path("folderId").asLong());
        long recipeId = skillRecipe("이름 경쟁");
        List<Reply> replies = together(2, i -> i == 0 ? follow(recipeId, teamId, me)
                : sendJson(patch("/api/folders/" + rootId), "{\"name\":\"다른 이름\"}", me));
        assertThat(replies.get(0).status()).as(replies.get(0).text()).isEqualTo(200);
        assertThat(replies.get(1).status()).as(replies.get(1).text()).isIn(200, 409);
        assertFolderIntact(replies.get(0), teamId);
    }

    @Test
    void 발사와_Launchpad_폴더_지우기가_동시에_와도_멈추지_않아요() throws Exception {
        long teamId = team("DEV", me);
        Reply root = sendJson(post("/api/teams/" + teamId + "/folders"), "{\"name\":\"Launchpad 설계도\"}", me);
        assertThat(root.status()).as(root.text()).isEqualTo(201);
        long rootId = root.body().path("id").asLong();
        long recipeId = skillRecipe("지우기 경쟁");
        List<Reply> replies = together(2, i -> i == 0 ? follow(recipeId, teamId, me)
                : send(delete("/api/folders/" + rootId), me));
        assertThat(replies.get(0).status()).as(replies.get(0).text()).isEqualTo(200);
        // 지우기가 먼저면 204 (발사는 새 폴더를 만들어요), 발사가 먼저면 폴더가 비지 않아 409
        assertThat(replies.get(1).status()).isIn(204, 409);
        assertFolderIntact(replies.get(0), teamId);
    }

    @Test
    void 발사와_팀_지우기가_동시에_와도_멈추지_않아요() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = skillRecipe("팀 지우기 경쟁");
        List<Reply> replies = together(2, i -> i == 0 ? follow(recipeId, teamId, me)
                : send(delete("/api/teams/" + teamId), me));
        assertThat(replies.get(0).status()).as(replies.get(0).text()).isIn(200, 403, 404);
        assertThat(replies.get(1).status()).as(replies.get(1).text()).isEqualTo(200);
        // 팀이 지워졌으면 그 팀의 폴더 · 파일 · 카드는 하나도 남지 않아요
        assertThat(count("select count(*) from teams where id = ?", teamId)).isZero();
        assertThat(count("select count(*) from folders where team_id = ?", teamId)).isZero();
        assertThat(count("select count(*) from files where team_id = ?", teamId)).isZero();
        assertThat(count("select count(*) from tasks where team_id = ?", teamId)).isZero();
        assertThat(count("select count(*) from task_milestones where team_id = ?", teamId)).isZero();
    }

    @Test
    void mdc_설정은_클라우드에서_미리볼_수_있어요() throws Exception {
        long recipeId = recipe(author, "mdc", "1. 만들기", List.of(
                Map.of("kind", "RULE_FILE", "name", ".cursor/rules/style.mdc", "content", "스타일 규칙")));
        approve(recipeId);
        Reply one = follow(recipeId, null, me);
        long teamId = one.data().path("teamId").asLong();
        long folderId = one.data().path("folderId").asLong();
        Reply list = send(get("/api/teams/" + teamId + "/files").param("folderId", String.valueOf(folderId)), me);
        assertThat(list.status()).as(list.text()).isEqualTo(200);
        JsonNode mdc = null;
        for (JsonNode f : list.body()) {
            if (f.path("name").asString().equals("style.mdc")) {
                mdc = f;
            }
        }
        assertThat(mdc).isNotNull();
        assertThat(mdc.path("kind").asString()).isEqualTo("TEXT");
        assertThat(mdc.path("previewable").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------ 동시에

    @Test
    void 동시에_두_번_눌러도_개인_공간과_마일스톤은_하나() throws Exception {
        long recipeId = recipe("동시");
        List<Reply> replies = together(2, i -> follow(recipeId, null, me));
        assertThat(replies).allSatisfy(r -> assertThat(r.status()).as(r.text()).isEqualTo(200));
        assertThat(personalTeams(me)).hasSize(1);
        assertThat(count("select count(*) from task_milestones where team_id = ?", personalTeams(me).get(0)))
                .isEqualTo(1);
    }

    @Test
    void 다른_설계도_동시_6건은_5건만() throws Exception {
        List<Long> recipes = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            recipes.add(recipe("동시 횟수 " + i));
        }
        List<Reply> replies = together(6, i -> follow(recipes.get(i), null, me));
        assertThat(replies.stream().filter(r -> r.status() == 200)).hasSize(5);
        assertThat(replies.stream().filter(r -> r.status() == 429)).hasSize(1);
        assertThat(personalTeams(me)).hasSize(1);
    }

    @Test
    void 발사와_같은_사람의_할_일_만들기가_동시에_와도_멈추지_않아요() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = recipe("잠금 순서");
        List<Reply> replies = together(6, i -> i % 2 == 0 ? follow(recipeId, teamId, me)
                : sendJson(post("/api/teams/" + teamId + "/tasks"), "{\"title\":\"직접 " + i + "\"}", me));
        assertThat(replies).allSatisfy(r -> assertThat(r.status()).as(r.text()).isBetween(200, 201));
    }

    /** 탈퇴처럼 회원 행을 먼저 잠근 연결 */
    private Connection holdUser(User user) throws Exception {
        Connection holder = jdbc.getDataSource().getConnection();
        holder.setAutoCommit(false);
        exec(holder, "set local lock_timeout = '5s'");
        exec(holder, "select id from users where id = " + user.id() + " for update");
        return holder;
    }

    private static void exec(Connection connection, String sql) throws Exception {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private void awaitLockWait(Future<?> job) throws Exception {
        for (int i = 0; i < 200; i++) {
            if (count("select count(*) from pg_stat_activity where datname = current_database() "
                    + "and wait_event_type = 'Lock'") > 0) {
                assertThat(job.isDone()).isFalse();
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("회원 행을 기다리지 않았어요");
    }

    @Test
    void 발사와_같은_사람의_탈퇴가_겹쳐도_교착_없이_아무것도_안_넣어요() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = recipe("탈퇴 경쟁");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection leave = holdUser(me)) {
            Future<Reply> launch = pool.submit(() -> followWith(recipeId, teamId, true, false, me));
            awaitLockWait(launch);
            // 발사가 팀원 행을 먼저 잠갔다면 여기서 서로 기다려요
            exec(leave, "select user_id from team_members where team_id = " + teamId + " order by user_id for update");
            exec(leave, "delete from teams where id = " + teamId);
            exec(leave, "insert into account_withdrawals (user_id, reason) values (" + me.id() + ", 'RARELY_USED')");
            leave.commit();
            Reply reply = launch.get(10, TimeUnit.SECONDS);
            assertThat(reply.status()).as(reply.text()).isEqualTo(401);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("select count(*) from community.recipe_follows where user_id = ?", me.id())).isZero();
    }

    @Test
    void 처음_발사하는_동안_탈퇴하면_개인_공간이_안_생겨요() throws Exception {
        long recipeId = recipe("탈퇴 경쟁 개인");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection leave = holdUser(me)) {
            Future<Reply> launch = pool.submit(() -> follow(recipeId, null, me));
            awaitLockWait(launch);
            exec(leave, "insert into account_withdrawals (user_id, reason) values (" + me.id() + ", 'RARELY_USED')");
            leave.commit();
            assertThat(launch.get(10, TimeUnit.SECONDS).status()).isEqualTo(401);
        } finally {
            pool.shutdownNow();
        }
        assertThat(personalTeams(me)).isEmpty();
    }

    @Test
    void 팀에_파일을_넣는_동안_팀원이_탈퇴해도_교착이_없어요() throws Exception {
        long teamId = team("DEV", me);
        join(teamId, author, "MEMBER");
        long recipeId = skillRecipe("팀원 탈퇴 경쟁");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection leave = holdUser(author)) {
            Future<Reply> launch = pool.submit(() -> followWith(recipeId, teamId, false, true, me));
            awaitLockWait(launch);
            exec(leave, "select user_id from team_members where team_id = " + teamId + " order by user_id for update");
            exec(leave, "delete from team_members where team_id = " + teamId + " and user_id = " + author.id());
            leave.commit();
            Reply reply = launch.get(10, TimeUnit.SECONDS);
            assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("select count(*) from notifications where user_id = ? and team_id = ? and type = 'FILE'",
                author.id(), teamId)).isZero();
    }

    @Test
    void 관리자만_보고_다른_사람이_넣으면_옛_확인으로_넣지_못해요() throws Exception {
        User other = member();
        long teamId = managerTeam(other);
        User guest = member();
        join(teamId, guest, "MEMBER");
        long id = recipe("팀 기록");
        Reply first = follow(id, teamId, me);
        var row = existing(id, other);
        assertThat(row.path("teamId").asLong()).isEqualTo(teamId);
        for (String side : List.of("cards", "files")) {
            assertThat(row.path(side).path("mine").asBoolean(true)).isFalse();
        }
        assertThat(row.path("cards").path("milestoneId")).isEqualTo(first.data().path("milestoneId"));
        assertThat(row.path("files").path("folderId")).isEqualTo(first.data().path("folderId"));
        assertThat(preview(id, guest).data().path("existing").size()).isZero();
        long last = row.path("lastId").asLong();
        for (long invalid : List.of(0L, -1L, Long.MAX_VALUE)) {
            assertThat(repeat(id, teamId, me, invalid).status()).isEqualTo(409);
        }
        assertThat(repeat(id, teamId, other, last).status()).isEqualTo(200);
        assertThat(follow(id, teamId, me).status()).isEqualTo(409);
        assertThat(repeat(id, teamId, me, last).status()).isEqualTo(409);
    }

    @Test
    void 같은_확인으로_동시에_두_번_눌러도_한_벌만_늘어요() throws Exception {
        long id = recipe("또 넣기");
        Reply first = follow(id, null, me);
        long last = existing(id, me).path("lastId").asLong();
        var replies = together(2, i -> repeat(id, null, me, last));
        assertThat(replies).extracting(Reply::status).containsExactly(200, 200);
        assertThat(replies.get(0).data()).isEqualTo(replies.get(1).data());
        assertThat(replies.get(0).data().path("milestoneId")).isNotEqualTo(first.data().path("milestoneId"));
        assertThat(count("select count(*) from community.recipe_follows where recipe_id = ?", id)).isEqualTo(2);
    }

    @Test
    void 카드와_파일은_넣은_사람과_날짜가_달라요() throws Exception {
        User other = member();
        long teamId = managerTeam(other);
        long id = recipe("따로 넣기");
        assertThat(followWith(id, teamId, true, false, me).status()).isEqualTo(200);
        assertThat(follow(id, teamId, me).status()).isEqualTo(409);
        jdbc.update("update community.recipe_follows set created_at = '2025-12-01 16:00:00+00' where recipe_id = ?", id);
        assertThat(followWith(id, teamId, false, true, other).status()).isEqualTo(200);
        var row = existing(id, me);
        assertThat(row.path("cards").path("mine").asBoolean()).isTrue();
        assertThat(row.path("cards").path("date").asString()).isEqualTo("2025-12-02");
        assertThat(row.path("files").path("mine").asBoolean(true)).isFalse();
        assertThat(row.path("files").path("date").asString())
                .isEqualTo(java.time.LocalDate.now(FollowService.SEOUL).toString());
    }

    @Test
    void 폴더가_비어도_남은_쪽만_겹쳐요() throws Exception {
        long id = recipe("한쪽만");
        Reply one = follow(id, null, me);
        jdbc.update("delete from files where folder_id = ?", one.data().path("folderId").asLong());
        jdbc.update("delete from task_milestones where id = ?", one.data().path("milestoneId").asLong());
        assertThat(followWith(id, null, false, true, me).status()).isEqualTo(409);
        assertThat(follow(id, null, me).status()).isEqualTo(409);
        assertThat(followWith(id, null, true, false, me).status()).isEqualTo(200);
    }

    @Test
    void 관리자_둘이_같은_설계도를_넣으면_한_벌만_남아요() throws Exception {
        User other = member();
        long teamId = managerTeam(other);
        long id = skillRecipe("한 벌");
        var ready = new java.util.concurrent.CyclicBarrier(2);
        var keys = new java.util.concurrent.ConcurrentLinkedQueue<String>();
        org.mockito.Mockito.doAnswer(inv -> {
            var saved = (StorageService.StoredObject) inv.callRealMethod();
            keys.add(saved.key());
            ready.await(15, TimeUnit.SECONDS);
            return saved;
        }).when(storage).save(org.mockito.ArgumentMatchers.any());
        try {
            var replies = together(2, i -> follow(id, teamId, i == 0 ? me : other));
            assertThat(replies).extracting(Reply::status).containsExactlyInAnyOrder(200, 409);
            assertThat(count("select count(*) from task_milestones where team_id = ?", teamId)).isOne();
            assertThat(count("select count(*) from community.recipe_follows where recipe_id = ?", id)).isOne();
            var kept = jdbc.queryForList("select v.storage_key from files f join file_versions v "
                    + "on v.id = f.current_version_id where f.team_id = ?", String.class, teamId);
            assertThat(kept).hasSize(4);
            keys.removeAll(kept);
            assertThat(keys).hasSize(4);
            var deleted = org.mockito.ArgumentCaptor.forClass(String.class);
            org.mockito.Mockito.verify(storage, org.mockito.Mockito.times(4)).deleteQuietly(deleted.capture());
            assertThat(deleted.getAllValues()).containsExactlyInAnyOrderElementsOf(keys);
        } finally {
            org.mockito.Mockito.reset(storage);
        }
    }

    @Test
    void 저장_중에_강등되고_다른_사람이_넣어도_403() throws Exception {
        User other = member();
        long teamId = managerTeam(other);
        long id = recipe("권한 먼저");
        Mid mid = duringSave(() -> {
            try {
                together(1, i -> {
                    jdbc.update("update team_members set role = 'MEMBER' where team_id = ? and user_id = ?",
                            teamId, other.id());
                    return followWith(id, teamId, true, false, me);
                }).forEach(r -> assertThat(r.status()).as(r.text()).isEqualTo(200));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }, () -> follow(id, teamId, other));
        assertThat(mid.reply().status()).isEqualTo(403);
        assertThat(mid.deleted()).containsExactlyInAnyOrderElementsOf(mid.keys());
    }

    // ------------------------------------------------------------ 클라우드 폴더 → 설계도

    private Reply folderRecipe(long folderId, User user) throws Exception {
        return send(get(BASE + "/follows/folders/" + folderId), user);
    }

    /** 답에는 recipeId 칸 하나만 있어요. 누가 발사했는지는 담지 않아요 */
    private void assertFolderRecipe(long folderId, User user, Long expected) throws Exception {
        Reply reply = folderRecipe(folderId, user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        assertThat(reply.data().propertyNames()).containsExactly("recipeId");
        JsonNode value = reply.data().path("recipeId");
        if (expected == null) {
            assertThat(value.isNull()).as(reply.text()).isTrue();
        } else {
            assertThat(value.isIntegralNumber()).as(reply.text()).isTrue(); // 앱은 글자로 온 번호를 거절해요
            assertThat(value.asLong()).isEqualTo(expected.longValue());
        }
    }

    @Test
    void 발사한_폴더의_설계도는_팀원만_알_수_있어요() throws Exception {
        User mate = member();
        long teamId = managerTeam(mate);
        long recipeId = skillRecipe("폴더 설계도");
        Reply launched = follow(recipeId, teamId, me);
        assertThat(launched.status()).as(launched.text()).isEqualTo(200);
        long folderId = launched.data().path("folderId").asLong();

        assertFolderRecipe(folderId, me, recipeId);
        assertFolderRecipe(folderId, mate, recipeId);
        assertThat(folderRecipe(folderId, null).status()).isEqualTo(401);

        // 남의 팀 폴더와 없는 폴더는 답이 같아요
        Reply outsider = folderRecipe(folderId, author);
        Reply missing = folderRecipe(Long.MAX_VALUE, author);
        assertThat(outsider.status()).isEqualTo(404);
        assertThat(missing.status()).isEqualTo(404);
        assertThat(outsider.text()).isEqualTo(missing.text());

        Reply manual = sendJson(post("/api/teams/" + teamId + "/folders"), "{\"name\":\"손으로 만든 폴더\"}", me);
        assertThat(manual.status()).as(manual.text()).isEqualTo(201);
        assertFolderRecipe(manual.body().path("id").asLong(), me, null);

        Reply renamed = sendJson(patch("/api/folders/" + folderId), "{\"name\":\"바꾼 이름\"}", me);
        assertThat(renamed.status()).as(renamed.text()).isEqualTo(200);
        assertFolderRecipe(folderId, me, recipeId);
    }

    @Test
    void 숨기거나_지운_설계도의_폴더는_번호가_없어요() throws Exception {
        long recipeId = skillRecipe("숨길 설계도");
        Reply launched = follow(recipeId, null, author);
        assertThat(launched.status()).as(launched.text()).isEqualTo(200);
        long folderId = launched.data().path("folderId").asLong();

        jdbc.update("update community.recipes set hidden_at = now() where id = ?", recipeId);
        assertFolderRecipe(folderId, author, null);
        jdbc.update("update community.recipes set hidden_at = null where id = ?", recipeId);
        assertFolderRecipe(folderId, author, recipeId);

        assertThat(send(delete(BASE + "/recipes/" + recipeId), author).status()).isEqualTo(200);
        assertFolderRecipe(folderId, author, null);
    }

    @Test
    void 같은_설계도를_두_번_넣은_폴더는_모두_번호가_있어요() throws Exception {
        long teamId = team("DEV", me);
        long recipeId = skillRecipe("두 번 넣기");
        assertThat(follow(recipeId, teamId, me).status()).isEqualTo(200);
        JsonNode first = existing(recipeId, me);
        Reply again = repeat(recipeId, teamId, me, first.path("lastId").asLong());
        assertThat(again.status()).as(again.text()).isEqualTo(200);
        long secondId = again.data().path("folderId").asLong();
        long firstId = first.path("files").path("folderId").asLong();
        assertThat(secondId).isNotEqualTo(firstId);
        assertFolderRecipe(firstId, me, recipeId);
        assertFolderRecipe(secondId, me, recipeId);
    }

    private interface Call {
        Reply run(int i) throws Exception;
    }

    private List<Reply> together(int n, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<Reply>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit((Callable<Reply>) () -> call.run(index)));
            }
            List<Reply> out = new ArrayList<>();
            for (Future<Reply> f : futures) {
                out.add(f.get(60, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }
}

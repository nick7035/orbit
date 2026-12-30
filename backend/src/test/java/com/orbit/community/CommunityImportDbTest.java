package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;
import com.orbit.github.TokenCrypto;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Orbit 팀에서 가져오기를 진짜 DB 와 가짜 GitHub 서버로 확인해요. ORBIT_TEST_DB 가 있을 때만 돌아요 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0"
})
class CommunityImportDbTest {

    private static final String KEY = "ghp_" + "a1B2c3D4e5".repeat(4);
    private static final String BASE = "/api/community/import";

    private record Answer(int status, String body) {
    }

    private static final Map<String, Answer> ANSWERS = new ConcurrentHashMap<>();
    /** "GET 경로 Authorization" */
    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    private static HttpServer server;

    @DynamicPropertySource
    static void github(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String key = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            REQUESTS.add(key + " " + exchange.getRequestHeaders().getFirst("Authorization"));
            Answer answer = ANSWERS.getOrDefault(key, new Answer(404, "{\"message\":\"Not Found\"}"));
            byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(answer.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("orbit.github.api", () -> url);
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired TokenCrypto crypto;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000) + 5_000_000;

    private record User(long id, String token, String email, String name) {
    }

    private record Reply(int status, JsonNode body, String text) {
        JsonNode data() {
            return body.path("data");
        }

        String code() {
            return body.path("error").path("code").asString();
        }
    }

    private User owner;
    private User other;

    @BeforeEach
    void setUp() {
        REQUESTS.clear();
        owner = member();
        other = member();
    }

    // ------------------------------------------------------------ 도우미

    private User member() {
        int n = ++sequence;
        String email = "im-mail-" + n + "@x.com";
        long id = jdbc.queryForObject("insert into users (email, name) values (?, ?) returning id",
                Long.class, email, "실명" + n);
        return new User(id, tokens.issue(id).value(), email, "실명" + n);
    }

    private long team(String template, User... members) {
        long id = jdbc.queryForObject("insert into teams (name, template) values (?, ?) returning id", Long.class,
                "팀" + (++sequence), template);
        for (User user : members) {
            join(id, user, "2026-12-01T00:00:00Z");
        }
        return id;
    }

    private void join(long teamId, User user, String at) {
        jdbc.update("insert into team_members (team_id, user_id, joined_at) values (?, ?, cast(? as timestamptz))",
                teamId, user.id(), at);
    }

    private long milestone(long teamId, String title, String start) {
        return jdbc.queryForObject("""
                insert into task_milestones (team_id, title, start_date, end_date)
                values (?, ?, cast(? as date), cast(? as date)) returning id
                """, Long.class, teamId, title, start, start);
    }

    private long card(long teamId, int number, String title, Long milestoneId, String createdAt, String completedAt) {
        List<Long> columns = jdbc.queryForList("select id from task_columns where team_id = ?", Long.class, teamId);
        long column = columns.isEmpty()
                ? jdbc.queryForObject("insert into task_columns (team_id, name, position) values (?, '할 일', 0) "
                        + "returning id", Long.class, teamId)
                : columns.get(0);
        return jdbc.queryForObject("""
                insert into tasks (team_id, number, column_id, title, milestone_id, created_at, completed_at)
                values (?, ?, ?, ?, ?, cast(? as timestamptz), cast(? as timestamptz)) returning id
                """, Long.class, teamId, number, column, title, milestoneId, createdAt, completedAt);
    }

    private long repo(long teamId, String name, User connectedBy) {
        return jdbc.queryForObject("""
                insert into github_repos (team_id, owner, name, default_branch, connected_by)
                values (?, 'kim', ?, 'main', ?) returning id
                """, Long.class, teamId, name, connectedBy.id());
    }

    private void connect(User user, String encrypted) {
        jdbc.update("""
                insert into user_oauth_accounts (user_id, provider, provider_user_id, login, access_token_enc)
                values (?, 'GITHUB', ?, 'login', ?)
                """, user.id(), Long.toString(++sequence), encrypted);
    }

    private static String repoName() {
        return "repo" + (++sequence);
    }

    private static void answer(String path, int status, String body) {
        ANSWERS.put("GET " + path, new Answer(status, body));
    }

    private static void repoAnswer(String name, boolean isPrivate) {
        answer("/repos/kim/" + name, 200, "{\"full_name\":\"kim/" + name + "\",\"owner\":{\"login\":\"kim\"},"
                + "\"name\":\"" + name + "\",\"default_branch\":\"main\",\"private\":" + isPrivate + "}");
    }

    /** 파일마다 {경로, 내용 바이트, 목록에 적을 크기} */
    private record Blob(String path, byte[] content, long size) {
        static Blob of(String path, String content) {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            return new Blob(path, bytes, bytes.length);
        }
    }

    private void files(String name, boolean isPrivate, boolean truncated, Blob... blobs) {
        String root = "/repos/kim/" + name;
        repoAnswer(name, isPrivate);
        answer(root + "/git/ref/heads/main", 200, "{\"object\":{\"sha\":\"head\"}}");
        answer(root + "/git/commits/head", 200, "{\"tree\":{\"sha\":\"tree\"}}");
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < blobs.length; i++) {
            entries.add("{\"path\":\"" + blobs[i].path() + "\",\"type\":\"blob\",\"mode\":\"100644\",\"sha\":\"b" + i
                    + "\",\"size\":" + blobs[i].size() + "}");
            answer(root + "/git/blobs/b" + i, 200,
                    "{\"content\":\"" + Base64.getEncoder().encodeToString(blobs[i].content()) + "\"}");
        }
        answer(root + "/git/trees/tree", 200,
                "{\"truncated\":" + truncated + ",\"tree\":[" + String.join(",", entries) + "]}");
    }

    private Reply send(String url, User user) throws Exception {
        var request = get(url);
        if (user != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + user.token());
        }
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        String text = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        return new Reply(response.getStatus(), json.readTree(text), text);
    }

    private Reply read(long teamId, User user) throws Exception {
        return send(BASE + "?teamId=" + teamId, user);
    }

    private Reply ok(String url, User user) throws Exception {
        Reply reply = send(url, user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply;
    }

    private Reply ok(long teamId, User user) throws Exception {
        return ok(BASE + "?teamId=" + teamId, user);
    }

    private static List<String> texts(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add((field == null ? n : n.path(field)).asString()));
        return out;
    }

    // ------------------------------------------------------------ 권한

    @Test
    void 로그인과_팀원_확인() throws Exception {
        long team = team("DEV", owner);
        long trip = team("TRAVEL", owner);
        long otherTeam = team("DEV", other);
        long otherMilestone = milestone(otherTeam, "남의 것", "2026-12-01");
        long otherRepo = repo(otherTeam, repoName(), other);

        assertThat(send(BASE + "/teams", null).status()).isEqualTo(401);
        assertThat(read(team, null).status()).isEqualTo(401);
        assertThat(read(team, other).code()).isEqualTo("NOT_TEAM_MEMBER");
        assertThat(read(team, other).status()).isEqualTo(403);
        assertThat(read(trip, other).status()).isEqualTo(403);
        assertThat(read(trip, owner).status()).isEqualTo(404);
        assertThat(read(trip, owner).code()).isEqualTo("TEAM_NOT_FOUND");
        assertThat(read(999_999_999L, owner).code()).isEqualTo("TEAM_NOT_FOUND");
        Reply milestone = send(BASE + "?teamId=" + team + "&milestoneId=" + otherMilestone, owner);
        assertThat(milestone.status()).isEqualTo(404);
        assertThat(milestone.code()).isEqualTo("TIMELINE_MILESTONE_NOT_FOUND");
        Reply repo = send(BASE + "?teamId=" + team + "&repoId=" + otherRepo, owner);
        assertThat(repo.status()).isEqualTo(404);
        assertThat(repo.code()).isEqualTo("REPO_NOT_FOUND");
    }

    @Test
    void 팀_목록() throws Exception {
        long archived = team("DEV");
        join(archived, owner, "2026-01-01T00:00:00Z");
        jdbc.update("update teams set archived_at = now() where id = ?", archived);
        long late = team("DEV");
        join(late, owner, "2026-12-05T00:00:00Z");
        long early = team("STUDY");
        join(early, owner, "2026-12-01T00:00:00Z");
        team("TRAVEL", owner);
        team("DEV", other);
        long second = milestone(early, "둘째", "2026-12-10");
        long first = milestone(early, "첫째", "2026-12-01");
        long repo = repo(early, "app", owner);

        Reply reply = ok(BASE + "/teams", owner);
        List<Long> ids = new ArrayList<>();
        reply.data().forEach(t -> ids.add(t.path("teamId").asLong()));
        assertThat(ids).containsExactly(early, late, archived);
        assertThat(reply.data().get(0).path("archived").asBoolean()).isFalse();
        assertThat(reply.data().get(2).path("archived").asBoolean()).isTrue();
        assertThat(reply.data().get(0).path("milestones").get(0).path("id").asLong()).isEqualTo(first);
        assertThat(reply.data().get(0).path("milestones").get(1).path("id").asLong()).isEqualTo(second);
        assertThat(reply.data().get(0).path("milestones").get(0).path("startDate").asString()).isEqualTo("2026-12-01");
        assertThat(reply.data().get(0).path("repos").get(0).path("id").asLong()).isEqualTo(repo);
        assertThat(reply.data().get(0).path("repos").get(0).path("fullName").asString()).isEqualTo("kim/app");
        assertThat(reply.text()).doesNotContain(owner.email(), owner.name(), "connectedBy");
        assertThat(ok(BASE + "/teams", member()).data()).isEmpty();
    }

    // ------------------------------------------------------------ 토큰

    @Test
    void 남의_GitHub_토큰은_쓰지_않아요() throws Exception {
        long team = team("DEV", owner, other);
        String name = repoName();
        repo(team, name, owner);
        files(name, false, false);
        String secret = "gho_owner_" + (++sequence);
        connect(owner, crypto.encrypt(secret));

        Reply reply = ok(team, other);
        assertThat(reply.data().path("github").asString()).isEqualTo("NOT_CONNECTED");
        assertThat(reply.data().path("repo").path("url").asString()).isEqualTo("https://github.com/kim/" + name);
        assertThat(reply.data().path("repo").path("isPrivate").isNull()).isTrue();
        assertThat(REQUESTS).isEmpty();

        Reply mine = ok(team, owner);
        assertThat(mine.data().path("github").asString()).isEqualTo("OK");
        assertThat(REQUESTS).isNotEmpty().allMatch(r -> r.endsWith("Bearer " + secret));
        assertThat(mine.text()).doesNotContain(secret, owner.email(), owner.name(), "connectedBy");
    }

    @Test
    void 못_읽는_토큰은_NOT_CONNECTED() throws Exception {
        long team = team("DEV", owner);
        repo(team, repoName(), owner);
        connect(owner, "v1:broken");

        assertThat(ok(team, owner).data().path("github").asString()).isEqualTo("NOT_CONNECTED");
    }

    // ------------------------------------------------------------ GitHub

    @Test
    void GitHub_오류는_값으로_알려_줘요() throws Exception {
        connect(owner, crypto.encrypt("token"));
        Map<Integer, String> expected = Map.of(403, "NO_ACCESS", 404, "NO_ACCESS", 401, "NO_ACCESS", 500, "FAILED");
        for (var entry : expected.entrySet()) {
            long team = team("DEV", owner);
            String name = repoName();
            repo(team, name, owner);
            answer("/repos/kim/" + name, entry.getKey(), "{\"message\":\"no\"}");
            card(team, 1, "끝낸 일", null, "2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z");

            Reply reply = ok(team, owner);
            assertThat(reply.data().path("github").asString()).as("" + entry.getKey()).isEqualTo(entry.getValue());
            assertThat(reply.data().path("repo").path("fullName").asString()).isEqualTo("kim/" + name);
            assertThat(reply.data().path("cards")).hasSize(1);
        }
    }

    @Test
    void 파일을_읽다가_실패하면_읽은_것을_버려요() throws Exception {
        connect(owner, crypto.encrypt("token"));
        long team = team("DEV", owner);
        String name = repoName();
        repo(team, name, owner);
        files(name, false, false, Blob.of("CLAUDE.md", "a"), Blob.of("AGENTS.md", "b"));
        answer("/repos/kim/" + name + "/git/blobs/b0", 500, "{}");

        Reply reply = ok(team, owner);
        assertThat(reply.data().path("github").asString()).isEqualTo("FAILED");
        assertThat(reply.data().path("setups")).isEmpty();
        assertThat(reply.data().path("repo").path("isPrivate").isNull()).isTrue();
    }

    @Test
    void 빈_저장소와_저장소_여러_개() throws Exception {
        connect(owner, crypto.encrypt("token"));
        long team = team("DEV", owner);
        assertThat(ok(team, owner).data().path("github").asString()).isEqualTo("NO_REPO");

        String name = repoName();
        long id = repo(team, name, owner);
        repoAnswer(name, false); // ref 는 404 → 빈 저장소
        Reply empty = ok(team, owner);
        assertThat(empty.data().path("github").asString()).isEqualTo("OK");
        assertThat(empty.data().path("setups")).isEmpty();
        assertThat(empty.data().path("stacks")).isEmpty();
        assertThat(empty.data().path("period").isNull()).isTrue();

        repo(team, repoName(), owner);
        Reply many = ok(team, owner);
        assertThat(many.data().path("github").asString()).isEqualTo("NO_REPO");
        assertThat(many.data().path("repo").isNull()).isTrue();
        assertThat(ok(BASE + "?teamId=" + team + "&repoId=" + id, owner).data().path("github").asString())
                .isEqualTo("OK");
    }

    @Test
    void 설정_파일과_기술_스택() throws Exception {
        connect(owner, crypto.encrypt("token"));
        long team = team("DEV", owner);
        String name = repoName();
        repo(team, name, owner);
        String big = "x".repeat(130_000);
        files(name, false, true,
                Blob.of("CLAUDE.md", "\uFEFF# 규칙\r\n토큰 " + KEY + "\r\n\r\n"),
                Blob.of("AGENTS.md", "DB_URL=postgres://user:hunter2pass@dbserver/app"),
                Blob.of("docs/DESIGN.md", "가".repeat(30_001)),
                Blob.of(".mcp.json", big),
                new Blob("GEMINI.md", new byte[] {(byte) 0xC7, (byte) 0xD1}, 2),
                Blob.of("package.json", "{\"dependencies\":{\"react\":\"19\"},\"devDependencies\":{\"vite\":\"7\"}}"));

        Reply reply = ok(team, owner);
        JsonNode data = reply.data();
        assertThat(data.path("github").asString()).isEqualTo("OK");
        assertThat(data.path("partial").asBoolean()).isTrue();
        assertThat(data.path("repo").path("isPrivate").asBoolean()).isFalse();
        assertThat(texts(data.path("stacks"), null)).containsExactly("React", "Vite");
        JsonNode setups = data.path("setups");
        assertThat(texts(setups, "path")).containsExactly("AGENTS.md", "CLAUDE.md", ".mcp.json", "docs/DESIGN.md");
        JsonNode agents = setups.get(0);
        JsonNode claude = setups.get(1);
        assertThat(claude.path("secrets").asInt()).isEqualTo(1);
        assertThat(claude.path("content").asString()).isEqualTo("# 규칙\n토큰 " + KEY);
        assertThat(claude.path("url").asString()).isEqualTo("https://github.com/kim/" + name + "/blob/main/CLAUDE.md");
        assertThat(agents.path("secrets").asInt()).isZero();
        assertThat(agents.path("warnings").asInt()).isEqualTo(1);
        assertThat(setups.get(2).path("tooLarge").asBoolean()).isTrue();
        assertThat(setups.get(2).path("content").isNull()).isTrue();
        assertThat(setups.get(3).path("tooLarge").asBoolean()).isTrue();
        // 120KB 를 넘는 파일은 내용을 요청하지도 않아요
        assertThat(REQUESTS).noneMatch(r -> r.startsWith("GET /repos/kim/" + name + "/git/blobs/b3 "));
    }

    @Test
    void 비공개_저장소는_파일_주소가_없어요() throws Exception {
        connect(owner, crypto.encrypt("token"));
        long team = team("DEV", owner);
        String name = repoName();
        repo(team, name, owner);
        files(name, true, false, Blob.of("CLAUDE.md", "a"));

        JsonNode data = ok(team, owner).data();
        assertThat(data.path("repo").path("isPrivate").asBoolean()).isTrue();
        assertThat(data.path("setups").get(0).path("url").isNull()).isTrue();
    }

    // ------------------------------------------------------------ 카드 · 기간

    @Test
    void 끝낸_카드마다_앞_100개에서_안내를_빼고_순서대로_가져와요() throws Exception {
        long team = team("DEV", owner);
        long first = milestone(team, "1차", "2026-12-01");
        long second = milestone(team, "2차", "2026-12-02");
        String at = "2026-12-01T00:00:00Z";
        long many = card(team, 3, "긴 목록", first, at, at);
        card(team, 2, "제목만", first, at, at);
        long one = card(team, 1, "첫 카드", first, at, at);
        long open = card(team, 4, "진행 중", first, at, null);
        long later = card(team, 5, "다음", second, at, at);
        long outside = card(team("DEV", other), 1, "다른 팀", null, at, at);
        jdbc.update("""
                insert into task_checklist_items (task_id, position, title, done) values
                (?, 2, '둘째', true), (?, 1, ' 첫째 ', false), (?, 2, '프롬프트 1: 만들기', false),
                (?, 3, ?, false), (?, 4, ?, false), (?, 5, ?, false), (?, 6, '  ', false),
                (?, 1, '미완료', false), (?, 1, '다른 단계', false), (?, 1, '다른 팀', false)
                """, one, one, one, one, " " + FollowCards.SETUP_TITLE, one, FollowSafe.SKIPPED_STEP,
                one, "프롬프트 12: " + FollowSafe.SKIPPED_PROMPT + " ", one, open, later, outside);
        jdbc.update("""
                insert into task_checklist_items (task_id, position, title)
                select ?, n, '항목' || n from generate_series(101, 1, -1) n
                """, many);

        JsonNode cards = ok(BASE + "?teamId=" + team + "&milestoneId=" + first, owner).data().path("cards");
        assertThat(texts(cards, "title")).containsExactly("첫 카드", "제목만", "긴 목록");
        assertThat(cards.get(0).propertyNames()).containsExactlyInAnyOrder("number", "title", "completedAt", "steps");
        assertThat(texts(cards.get(0).path("steps"), null)).containsExactly("첫째", "둘째", "프롬프트 1: 만들기");
        assertThat(cards.get(1).path("steps").isArray()).isTrue();
        assertThat(cards.get(1).path("steps")).isEmpty();
        assertThat(texts(cards.get(2).path("steps"), null)).hasSize(100).startsWith("항목1").endsWith("항목100");
    }

    @Test
    void 끝낸_카드와_기간() throws Exception {
        long team = team("DEV", owner);
        long first = milestone(team, "1차", "2026-12-01");
        long empty = milestone(team, "빈 것", "2026-12-20");
        // 서울 시간: 만든 날 12/1 23:59, 끝낸 날 12/4 00:00
        card(team, 1, "뒤에 끝냄", first, "2026-12-01T14:59:00Z", "2026-12-03T15:00:00Z");
        card(team, 2, "먼저 끝냄", first, "2026-12-02T00:00:00Z", "2026-12-02T01:00:00Z");
        card(team, 3, "다른 단계", null, "2026-11-01T00:00:00Z", "2026-12-10T00:00:00Z");
        card(team, 4, "안 끝남", first, "2026-12-02T00:00:00Z", null);

        JsonNode data = ok(BASE + "?teamId=" + team + "&milestoneId=" + first, owner).data();
        assertThat(texts(data.path("cards"), "title")).containsExactly("먼저 끝냄", "뒤에 끝냄");
        assertThat(data.path("cards").get(1).path("completedAt").asString()).isEqualTo("2026-12-03T15:00:00Z");
        assertThat(data.path("period").path("from").asString()).isEqualTo("2026-12-01");
        assertThat(data.path("period").path("to").asString()).isEqualTo("2026-12-04");
        assertThat(data.path("period").path("days").asInt()).isEqualTo(4);

        assertThat(ok(team, owner).data().path("cards")).hasSize(3);
        JsonNode none = ok(BASE + "?teamId=" + team + "&milestoneId=" + empty, owner).data();
        assertThat(none.path("cards")).isEmpty();
        assertThat(none.path("period").isNull()).isTrue();
    }

    // ------------------------------------------------------------ 제한

    @Test
    void 한_시간에_30번까지고_잘못된_요청은_세지_않아요() throws Exception {
        long team = team("DEV", owner);
        long otherTeam = team("DEV", other);
        for (int i = 0; i < 5; i++) {
            assertThat(read(otherTeam, owner).status()).isEqualTo(403);
        }
        for (int i = 0; i < 30; i++) {
            ok(team, owner);
        }
        Reply limited = read(team, owner);
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.code()).isEqualTo("COMMUNITY_RATE_LIMITED");
    }
}

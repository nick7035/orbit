package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;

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
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 콘테스트(V76)를 진짜 DB 로 확인해요.
 * 설정 · 속성은 CommunityDbTest 와 똑같이 맞춰 같은 컨텍스트를 써요. ORBIT_TEST_DB 가 있을 때만 돌아요.
 * 다른 시험이 만든 콘테스트도 같은 DB 에 있어서, 목록은 내가 만든 id 로만 찾아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0", "orbit.community.admin-emails= , Community-Admin@X.com "
})
class ContestDbTest {

    private static final String BASE = "/api/community";
    private static final String ADMIN_EMAIL = "community-admin@x.com";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired ContestService service;
    @Autowired TransactionTemplate tx;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000) + 5_000_000;

    private record User(long id, String token, String nickname) {
    }

    private record Reply(int status, JsonNode body, MockHttpServletResponse response) {
        JsonNode data() {
            return body.path("data");
        }

        String text() {
            return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        }

        String code() {
            return body.path("error").path("code").asString();
        }
    }

    private User owner;
    private User other;
    private User admin;

    @BeforeEach
    void setUp() throws Exception {
        owner = member();
        other = member();
        admin = admin();
    }

    // ------------------------------------------------------------ 도우미

    private User member() throws Exception {
        int n = ++sequence;
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, "ct-mail-" + n + "@x.com", "실명" + n, "오빗" + n);
        User user = new User(id, tokens.issue(id).value(), "c" + n);
        assertThat(sendJson(put(BASE + "/me"), json.writeValueAsString(Map.of("nickname", user.nickname())), user)
                .status()).isEqualTo(200);
        return user;
    }

    private User admin() throws Exception {
        List<Long> ids = jdbc.queryForList("select id from users where email = ?", Long.class, ADMIN_EMAIL);
        if (ids.isEmpty()) {
            long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, '운영자실명', '운영자별명') "
                    + "returning id", Long.class, ADMIN_EMAIL);
            User created = new User(id, tokens.issue(id).value(), "adminnick");
            assertThat(sendJson(put(BASE + "/me"), "{\"nickname\":\"adminnick\"}", created).status()).isEqualTo(200);
            return created;
        }
        return new User(ids.get(0), tokens.issue(ids.get(0)).value(), "adminnick");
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

    private long recipe(User user, String title) throws Exception {
        return recipe(user, title, "https://example.com");
    }

    private Map<String, Object> recipeForm(String title, String site) {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", title);
        form.put("category", "GAME");
        form.put("siteUrl", site);
        form.put("repoUrl", "https://github.com/example/demo");
        form.put("tools", List.of("Claude Code"));
        form.put("models", List.of("Claude Sonnet"));
        form.put("prompts", List.of(Map.of("body", "만들어 줘")));
        form.put("setups", List.of());
        return form;
    }

    private long recipe(User user, String title, String site) throws Exception {
        Reply reply = sendJson(post(BASE + "/recipes"), json.writeValueAsString(recipeForm(title, site)), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("id").asLong();
    }

    private static Map<String, Object> contestForm(String title, Instant startsAt, Instant endsAt) {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("title", title);
        form.put("description", "주제 설명\n두 번째 줄   ");
        form.put("startsAt", startsAt == null ? null : startsAt.toString());
        form.put("endsAt", endsAt == null ? null : endsAt.toString());
        form.put("voteEndsAt", endsAt == null ? null : endsAt.plus(Duration.ofDays(2)).toString());
        return form;
    }

    private Reply createContest(Map<String, Object> form, User user) throws Exception {
        return sendJson(post(BASE + "/admin/contests"), json.writeValueAsString(form), user);
    }

    /** 진행 중인 콘테스트 */
    private long openContest(String title) throws Exception {
        Instant now = Instant.now();
        Reply reply = createContest(contestForm(title, now.minus(Duration.ofHours(1)), now.plus(Duration.ofDays(7))),
                admin);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data().path("id").asLong();
    }

    private Reply enter(long recipeId, long contestId, User user) throws Exception {
        return sendJson(put(BASE + "/recipes/" + recipeId + "/contest"),
                json.writeValueAsString(Map.of("contestId", contestId)), user);
    }

    private Reply withdraw(long recipeId, User user) throws Exception {
        return send(delete(BASE + "/recipes/" + recipeId + "/contest"), user);
    }

    private Reply withdraw(long recipeId, long contestId, User user) throws Exception {
        return send(delete(BASE + "/recipes/" + recipeId + "/contest").param("contestId", "" + contestId), user);
    }

    private Reply close(long contestId) throws Exception {
        return send(post(BASE + "/admin/contests/" + contestId + "/close"), admin);
    }

    private Reply award(long contestId, long recipeId, String name, int order) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("award", name);
        body.put("order", order);
        return sendJson(put(BASE + "/admin/contests/" + contestId + "/entries/" + recipeId + "/award"),
                json.writeValueAsString(body), admin);
    }

    private Reply announce(long contestId) throws Exception {
        return send(post(BASE + "/admin/contests/" + contestId + "/announce"), admin);
    }

    private JsonNode contest(long id, User user) throws Exception {
        Reply reply = send(get(BASE + "/contests/" + id), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data();
    }

    private JsonNode summary(long id) throws Exception {
        Reply reply = send(get(BASE + "/contests"), null);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        for (JsonNode c : reply.data()) {
            if (c.path("id").asLong() == id) {
                return c;
            }
        }
        return null;
    }

    private List<Long> entryIds(long contestId, User user) throws Exception {
        Reply reply = send(get(BASE + "/contests/" + contestId + "/entries"), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        List<Long> ids = new ArrayList<>();
        reply.data().path("items").forEach(c -> ids.add(c.path("id").asLong()));
        return ids;
    }

    private JsonNode detail(long recipeId, User user) throws Exception {
        Reply reply = send(get(BASE + "/recipes/" + recipeId), user);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data();
    }

    /** 레시피 목록에서 그 카드 (최신순이라 방금 만든 글은 첫 쪽에 있어요) */
    private JsonNode card(long recipeId) throws Exception {
        Reply reply = send(get(BASE + "/recipes?q=" + "ct-" + recipeId), null);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        for (JsonNode c : reply.data().path("items")) {
            if (c.path("id").asLong() == recipeId) {
                return c;
            }
        }
        throw new AssertionError("카드가 없어요: " + recipeId);
    }

    /** 제목에 id 를 넣어 검색으로 찾을 수 있게 */
    private long titled(User user) throws Exception {
        long id = recipe(user, "임시");
        jdbc.update("update community.recipes set title = ? where id = ?", "콘테스트 ct-" + id, id);
        return id;
    }

    // ------------------------------------------------------------ 1. 만들기와 상태

    @Test
    void 운영자만_만들고_상태는_시각으로_정해요() throws Exception {
        Instant now = Instant.now();
        assertThat(createContest(contestForm("남이 만들기", now, now.plusSeconds(60)), owner).status()).isEqualTo(403);
        assertThat(createContest(contestForm("로그인 없이", now, now.plusSeconds(60)), null).status()).isEqualTo(401);

        Reply bad = createContest(contestForm("  ", now, now.minusSeconds(1)), admin);
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.text()).contains("title").contains("endsAt");
        assertThat(createContest(contestForm("시각 없음", null, null), admin).status()).isEqualTo(400);
        // DB 는 마이크로초까지 저장해서, 그보다 작은 차이는 같은 시각이에요
        Instant tick = Instant.parse("2030-01-01T00:00:00.000001100Z");
        assertThat(createContest(contestForm("거의 같은 시각", tick, tick.plusNanos(500)), admin).status()).isEqualTo(400);
        assertThat(createContest(contestForm("두\n줄", now, now.plusSeconds(60)), admin).status()).isEqualTo(400);

        long upcoming = createContest(contestForm("예정", now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(2))),
                admin).data().path("id").asLong();
        long open = openContest("진행 중");
        assertThat(summary(upcoming).path("status").asString()).isEqualTo("UPCOMING");
        assertThat(summary(open).path("status").asString()).isEqualTo("OPEN");
        assertThat(summary(open).path("entryCount").asLong()).isZero();

        JsonNode d = contest(open, null);
        assertThat(d.path("description").asString()).isEqualTo("주제 설명\n두 번째 줄");
        assertThat(d.path("winners").size()).isZero();
        assertThat(d.path("myEntry").isNull()).isTrue();

        assertThat(close(open).status()).isEqualTo(200);
        assertThat(summary(open).path("status").asString()).isEqualTo("VOTING");
        assertThat(closeVote(open).status()).isEqualTo(200);
        assertThat(summary(open).path("status").asString()).isEqualTo("JUDGING");
        assertThat(close(open).status()).isEqualTo(409);
        assertThat(close(upcoming).status()).isEqualTo(409);
        assertThat(send(get(BASE + "/contests/999999999"), null).status()).isEqualTo(404);
        // 다른 사람은 운영자 목록을 못 봐요
        assertThat(send(get(BASE + "/admin/contests"), owner).status()).isEqualTo(403);
        assertThat(send(get(BASE + "/admin/contests"), admin).status()).isEqualTo(200);
    }

    @Test
    void 기간_고치기_규칙() throws Exception {
        Instant now = Instant.now();
        long open = openContest("기간");
        JsonNode c = contest(open, null);
        Instant starts = Instant.parse(c.path("startsAt").asString());
        Instant ends = Instant.parse(c.path("endsAt").asString());
        // 시작한 뒤에는 시작 시각을 못 바꿔요
        assertThat(sendJson(put(BASE + "/admin/contests/" + open),
                json.writeValueAsString(contestForm("기간", starts.minusSeconds(60), ends)), admin).status()).isEqualTo(400);
        // 지난 마감으로는 못 바꿔요
        assertThat(sendJson(put(BASE + "/admin/contests/" + open),
                json.writeValueAsString(contestForm("기간", starts, now.minusSeconds(1))), admin).status()).isEqualTo(400);
        // 제목 · 마감 미루기는 돼요
        assertThat(sendJson(put(BASE + "/admin/contests/" + open),
                json.writeValueAsString(contestForm("새 제목", starts, ends.plus(Duration.ofDays(1)))), admin)
                .status()).isEqualTo(200);
        assertThat(contest(open, null).path("title").asString()).isEqualTo("새 제목");
        // 마감 뒤에는 제목만
        assertThat(close(open).status()).isEqualTo(200);
        c = contest(open, null);
        starts = Instant.parse(c.path("startsAt").asString());
        ends = Instant.parse(c.path("endsAt").asString());
        assertThat(sendJson(put(BASE + "/admin/contests/" + open),
                json.writeValueAsString(contestForm("마감 뒤", starts, ends.plus(Duration.ofDays(1)))), admin)
                .status()).isEqualTo(400);
        var edit = contestForm("마감 뒤", starts, ends);
        edit.put("voteEndsAt", c.path("voteEndsAt").asString());
        assertThat(sendJson(put(BASE + "/admin/contests/" + open), json.writeValueAsString(edit), admin).status())
                .isEqualTo(200);
    }

    // ------------------------------------------------------------ 2. 내기 · 빼기

    @Test
    void 한_회차에_한_사람당_하나() throws Exception {
        long contest = openContest("한 사람 하나");
        long a = titled(owner);
        long b = titled(owner);
        long mineOther = titled(other);

        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(enter(a, contest, owner).status()).as("같은 회차에 다시 내면 성공").isEqualTo(200);
        Reply second = enter(b, contest, owner);
        assertThat(second.status()).isEqualTo(409);
        assertThat(second.code()).isEqualTo("COMMUNITY_CONTEST_ENTERED");
        assertThat(second.text()).contains("이미 낸 설계도");
        // 남의 글 403, 없는 글 404, 없는 콘테스트 404, 로그인 없이 401
        assertThat(enter(mineOther, contest, owner).status()).isEqualTo(403);
        assertThat(enter(999999999L, contest, owner).status()).isEqualTo(404);
        assertThat(enter(b, 999999999L, owner).status()).isEqualTo(404);
        assertThat(enter(b, contest, null).status()).isEqualTo(401);
        assertThat(sendJson(put(BASE + "/recipes/" + b + "/contest"), "{}", owner).status()).isEqualTo(400);

        assertThat(enter(mineOther, contest, other).status()).isEqualTo(200);
        assertThat(summary(contest).path("entryCount").asLong()).isEqualTo(2);
        assertThat(entryIds(contest, null)).containsExactly(mineOther, a);
        assertThat(contest(contest, owner).path("myEntry").asLong()).isEqualTo(a);
        assertThat(contest(contest, null).path("myEntry").isNull()).isTrue();

        // 카드 · 상세 표시
        JsonNode card = card(a);
        assertThat(card.path("contest").path("id").asLong()).isEqualTo(contest);
        assertThat(card.path("contest").path("title").asString()).isEqualTo("한 사람 하나");
        assertThat(card.path("contest").path("award").isNull()).isTrue();
        assertThat(card.path("awards").size()).isZero();
        assertThat(card(b).path("contest").isNull()).isTrue();
        JsonNode contests = detail(a, null).path("contests");
        assertThat(contests.size()).isEqualTo(1);
        assertThat(contests.get(0).path("status").asString()).isEqualTo("OPEN");
        assertThat(contests.get(0).path("editedAfterClose").asBoolean()).isFalse();

        // 빼면 다른 레시피를 낼 수 있어요
        assertThat(withdraw(a, owner).status()).isEqualTo(200);
        assertThat(withdraw(a, owner).status()).as("두 번 빼도 성공").isEqualTo(200);
        assertThat(withdraw(a, other).status()).isEqualTo(403);
        assertThat(enter(b, contest, owner).status()).isEqualTo(200);
        assertThat(entryIds(contest, null)).containsExactly(b, mineOther);
    }

    @Test
    void 예정이나_마감된_콘테스트에는_못_내요() throws Exception {
        Instant now = Instant.now();
        long upcoming = createContest(contestForm("예정", now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(2))),
                admin).data().path("id").asLong();
        long a = titled(owner);
        Reply r = enter(a, upcoming, owner);
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("COMMUNITY_CONTEST_CLOSED");

        long contest = openContest("마감");
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(close(contest).status()).isEqualTo(200);
        assertThat(enter(titled(other), contest, other).status()).isEqualTo(409);
        assertThat(withdraw(a, owner).status()).as("마감 뒤에는 못 빼요").isEqualTo(409);
        assertThat(entryIds(contest, null)).containsExactly(a);

        assertThat(closeVote(contest).status()).isEqualTo(200);
        // 심사 중인 회차에 나가 있으면 다른 회차에 못 내요
        long next = openContest("다음");
        Reply busy = enter(a, next, owner);
        assertThat(busy.status()).isEqualTo(409);
        assertThat(busy.text()).contains("다른 콘테스트에 나가 있어요");
    }

    @Test
    void 숨긴_레시피는_못_내고_목록에서_빠져요() throws Exception {
        long contest = openContest("숨김");
        long a = titled(owner);
        long b = titled(other);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(enter(b, contest, other).status()).isEqualTo(200);
        assertThat(send(put(BASE + "/admin/recipes/" + a + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(entryIds(contest, null)).containsExactly(b);
        assertThat(entryIds(contest, owner)).as("쓴 사람에게도 목록에서는 빠져요").containsExactly(b);
        assertThat(summary(contest).path("entryCount").asLong()).isEqualTo(1);
        // 운영자 목록에는 표시와 함께 있어요
        JsonNode entries = send(get(BASE + "/admin/contests/" + contest + "/entries"), admin).data();
        assertThat(entries.size()).isEqualTo(2);
        boolean seen = false;
        for (JsonNode e : entries) {
            if (e.path("recipeId").asLong() == a) {
                seen = e.path("hidden").asBoolean();
            }
        }
        assertThat(seen).isTrue();
        // 숨긴 글은 새로 못 내고, 빼기는 돼요
        long next = openContest("숨김 다음");
        assertThat(enter(a, next, owner).status()).isEqualTo(400);
        assertThat(withdraw(a, owner).status()).isEqualTo(200);
    }

    @Test
    void 발표를_취소한_회차가_있어도_진행_중인_회차에서_뺄_수_있어요() throws Exception {
        long old = openContest("옛 회차");
        long a = titled(owner);
        long b = titled(other);
        assertThat(enter(a, old, owner).status()).isEqualTo(200);
        assertThat(enter(b, old, other).status()).isEqualTo(200);
        assertThat(close(old).status()).isEqualTo(200);
        assertThat(closeVote(old).status()).isEqualTo(200);
        assertThat(award(old, b, "대상", 1).status()).isEqualTo(200);
        assertThat(announce(old).status()).isEqualTo(200);
        long now = openContest("지금 회차");
        assertThat(enter(a, now, owner).status()).isEqualTo(200);
        assertThat(send(delete(BASE + "/admin/contests/" + old + "/announce"), admin).status()).isEqualTo(200);

        assertThat(withdraw(a, old, owner).status()).as("심사 중인 옛 회차에서는 못 빼요").isEqualTo(409);
        assertThat(entryIds(now, null)).containsExactly(a);
        assertThat(withdraw(a, now, owner).status()).isEqualTo(200);
        assertThat(entryIds(now, null)).isEmpty();
        assertThat(entryIds(old, null)).contains(a);
        assertThat(withdraw(a, now, owner).status()).as("두 번 빼도 성공").isEqualTo(200);
        assertThat(withdraw(a, owner).status()).as("옛 회차에만 남았어요").isEqualTo(409);

        // 번호 없이 불러도 진행 중인 회차에서만 빠져요
        jdbc.update("insert into community.contest_entries (contest_id, recipe_id, author_id) values (?, ?, ?)",
                now, a, owner.id());
        assertThat(withdraw(a, owner).status()).isEqualTo(200);
        assertThat(entryIds(now, null)).isEmpty();
        assertThat(entryIds(old, null)).contains(a);
    }

    @Test
    void 발표_전에는_상을_정했는지_안내_글로_알_수_없어요() throws Exception {
        long contest = openContest("발표 전");
        long a = titled(owner);
        long b = titled(other);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(enter(b, contest, other).status()).isEqualTo(200);
        assertThat(close(contest).status()).isEqualTo(200);
        assertThat(closeVote(contest).status()).isEqualTo(200);
        assertThat(award(contest, a, "대상", 1).status()).isEqualTo(200);
        long next = openContest("발표 전 다음");
        assertThat(enter(a, next, owner).text()).isEqualTo(enter(b, next, other).text())
                .contains("다른 콘테스트에 나가 있어요");
    }

    @Test
    void 콘테스트를_읽는_사이_발표를_취소하고_상을_바꿔도_새_상이_안_나와요() throws Exception {
        long contest = openContest("읽는 사이");
        long a = titled(owner);
        long b = titled(other);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(enter(b, contest, other).status()).isEqualTo(200);
        assertThat(close(contest).status()).isEqualTo(200);
        assertThat(closeVote(contest).status()).isEqualTo(200);
        assertThat(award(contest, a, "대상", 1).status()).isEqualTo(200);
        assertThat(announce(contest).status()).isEqualTo(200);
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var holder = jdbc.getDataSource().getConnection(); var sql = holder.createStatement()) {
            holder.setAutoCommit(false);
            sql.execute("lock table community.contest_votes in access exclusive mode");
            var reading = pool.submit(() -> contest(contest, null));
            for (int i = 0; jdbc.queryForObject("select count(*) from pg_stat_activity where datname = "
                    + "current_database() and wait_event_type = 'Lock'", Long.class) == 0; i++) {
                assertThat(i).as("상세가 기다리지 않았어요").isLessThan(200);
                Thread.sleep(50);
            }
            sql.execute("update community.contests set announced_at = null where id = " + contest);
            sql.execute("update community.contest_entries set award = null, award_order = null where recipe_id = " + a);
            sql.execute("update community.contest_entries set award = '대상', award_order = 1 where recipe_id = " + b);
            holder.commit();
            JsonNode winners = reading.get(10, java.util.concurrent.TimeUnit.SECONDS).path("winners");
            assertThat(winners.size()).isOne();
            assertThat(winners.get(0).path("recipe").path("id").asLong()).isEqualTo(a);
            assertThat(winners.get(0).path("award").asString()).isEqualTo("대상");
        } finally {
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------ 3. 상과 발표

    @Test
    void 상은_마감_뒤에_붙이고_발표해야_보여요() throws Exception {
        long contest = openContest("발표");
        long a = titled(owner);
        long b = titled(other);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(enter(b, contest, other).status()).isEqualTo(200);

        assertThat(award(contest, a, "대상", 1).status()).as("진행 중에는 못 붙여요").isEqualTo(409);
        assertThat(announce(contest).status()).isEqualTo(409);
        assertThat(close(contest).status()).isEqualTo(200);
        assertThat(closeVote(contest).status()).isEqualTo(200);
        assertThat(announce(contest).status()).as("수상작이 없어요").isEqualTo(400);
        assertThat(award(contest, a, "", 1).status()).isEqualTo(400);
        assertThat(award(contest, a, "가".repeat(21), 1).status()).isEqualTo(400);
        assertThat(award(contest, a, "대상", 0).status()).isEqualTo(400);
        assertThat(award(contest, titled(owner), "대상", 1).status()).as("참가작이 아니에요").isEqualTo(404);
        assertThat(sendJson(put(BASE + "/admin/contests/" + contest + "/entries/" + a + "/award"),
                "{\"award\":\"대상\",\"order\":1}", owner).status()).isEqualTo(403);
        assertThat(award(contest, a, "1등", 1).status()).isEqualTo(200);
        assertThat(award(contest, a, "1등", 1).status()).as("같은 작품은 다시 저장돼요").isEqualTo(200);
        Reply second = award(contest, b, "1등", 2);
        assertThat(second.status()).isEqualTo(400);
        assertThat(second.text()).contains("1등은 한 작품에만 줄 수 있어요");
        assertThat(award(contest, a, "공동 1등", 1).status()).isEqualTo(200);
        assertThat(award(contest, b, "공동 1등", 2).status()).as("동점이면 같이 받아요").isEqualTo(200);
        assertThat(award(contest, a, "우수상", 1).status()).isEqualTo(200);
        assertThat(award(contest, b, "1등", 2).status()).as("먼저 준 1등을 바꾸면 줄 수 있어요").isEqualTo(200);
        assertThat(award(contest, b, "우수상", 2).status()).as("다른 상은 여럿에게 줘도 돼요").isEqualTo(200);
        assertThat(award(contest, a, "대상", 1).status()).isEqualTo(200);

        // 발표 전에는 상이 안 보여요
        assertThat(contest(contest, null).path("winners").size()).isZero();
        assertThat(card(a).path("contest").path("award").isNull()).isTrue();
        assertThat(detail(a, null).path("contests").get(0).path("award").isNull()).isTrue();

        assertThat(announce(contest).status()).isEqualTo(200);
        assertThat(announce(contest).status()).as("두 번 발표해도 성공").isEqualTo(200);
        JsonNode d = contest(contest, null);
        assertThat(d.path("status").asString()).isEqualTo("ANNOUNCED");
        assertThat(d.path("winners").size()).isEqualTo(2);
        assertThat(d.path("winners").get(0).path("award").asString()).isEqualTo("대상");
        assertThat(d.path("winners").get(0).path("recipe").path("id").asLong()).isEqualTo(a);
        assertThat(d.path("winners").get(1).path("award").asString()).isEqualTo("우수상");
        JsonNode card = card(a);
        assertThat(card.path("contest").path("award").asString()).isEqualTo("대상");
        assertThat(card.path("awards").get(0).path("award").asString()).isEqualTo("대상");
        assertThat(card.path("awards").get(0).path("contestId").asLong()).isEqualTo(contest);
        assertThat(award(contest, a, "바꾸기", 1).status()).as("발표 뒤에는 못 바꿔요").isEqualTo(409);

        // 발표 취소하면 다시 숨어요
        assertThat(send(delete(BASE + "/admin/contests/" + contest + "/announce"), admin).status()).isEqualTo(200);
        assertThat(contest(contest, null).path("winners").size()).isZero();
        assertThat(card(a).path("awards").size()).isZero();
        assertThat(announce(contest).status()).isEqualTo(200);

        // 숨긴 수상작은 수상작에서도 빠져요
        assertThat(send(put(BASE + "/admin/recipes/" + b + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(contest(contest, null).path("winners").size()).isEqualTo(1);
    }

    @Test
    void 떨어진_레시피는_다시_내고_상_받은_레시피는_못_내요() throws Exception {
        long first = openContest("1회");
        long winner = titled(owner);
        long loser = titled(other);
        assertThat(enter(winner, first, owner).status()).isEqualTo(200);
        assertThat(enter(loser, first, other).status()).isEqualTo(200);
        assertThat(close(first).status()).isEqualTo(200);
        assertThat(closeVote(first).status()).isEqualTo(200);
        assertThat(award(first, winner, "대상", 1).status()).isEqualTo(200);
        assertThat(announce(first).status()).isEqualTo(200);

        long second = openContest("2회");
        Reply again = enter(winner, second, owner);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.text()).contains("상을 받은 설계도는 다시 낼 수 없어요");
        assertThat(enter(loser, second, other).status()).isEqualTo(200);

        // 두 회차에 나간 레시피: 카드는 최근 회차, 상세는 둘 다
        assertThat(card(loser).path("contest").path("id").asLong()).isEqualTo(second);
        JsonNode contests = detail(loser, null).path("contests");
        assertThat(contests.size()).isEqualTo(2);
        assertThat(contests.get(0).path("id").asLong()).isEqualTo(second);
        assertThat(contests.get(1).path("status").asString()).isEqualTo("ANNOUNCED");
        // 빼기는 진행 중인 회차에서만, 끝난 회차 기록은 그대로
        assertThat(withdraw(loser, other).status()).isEqualTo(200);
        assertThat(detail(loser, null).path("contests").size()).isEqualTo(1);
    }

    @Test
    void 마감_뒤에_고치면_표시돼요() throws Exception {
        long contest = openContest("고침");
        long a = titled(owner);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(close(contest).status()).isEqualTo(200);
        assertThat(detail(a, null).path("contests").get(0).path("editedAfterClose").asBoolean()).isFalse();
        jdbc.update("update community.recipes set updated_at = now() + interval '1 second' where id = ?", a);
        assertThat(detail(a, null).path("contests").get(0).path("editedAfterClose").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------ 4. 지우기 · 동시에

    @Test
    void 참가작이_있으면_못_지워요() throws Exception {
        long empty = openContest("빈 콘테스트");
        assertThat(send(delete(BASE + "/admin/contests/" + empty), owner).status()).isEqualTo(403);
        assertThat(send(delete(BASE + "/admin/contests/" + empty), admin).status()).isEqualTo(200);
        assertThat(send(get(BASE + "/contests/" + empty), null).status()).isEqualTo(404);

        long full = openContest("참가작 있음");
        assertThat(enter(titled(owner), full, owner).status()).isEqualTo(200);
        assertThat(send(delete(BASE + "/admin/contests/" + full), admin).status()).isEqualTo(400);
    }

    @Test
    void 레시피를_지우면_참가도_지워져요() throws Exception {
        long contest = openContest("지우기");
        long a = titled(owner);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(send(delete(BASE + "/recipes/" + a), owner).status()).isEqualTo(200);
        assertThat(summary(contest).path("entryCount").asLong()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from community.contest_entries where contest_id = ?",
                Long.class, contest)).isZero();
    }

    @Test
    void 동시에_두_레시피를_내도_하나만_들어가요() throws Exception {
        long contest = openContest("동시에");
        long a = titled(owner);
        long b = titled(owner);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> jobs = List.of(() -> enter(a, contest, owner).status(),
                    () -> enter(b, contest, owner).status());
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(jobs)) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from community.contest_entries where contest_id = ?",
                Long.class, contest)).isEqualTo(1);
    }

    // ------------------------------------------------------------ 5. 투표 (V79)

    private Reply vote(long contestId, long recipeId, User user) throws Exception {
        return sendJson(put(BASE + "/contests/" + contestId + "/vote"),
                json.writeValueAsString(Map.of("recipeId", recipeId)), user);
    }

    private Reply closeVote(long contestId) throws Exception {
        return send(post(BASE + "/admin/contests/" + contestId + "/close-vote"), admin);
    }

    private JsonNode adminContest(long id) throws Exception {
        for (JsonNode card : send(get(BASE + "/admin/contests"), admin).data()) {
            if (card.path("id").asLong() == id) {
                return card;
            }
        }
        throw new AssertionError(id);
    }

    private JsonNode adminEntries(long contestId) throws Exception {
        Reply reply = send(get(BASE + "/admin/contests/" + contestId + "/entries"), admin);
        assertThat(reply.status()).as(reply.text()).isEqualTo(200);
        return reply.data();
    }

    @Test
    void 뽑는_방식과_투표_시각_규칙() throws Exception {
        Instant now = Instant.now();
        Map<String, Object> form = contestForm("방식", now, now.plus(Duration.ofDays(1)));
        form.remove("voteEndsAt");
        Reply noVote = createContest(form, admin);
        assertThat(noVote.status()).isEqualTo(400);
        assertThat(noVote.text()).contains("voteEndsAt");
        form.put("voteEndsAt", now.plus(Duration.ofHours(12)).toString());
        assertThat(createContest(form, admin).text()).as("투표는 마감 뒤에 끝나요").contains("voteEndsAt");
        form.put("judging", "MIXED");
        form.put("voteEndsAt", now.plus(Duration.ofDays(2)).toString());
        long contest = createContest(form, admin).data().path("id").asLong();
        assertThat(jdbc.queryForObject("select judging from community.contests where id = ?", String.class, contest))
                .isEqualTo("USER");
        assertThat(close(contest).status()).isEqualTo(200);
        assertThat(contest(contest, null).path("status").asString()).isEqualTo("VOTING");
        assertThat(summary(contest).path("status").asString()).isEqualTo("VOTING");
        JsonNode c = contest(contest, null);
        Map<String, Object> edit = contestForm("방식 고치기", Instant.parse(c.path("startsAt").asString()),
                Instant.parse(c.path("endsAt").asString()));
        edit.remove("voteEndsAt");
        Reply changed = sendJson(put(BASE + "/admin/contests/" + contest), json.writeValueAsString(edit), admin);
        assertThat(changed.status()).isEqualTo(400);
        assertThat(changed.text()).contains("voteEndsAt");
        edit.put("voteEndsAt", now.plus(Duration.ofDays(3)).toString());
        assertThat(sendJson(put(BASE + "/admin/contests/" + contest), json.writeValueAsString(edit), admin).status())
                .as("투표 끝 시각은 늘릴 수 있어요").isEqualTo(200);
        edit.put("voteEndsAt", now.minusSeconds(10).toString());
        assertThat(sendJson(put(BASE + "/admin/contests/" + contest), json.writeValueAsString(edit), admin).status())
                .isEqualTo(400);
        assertThat(closeVote(contest).status()).isEqualTo(200);
        edit.put("voteEndsAt", now.plus(Duration.ofDays(4)).toString());
        assertThat(sendJson(put(BASE + "/admin/contests/" + contest), json.writeValueAsString(edit), admin).status())
                .isEqualTo(400);
    }

    @Test
    void 투표는_투표_중에만_하고_덮어써요() throws Exception {
        long contest = openContest("투표");
        long a = titled(owner);
        long b = titled(other);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(enter(b, contest, other).status()).isEqualTo(200);

        assertThat(vote(contest, a, other).status()).isEqualTo(409);
        assertThat(close(contest).status()).isEqualTo(200);

        User voter = member();
        assertThat(vote(contest, a, null).status()).isEqualTo(401);
        assertThat(vote(contest, titled(owner), other).status()).as("참가작이 아니에요").isEqualTo(400);
        assertThat(vote(contest, a, other).status()).isEqualTo(200);
        Reply own = vote(contest, b, other);
        assertThat(own.status()).isEqualTo(400);
        assertThat(own.text()).contains("내 작품에는 투표할 수 없어요");
        assertThat(contest(contest, other).path("myVote").asLong()).isEqualTo(a);
        assertThat(vote(contest, a, voter).status()).isEqualTo(200);
        assertThat(contest(contest, voter).path("myVote").asLong()).isEqualTo(a);
        assertThat(vote(contest, b, voter).status()).as("다시 하면 덮어써요").isEqualTo(200);
        assertThat(contest(contest, voter).path("myVote").asLong()).isEqualTo(b);
        assertThat(contest(contest, null).path("myVote").isNull()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from community.contest_votes where contest_id = ?",
                Long.class, contest)).isEqualTo(2);

        assertThat(award(contest, a, "대상", 1).status()).as("투표 중에는 상을 못 붙여요").isEqualTo(409);
        assertThat(announce(contest).status()).isEqualTo(409);
        assertThat(closeVote(contest).status()).isEqualTo(200);
        assertThat(closeVote(contest).status()).isEqualTo(409);
        assertThat(contest(contest, null).path("status").asString()).isEqualTo("JUDGING");
        assertThat(vote(contest, a, other).status()).as("투표가 끝났어요").isEqualTo(409);

        // 두 작품에 한 표씩 있어요.
        JsonNode entries = adminEntries(contest);
        assertThat(entries.get(0).path("wins").asLong()).isEqualTo(1);
        assertThat(entries.get(1).path("wins").asLong()).isEqualTo(1);

        assertThat(award(contest, a, "유저 1등", 1).status()).isEqualTo(200);
        assertThat(announce(contest).status()).isEqualTo(200);
        JsonNode d = contest(contest, null);
        assertThat(d.path("winners").get(0).path("wins").asLong()).isEqualTo(1);
    }

    @Test
    void 숨긴_설계도에는_상을_못_주고_빼기는_돼요() throws Exception {
        long contest = openContest("숨김 상");
        assertThat(adminContest(contest).path("deletable").asBoolean()).isTrue();
        long a = titled(owner);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(close(contest).status()).isEqualTo(200);
        assertThat(closeVote(contest).status()).isEqualTo(200);
        assertThat(award(contest, a, "대상", 1).status()).isEqualTo(200);

        assertThat(send(put(BASE + "/admin/recipes/" + a + "/hidden"), admin).status()).isEqualTo(200);
        JsonNode card = adminContest(contest);
        assertThat(card.path("deletable").asBoolean()).isFalse();
        assertThat(card.path("awardCount").asLong()).isZero();
        assertThat(announce(contest).status()).isEqualTo(400);
        assertThat(award(contest, a, "우수상", 2).status()).as("숨긴 뒤에는 새로 못 붙여요").isEqualTo(400);
        assertThat(send(delete(BASE + "/admin/contests/" + contest + "/entries/" + a + "/award"), admin).status())
                .as("숨기기 전에 붙인 상은 뺄 수 있어요").isEqualTo(200);
        assertThat(adminEntries(contest).get(0).path("award").isNull()).isTrue();
    }

    @Test
    void 숨긴_작품은_목록과_집계에서_빠져요() throws Exception {
        long contest = openContest("투표 숨김");
        long a = titled(owner);
        long b = titled(other);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(enter(b, contest, other).status()).isEqualTo(200);
        assertThat(close(contest).status()).isEqualTo(200);
        User voter = member();
        assertThat(vote(contest, a, voter).status()).isEqualTo(200);
        assertThat(contest(contest, voter).path("myVoteTitle").asString()).isEqualTo("콘테스트 ct-" + a);
        assertThat(vote(contest, a, other).status()).isEqualTo(200);
        assertThat(vote(contest, b, admin).status()).isEqualTo(200);

        assertThat(send(put(BASE + "/admin/recipes/" + a + "/hidden"), admin).status()).isEqualTo(200);
        assertThat(entryIds(contest, null)).containsExactly(b);
        JsonNode mine = contest(contest, voter);
        assertThat(mine.path("myVote").asLong()).isEqualTo(a);
        assertThat(mine.path("myVoteTitle").isNull()).isTrue();
        assertThat(vote(contest, a, voter).status()).as("숨긴 작품에는 투표 못 해요").isEqualTo(400);

        JsonNode entries = adminEntries(contest);
        assertThat(entries.get(0).path("recipeId").asLong()).isEqualTo(b);
        assertThat(entries.get(0).path("wins").asLong()).isEqualTo(1);
        assertThat(entries.get(1).path("recipeId").asLong()).isEqualTo(a);
        assertThat(entries.get(1).path("wins").asLong()).isZero();
        for (JsonNode c : send(get(BASE + "/admin/contests"), admin).data()) {
            if (c.path("id").asLong() == contest) {
                assertThat(c.path("voteCount").asLong()).as("숨긴 작품의 표는 합계에서도 빠져요").isOne();
            }
        }
    }

    @Test
    void 참가작이_500개를_넘어도_표가_많은_작품이_맨_위에_있어요() throws Exception {
        long contest = openContest("많은 참가작");
        long a = titled(owner);
        assertThat(enter(a, contest, owner).status()).isEqualTo(200);
        assertThat(close(contest).status()).isEqualTo(200);
        assertThat(vote(contest, a, member()).status()).isEqualTo(200);
        String mail = "many-" + contest + "-";
        try {
            // 나중에 낸 500명. 먼저 낸 a 는 낸 순서로는 501번째예요
            jdbc.update("insert into users (email, name, nickname) select ? || n || '@x.com', '많은' || n, '많은' || n "
                    + "from generate_series(1, 500) n", mail);
            jdbc.update("insert into community.community_profiles (user_id, nickname) "
                    + "select id, 'm' || id from users where email like ? || '%'", mail);
            jdbc.update("insert into community.recipes (author_id, title, site_url, tools, models) "
                    + "select id, '많은 작품', 'https://example.com', '{Cursor}', '{Claude}' from users where email like ? || '%'",
                    mail);
            jdbc.update("insert into community.contest_entries (contest_id, recipe_id, author_id, created_at) "
                    + "select ?, r.id, r.author_id, now() + interval '1 minute' from community.recipes r "
                    + "join users u on u.id = r.author_id where u.email like ? || '%'", contest, mail);
            JsonNode entries = adminEntries(contest);
            assertThat(entries.size()).isEqualTo(500);
            assertThat(entries.get(0).path("recipeId").asLong()).isEqualTo(a);
            assertThat(entries.get(0).path("wins").asLong()).isEqualTo(1);
        } finally {
            jdbc.update("delete from community.recipes where author_id in (select id from users where email like ? || '%')", mail);
            jdbc.update("delete from users where email like ? || '%'", mail);
        }
    }

    @Test
    void 옛_회차는_발표를_취소하거나_제목을_고쳐도_방식이_남아요() throws Exception {
        for (boolean announced : List.of(true, false)) {
            long id = jdbc.queryForObject("""
                    insert into community.contests(title, starts_at, ends_at, announced_at, judging)
                    values ('옛 회차', now() - interval '1 hour',
                            case when ? then now() - interval '1 minute' else now() + interval '1 day' end,
                            case when ? then now() end, 'ADMIN') returning id
                    """, Long.class, announced, announced);
            JsonNode c = contest(id, null);
            assertThat(summary(id).path("status").asString()).isEqualTo(announced ? "ANNOUNCED" : "OPEN");
            assertThat(c.path("voteEndsAt").isNull()).isTrue();
            var edit = contestForm("옛 제목 고치기", Instant.parse(c.path("startsAt").asString()),
                    Instant.parse(c.path("endsAt").asString()));
            String path = BASE + "/admin/contests/" + id;
            Reply bad = sendJson(put(path), json.writeValueAsString(edit), admin);
            assertThat(bad.status()).isEqualTo(400);
            assertThat(bad.text()).contains("voteEndsAt", "운영자가 고르는 옛 콘테스트에는 투표 기간을 넣을 수 없어요");
            edit.remove("voteEndsAt");
            assertThat(sendJson(put(path), json.writeValueAsString(edit), admin).status()).isEqualTo(200);
            assertThat(contest(id, null).path("title").asString()).isEqualTo("옛 제목 고치기");
            if (announced) {
                assertThat(send(delete(path + "/announce"), admin).status()).isEqualTo(200);
                assertThat(contest(id, null).path("status").asString()).isEqualTo("JUDGING");
            }
            assertThat(jdbc.queryForObject("select judging from community.contests where id = ?", String.class, id))
                    .isEqualTo("ADMIN");
        }
    }

    @Test
    void 한_작품도_투표하고_거절된_요청은_세지_않아요() throws Exception {
        long id = openContest("한 작품");
        long a = titled(owner);
        assertThat(enter(a, id, owner).status()).isEqualTo(200);
        assertThat(close(id).status()).isEqualTo(200);
        Reply missing = send(put(BASE + "/contests/" + id + "/vote"), other);
        assertThat(missing.status()).isEqualTo(400);
        assertThat(missing.text()).contains("투표할 작품을 골라 주세요");
        Reply empty = sendJson(put(BASE + "/contests/" + id + "/vote"), "{}", other);
        assertThat(empty.status()).isEqualTo(400);
        assertThat(empty.text()).contains("투표할 작품을 골라 주세요");
        assertThat(vote(id, -1, other).status()).isEqualTo(400);
        assertThat(vote(id, a, owner).status()).isEqualTo(400);
        for (int i = 0; i < 30; i++) {
            assertThat(vote(id, a, other).status()).isEqualTo(200);
        }
        assertThat(vote(id, a, other).status()).isEqualTo(429);
        assertThat(adminEntries(id).get(0).path("wins").asLong()).isEqualTo(1);
        assertThat(send(get(BASE + "/contests/" + id + "/worldcup"), null).status()).isEqualTo(404);
        assertThat(sendJson(put(BASE + "/admin/contests/" + id + "/entries/" + a + "/score"), "{}", admin)
                .status()).isEqualTo(404);
    }

    @Test
    void 투표_끝내기가_먼저_잠그면_기다린_표는_저장되지_않아요() throws Exception {
        long id = openContest("잠금");
        long a = titled(owner);
        assertThat(enter(a, id, owner).status()).isEqualTo(200);
        assertThat(close(id).status()).isEqualTo(200);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Reply> waiting = tx.execute(status -> {
                service.closeVote(admin.id(), id);
                Future<Reply> pending = pool.submit(() -> vote(id, a, other));
                long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (!jdbc.queryForObject("""
                        select exists (select 1 from pg_stat_activity
                            where pg_backend_pid() = any(pg_blocking_pids(pid)))
                        """, Boolean.class)) {
                    assertThat(pending.isDone()).isFalse();
                    assertThat(System.nanoTime()).isLessThan(deadline);
                    LockSupport.parkNanos(10_000_000);
                }
                return pending;
            });
            assertThat(waiting.get().status()).isEqualTo(409);
            assertThat(adminEntries(id).get(0).path("wins").asLong()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    private List<Long> twoPages(long id, User user) throws Exception {
        List<Long> ids = entryIds(id, user);
        assertThat(ids).hasSize(24);
        Reply next = send(get(BASE + "/contests/" + id + "/entries?page=1"), user);
        assertThat(next.status()).isEqualTo(200);
        next.data().path("items").forEach(item -> ids.add(item.path("id").asLong()));
        return ids;
    }

    @Test
    void 투표할_때만_사람마다_섞고_두_쪽에_모두_나와요() throws Exception {
        long id = openContest("순서");
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            User user = member();
            long a = titled(user);
            assertThat(enter(a, id, user).status()).isEqualTo(200);
            expected.add(0, a);
        }
        assertThat(twoPages(id, owner)).isEqualTo(expected);
        assertThat(close(id).status()).isEqualTo(200);
        List<Long> mine = twoPages(id, owner);
        assertThat(mine).containsExactlyInAnyOrderElementsOf(expected).isEqualTo(twoPages(id, owner));
        assertThat(twoPages(id, other)).isNotEqualTo(mine);
        assertThat(twoPages(id, null)).containsExactlyInAnyOrderElementsOf(expected).isNotEqualTo(mine);
        assertThat(closeVote(id).status()).isEqualTo(200);
        assertThat(twoPages(id, null)).isEqualTo(expected);
    }

    private Reply changeSite(long a, String site) throws Exception {
        return sendJson(put(BASE + "/recipes/" + a), json.writeValueAsString(recipeForm("주소 고치기", site)), owner);
    }

    @Test
    void 주소가_없으면_새로_못_내지만_이미_냈으면_고쳐요() throws Exception {
        long id = openContest("주소");
        long a = recipe(owner, "저장소만", null);
        Reply bad = enter(a, id, owner);
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.text()).contains("투표하는 사람이 직접 해 볼 수 있게 사이트 주소를 넣어 주세요");
        assertThat(entryIds(id, null)).isEmpty();
        jdbc.update("insert into community.contest_entries(contest_id, recipe_id, author_id) values (?, ?, ?)",
                id, a, owner.id());
        assertThat(enter(a, id, owner).status()).isEqualTo(200);
        assertThat(changeSite(a, null).status()).isEqualTo(200);
        assertThat(changeSite(a, "https://example.org").status()).isEqualTo(200);
        assertThat(withdraw(a, owner).status()).isEqualTo(200);
        assertThat(changeSite(a, null).status()).isEqualTo(200);
    }

    @Test
    void 참가한_뒤에는_발표까지_주소를_지울_수_없어요() throws Exception {
        long id = openContest("주소 유지");
        long a = titled(owner);
        assertThat(enter(a, id, owner).status()).isEqualTo(200);
        assertThat(changeSite(a, "https://example.org").status()).isEqualTo(200);
        for (String phase : List.of("OPEN", "VOTING", "JUDGING")) {
            if (phase.equals("VOTING")) {
                assertThat(close(id).status()).isEqualTo(200);
            } else if (phase.equals("JUDGING")) {
                assertThat(closeVote(id).status()).isEqualTo(200);
            }
            assertThat(contest(id, null).path("status").asString()).isEqualTo(phase);
            for (String site : new String[] {null, "", "   "}) {
                Reply bad = changeSite(a, site);
                assertThat(bad.status()).isEqualTo(400);
                assertThat(bad.body().path("error").path("fields").toString())
                        .contains("siteUrl", "마감 전이면 콘테스트에서 먼저 빼 주세요");
            }
        }
        assertThat(award(id, a, "대상", 1).status()).isEqualTo(200);
        assertThat(announce(id).status()).isEqualTo(200);
        assertThat(changeSite(a, null).status()).isEqualTo(200);
    }

    @Test
    void 내기와_주소_지우기는_하나만_성공해요() throws Exception {
        long id = openContest("동시에");
        long a = titled(owner);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var start = new CyclicBarrier(2);
            Future<Reply> entry = pool.submit(() -> {
                start.await();
                return enter(a, id, owner);
            });
            Future<Reply> edit = pool.submit(() -> {
                start.await();
                return changeSite(a, null);
            });
            assertThat(List.of(entry.get().status(), edit.get().status())).containsExactlyInAnyOrder(200, 400);
            assertThat(entryIds(id, null).contains(a)).isEqualTo(!detail(a, owner).path("siteUrl").isNull());
        } finally {
            pool.shutdownNow();
        }
    }
}

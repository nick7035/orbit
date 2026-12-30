package com.orbit.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;
import com.orbit.market.contract.ContractService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 외주마켓 흐름을 실제 API 와 진짜 DB 로 끝까지 돌려요. 표를 구역으로 나눈 뒤에도 orbit 표(팀·할 일·알림)와
 * market 표를 한 트랜잭션에서 같이 쓰는 것이 그대로인지 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 * AI 서버는 부르지 않아요 (닫힌 포트를 가리켜요).
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.base-url=http://localhost:1",
        "orbit.market.escrow=true", "orbit.market.fee-pct=10", "orbit.market.deposit-expire-hours=72",
        "orbit.market.cancel-auto-hours=24", "orbit.market.withdraw-min=10000",
        "orbit.market.admin-emails=" + MarketFlowDbTest.ADMIN_EMAIL + ", other-admin@x.com"
})
class MarketFlowDbTest {

    static final String ADMIN_EMAIL = "market-admin@x.com";
    private static final int PRICE = 1_000_000;

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired ContractService contractService;
    @Autowired com.orbit.market.contract.LateWatch lateWatch;
    @Autowired com.orbit.market.request.RequestService requestService;

    private final JsonMapper json = JsonMapper.builder().build();

    private Person client;
    private Person leader;
    private Person member;
    private Person solo;

    private record Person(long id, String email, String token) {
    }

    private record Contract(long id, String orderId) {
    }

    @BeforeEach
    void setUp() {
        client = user("의뢰인");
        leader = user("작업팀장");
        member = user("작업팀원");
        solo = user("혼자작업");
    }

    /** 안전결제 설정은 서버가 켜질 때 정해져요. 직접 송금을 시험한 뒤에는 되돌려요 */
    @AfterEach
    void restoreEscrow() {
        ReflectionTestUtils.setField(contractService, "escrow", true);
    }

    /**
     * 외주 기록은 회원을 지워도 같이 지워지지 않아요. 남겨 두면 회원 표를 비우는 다른 DB 테스트가 실패해서
     * 만든 외주를 지워요 (단계·납품·후기·분배는 외주와 같이 지워져요)
     */
    @AfterEach
    void deleteContracts() {
        String mine = "(select id from market.contracts where client_id = ?)";
        jdbc.update("delete from market.settlements where contract_id in " + mine, client.id());
        jdbc.update("delete from market.payments where contract_id in " + mine, client.id());
        jdbc.update("delete from market.contracts where client_id = ?", client.id());
    }

    private void useDirectPay() {
        ReflectionTestUtils.setField(contractService, "escrow", false);
    }

    // ── 조회수 ───────────────────────────────────────────

    @Test
    void 서비스_조회수는_하루에_한_번만_세고_인기_점수에_들어가요() throws Exception {
        long service = ok(json(post("/api/market/services"), Map.of(
                "profileId", personalProfile(solo), "title", "조회수 서비스", "category", "DEV_WEB",
                "packages", List.of(Map.of("tier", "BASIC", "price", 200_000, "days", 7, "revisions", 1)))), solo)
                .path("id").asLong();
        String view = "/api/market/services/" + service + "/view";
        assertThat(status(post(view), client)).isEqualTo(404); // 아직 판매 전이라 남에게는 없는 글
        ok(json(patch("/api/market/services/" + service + "/status"), Map.of("status", "PUBLISHED")), solo);

        assertThat(ok(post(view), solo).asLong()).isZero(); // 내 서비스
        double before = popularity(service);
        assertThat(ok(post(view), client).asLong()).isEqualTo(1);
        assertThat(ok(post(view), client).asLong()).isEqualTo(1); // 새로고침
        assertThat(ok(post(view), leader).asLong()).isEqualTo(2);
        assertThat(guestView(view)).isEqualTo(3); // 로그인 안 한 사람도 세요
        assertThat(guestView(view)).isEqualTo(3);
        assertThat(ok(get("/api/market/services/" + service), client).path("viewCount").asLong()).isEqualTo(3);
        assertThat(popularity(service) - before).isBetween(1.3, 1.6); // 조회 3번 × 0.5 (신규 보너스가 조금씩 줄어요)

        // 아무리 많이 봐도 30점까지
        jdbc.update("""
                insert into market.service_views (service_id, viewed_on, viewer)
                select ?, (now() at time zone 'Asia/Seoul')::date, 'test:' || n from generate_series(1, 500) n
                """, service);
        assertThat(popularity(service) - before).isBetween(29.7, 30.1);
        // 30일이 지난 조회는 점수에서 빠져요
        jdbc.update("update market.service_views set viewed_on = viewed_on - 30 where service_id = ?", service);
        assertThat(popularity(service) - before).isBetween(-0.2, 0.1);
    }

    // ── 검색 · 튜토리얼 · 앱 자동 로그인 (12/28) ──────────────

    @Test
    void 전문가를_시작_금액으로_거를_수_있어요() throws Exception {
        long profile = personalProfile(solo);
        assertThat(findsProfile("", profile)).isTrue();
        assertThat(findsProfile("&minPrice=0", profile)).isFalse(); // 올린 서비스가 없으면 금액도 없어요
        publishService(profile);
        int price = ((Number) one("select min(k.price) from market.services s join market.service_packages k on k.service_id = s.id"
                + " where s.profile_id = ?", profile)).intValue();
        assertThat(findsProfile("&minPrice=" + price, profile)).isTrue();
        assertThat(findsProfile("&maxPrice=" + price, profile)).isTrue();
        assertThat(findsProfile("&minPrice=" + (price + 1), profile)).isFalse();
        assertThat(findsProfile("&maxPrice=" + (price - 1), profile)).isFalse();
    }

    private boolean findsProfile(String filter, long profile) throws Exception {
        for (JsonNode p : ok(get("/api/market/profiles?sort=latest&size=60" + filter), client)) {
            if (p.path("id").asLong() == profile) {
                return true;
            }
        }
        return false;
    }

    @Test
    void 많이_찾은_말을_다섯_개까지_보여_주고_한_사람은_하루에_한_번만_세요() throws Exception {
        jdbc.update("delete from market.market_search_terms");
        String tag = UUID.randomUUID().toString().substring(0, 4).replaceAll("[0-9]", "z");
        String first = "가" + tag;
        String second = "나" + tag;
        for (Person who : List.of(client, leader, member)) {
            search(first, who);
        }
        search(second, client);
        search("  " + second.toUpperCase() + " ", leader);
        for (int i = 0; i < 5; i++) {
            search("다" + tag, client); // 혼자 여러 번 찾은 말
        }
        assertThat(popularTerms()).containsExactly(first, second);

        String joined = "라" + tag;
        String spaced = "라 " + tag;
        search(joined, client);
        search(spaced, client); // 띄어쓰기만 바꿔도 한 사람은 한 번이에요
        assertThat(popularTerms()).doesNotContain(joined, spaced);
        search(joined, leader);
        search(spaced, member);
        assertThat(popularTerms()).containsExactly(first, joined, second); // 합쳐서 세고 하나만 보여요

        for (int i = 0; i < 6; i++) {
            jdbc.update("insert into market.market_search_terms (searched_on, term, hits) values ((now() at time zone 'Asia/Seoul')::date, ?, 10)", "많은말" + i);
        }
        assertThat(popularTerms()).hasSize(5).doesNotContain(first);
        jdbc.update("update market.market_search_terms set searched_on = searched_on - 7");
        assertThat(popularTerms()).isEmpty(); // 최근 7일만
    }

    private void search(String q, Person who) throws Exception {
        ok(json(post("/api/market/search-terms"), Map.of("q", q)), who);
    }

    private List<String> popularTerms() throws Exception {
        List<String> terms = new java.util.ArrayList<>();
        ok(get("/api/market/search-terms/popular"), client).forEach(t -> terms.add(t.path("term").asString()));
        return terms;
    }

    @Test
    void 많이_찾은_말은_어제_순위와_견줘_올랐는지_내렸는지_알려_줘요() throws Exception {
        jdbc.update("delete from market.market_search_terms");
        hits("로고", 0, 9);
        assertThat(moves()).containsExactly("로고 SAME"); // 어제 기록이 없으면 견주지 않아요

        jdbc.update("delete from market.market_search_terms");
        hits("로고", 1, 9);
        hits("앱 개발", 1, 6);
        hits("영상", 1, 3);
        assertThat(moves()).containsExactly("로고 SAME", "앱 개발 SAME", "영상 SAME");

        hits("앱개발", 0, 5); // 띄어쓰기가 달라도 같은 말로 견줘요
        hits("명함", 0, 4);
        assertThat(moves()).containsExactly("앱 개발 UP", "로고 DOWN", "명함 UP", "영상 DOWN");
    }

    private void hits(String term, int daysAgo, int hits) {
        jdbc.update("insert into market.market_search_terms (searched_on, term, hits) values ((now() at time zone 'Asia/Seoul')::date - ?, ?, ?)", daysAgo, term, hits);
    }

    private List<String> moves() throws Exception {
        List<String> out = new java.util.ArrayList<>();
        ok(get("/api/market/search-terms/popular"), client).forEach(t -> out.add(t.path("term").asString() + " " + t.path("move").asString()));
        return out;
    }

    @Test
    void 튜토리얼은_한_번_답하면_그_계정에_다시_묻지_않아요() throws Exception {
        assertThat(ok(get("/api/market/tour"), client).path("ask").asBoolean()).isTrue();
        ok(json(post("/api/market/tour/answer"), Map.of("skipped", true)), client);
        ok(json(post("/api/market/tour/answer"), Map.of("skipped", false)), client); // 다시 보기로 또 봐도 괜찮아요
        assertThat(ok(get("/api/market/tour"), client).path("ask").asBoolean()).isFalse();
        assertThat(ok(get("/api/market/tour"), leader).path("ask").asBoolean()).isTrue();
    }

    @Test
    void 앱_로그인_코드는_한_번만_쓰이고_비밀번호가_바뀌거나_시간이_지나면_못_써요() throws Exception {
        String code = appCode();
        JsonNode login = exchange(code).path("data");
        assertThat(login.path("user").path("id").asLong()).isEqualTo(client.id());
        var web = tokens.verify(client.token()).orElseThrow();
        var app = tokens.verify(login.path("accessToken").asString()).orElseThrow();
        assertThat(app.userId()).isEqualTo(client.id());
        assertThat(app.expiresAt()).isEqualTo(web.expiresAt()); // 웹 로그인보다 오래가지 않아요
        assertThat(exchange(code).path("error").path("code").asString()).isEqualTo("APP_LOGIN_EXPIRED");
        assertThat(exchange("아무거나").path("error").path("code").asString()).isEqualTo("APP_LOGIN_EXPIRED");

        String late = appCode();
        assertThat(count("select count(*) from orbit.app_login_codes where code_hash = ?", late)).isZero(); // 원본은 저장하지 않아요
        jdbc.update("update orbit.app_login_codes set expires_at = now() - interval '1 second' where user_id = ?", client.id());
        assertThat(exchange(late).path("success").asBoolean()).isFalse();

        String old = appCode();
        jdbc.update("update orbit.users set token_version = token_version + 1 where id = ?", client.id());
        assertThat(exchange(old).path("success").asBoolean()).isFalse();
    }

    private String appCode() throws Exception {
        return ok(post("/api/auth/app-code"), client).path("code").asString();
    }

    private JsonNode exchange(String code) throws Exception {
        var res = MockMvcBuilders.webAppContextSetup(context).build()
                .perform(json(post("/api/auth/app-code/exchange"), Map.of("code", code))).andReturn().getResponse();
        return json.readTree(res.getContentAsByteArray());
    }

    @Test
    void 의뢰_조회수는_의뢰인을_빼고_하루에_한_번만_세요() throws Exception {
        long request = createRequest("조회수 의뢰");
        String view = "/api/market/requests/" + request + "/view";
        assertThat(ok(post(view), client).asLong()).isZero();
        assertThat(ok(post(view), solo).asLong()).isEqualTo(1);
        assertThat(ok(post(view), solo).asLong()).isEqualTo(1);
        assertThat(ok(post(view), leader).asLong()).isEqualTo(2);
        assertThat(ok(get("/api/market/requests/" + request), solo).path("summary").path("viewCount").asLong()).isEqualTo(2);
        // 조회 기록이 있어도 의뢰를 지울 수 있어요
        ok(delete("/api/market/requests/" + request), client);
        assertThat(status(post(view), solo)).isEqualTo(404);
    }

    /** 내 외주 목록에서 그 외주 한 줄 */
    private JsonNode listed(long contractId, Person who) throws Exception {
        for (JsonNode c : ok(get("/api/market/contracts"), who)) {
            if (c.path("id").asLong() == contractId) {
                return c;
            }
        }
        throw new AssertionError("내 외주 목록에 " + contractId + " 이 없어요");
    }

    private double popularity(long service) throws Exception {
        for (JsonNode s : ok(get("/api/market/services?sort=popular"), client)) {
            if (s.path("id").asLong() == service) {
                return s.path("popularity").asDouble();
            }
        }
        throw new AssertionError("서비스 목록에 " + service + " 이 없어요");
    }

    private long guestView(String view) throws Exception {
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(post(view)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data").asLong();
    }

    // ── 찜 · 새 의뢰 알림 ────────────────────────────────

    @Test
    void 전문가와_서비스와_의뢰를_찜하고_볼_수_없게_되면_목록에서_숨겨요() throws Exception {
        long profile = personalProfile(solo);
        long service = ok(json(post("/api/market/services"), Map.of(
                "profileId", profile, "title", "찜할 서비스", "category", "DEV_WEB",
                "packages", List.of(Map.of("tier", "BASIC", "price", 200_000, "days", 7, "revisions", 1)))), solo)
                .path("id").asLong();
        String fav = "/api/market/favorites";
        assertThat(status(put(fav + "/services/" + service), client)).isEqualTo(404); // 아직 판매 전
        ok(json(patch("/api/market/services/" + service + "/status"), Map.of("status", "PUBLISHED")), solo);
        long request = createRequest("찜할 의뢰");

        ok(put(fav + "/profiles/" + profile), leader);
        ok(put(fav + "/profiles/" + profile), leader); // 두 번 눌러도 하나
        ok(put(fav + "/services/" + service), leader);
        ok(put(fav + "/requests/" + request), leader);
        assertThat(status(put(fav + "/profiles/999999999"), leader)).isEqualTo(404);
        assertThat(status(put(fav + "/requests/999999999"), leader)).isEqualTo(404);

        JsonNode ids = ok(get(fav + "/ids"), leader);
        assertThat(ids.path("profiles").size()).isEqualTo(1);
        assertThat(ids.path("services").get(0).asLong()).isEqualTo(service);
        JsonNode all = ok(get(fav), leader);
        assertThat(all.path("profiles").get(0).path("id").asLong()).isEqualTo(profile);
        assertThat(all.path("services").get(0).path("title").asString()).isEqualTo("찜할 서비스");
        assertThat(all.path("requests").get(0).path("title").asString()).isEqualTo("찜할 의뢰");
        assertThat(ok(get(fav), member).path("profiles").size()).isZero(); // 남의 찜은 안 보여요

        // 비공개 · 판매 멈춤 · 마감이면 숨기고, 다시 열면 다시 보여요
        jdbc.update("update market.market_profiles set is_public = false where id = ?", profile);
        ok(json(patch("/api/market/services/" + service + "/status"), Map.of("status", "PAUSED")), solo);
        ok(post("/api/market/requests/" + request + "/close"), client);
        all = ok(get(fav), leader);
        assertThat(all.path("profiles").size() + all.path("services").size() + all.path("requests").size()).isZero();
        ok(json(patch("/api/market/services/" + service + "/status"), Map.of("status", "PUBLISHED")), solo);
        assertThat(ok(get(fav), leader).path("services").size()).isEqualTo(1);

        // 내 서비스 지우기: 주인만 되고, 지우면 어디에도 안 보이고 다시 켤 수 없어요
        String mineUrl = "/api/market/services/" + service;
        assertThat(status(delete(mineUrl), leader)).isIn(403, 404);
        ok(delete(mineUrl), solo);
        assertThat(ok(get(fav), leader).path("services").size()).isZero();
        assertThat(ok(get("/api/market/services/mine"), solo).toString()).doesNotContain("찜할 서비스");
        assertThat(status(get(mineUrl), solo)).isEqualTo(404);
        assertThat(status(json(patch(mineUrl + "/status"), Map.of("status", "PUBLISHED")), solo)).isEqualTo(404);
        assertThat(status(delete(mineUrl), solo)).isEqualTo(404);

        ok(delete(fav + "/services/" + service), leader);
        assertThat(ok(get(fav + "/ids"), leader).path("services").size()).isZero();
        ok(delete("/api/market/requests/" + request), client); // 찜한 의뢰도 지울 수 있어요
        assertThat(ok(get(fav + "/ids"), leader).path("requests").size()).isZero();
    }

    @Test
    void 질문에_답한_것을_의뢰와_같이_저장하고_로그인_없이도_목록을_봐요() throws Exception {
        String title = "답한 의뢰 " + client.id();
        Map<String, Object> form = new java.util.HashMap<>(Map.of("category", "DEV_WEB", "title", title, "description", "홈페이지",
                "budgetType", "QUOTE", "skills", List.of("React", "react", " "),
                "brief", List.of(Map.of("key", "screens", "label", "화면 수", "value", "4~10개"),
                        Map.of("key", "tech", "label", "꼭 쓸 기술", "value", " "))));
        JsonNode made = ok(json(post("/api/market/requests"), form), client).path("summary");
        long id = made.path("id").asLong();
        assertThat(made.path("brief").size()).isEqualTo(1); // 빈 답은 빼요
        assertThat(made.path("brief").get(0).path("value").asString()).isEqualTo("4~10개");
        assertThat(made.path("skills").get(0).asString()).isEqualTo("React");

        // 예전 화면처럼 안 보내면 그대로, 빈 목록을 보내면 비워요
        form.remove("brief");
        form.remove("skills");
        assertThat(ok(json(put("/api/market/requests/" + id), form), client).path("summary").path("brief").size()).isEqualTo(1);
        form.put("brief", List.of(Map.of("key", "나쁜 이름", "label", "x", "value", "y")));
        assertThat(status(json(put("/api/market/requests/" + id), form), client)).isEqualTo(400);

        // 로그인하지 않아도 목록과 금액 참고값은 보여요. 의뢰인 이름은 빼고, 상세는 로그인해야 해요
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();
        String list = mvc.perform(get("/api/market/requests").param("q", title)).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        JsonNode row = json.readTree(list).path("data").get(0);
        assertThat(row.path("id").asLong()).isEqualTo(id);
        assertThat(row.path("clientName").isNull()).isTrue();
        assertThat(mvc.perform(get("/api/market/requests/budget-hint")).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mvc.perform(get("/api/market/requests/" + id)).andReturn().getResponse().getStatus()).isEqualTo(401);

        // 친한 전문가에게만 보내는 의뢰는 로그인하지 않은 목록에 안 나와요
        jdbc.update("update market.client_requests set scope = 'INVITED_ONLY' where id = ?", id);
        String none = mvc.perform(get("/api/market/requests/count").param("q", title)).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(none).path("data").asLong()).isZero();
    }

    @Test
    void 서비스_전문가_일거리는_분야_이름으로도_찾아져요() throws Exception {
        long web = publishService(personalProfile(solo));
        jdbc.update("update market.services set title = '가게 소개', description = '', category = 'DEV_WEB' where id = ?", web);
        for (String word : List.of("웹사이트", "웹사이트제작")) {
            assertThat(ids("services", word)).contains(web);
            assertThat(ok(get("/api/market/services/count").param("q", word), client).asLong()).isPositive();
        }
        assertThat(ids("services", "마케팅")).doesNotContain(web);
        assertThat(ids("services", "%")).doesNotContain(web);

        // 전문가: 프로필에 고른 분야, 또는 파는 서비스의 분야
        long byProfile = personalProfile(leader);
        jdbc.update("update market.market_profiles set headline = '안녕하세요', categories = '{DEV_WEB}' where id = ?", byProfile);
        long byService = personalProfile(solo);
        jdbc.update("update market.market_profiles set headline = '안녕하세요', categories = '{}' where id = ?", byService);
        assertThat(ids("profiles", "웹사이트")).contains(byProfile, byService);
        assertThat(ok(get("/api/market/profiles/count").param("q", "웹사이트"), client).asLong()).isGreaterThanOrEqualTo(2);
        assertThat(ids("profiles", "마케팅")).doesNotContain(byProfile, byService);
        assertThat(ids("profiles", "%")).doesNotContain(byProfile, byService);

        long request = createRequest("가게 소개");
        assertThat(ids("requests", "웹사이트")).contains(request);
        assertThat(ok(get("/api/market/requests/count").param("q", "웹사이트"), client).asLong()).isPositive();
        assertThat(ids("requests", "마케팅")).doesNotContain(request);
        assertThat(ids("requests", "%")).doesNotContain(request);
    }

    private List<Long> ids(String what, String q) throws Exception {
        List<Long> ids = new java.util.ArrayList<>();
        ok(get("/api/market/" + what).param("q", q).param("size", "60"), client).forEach(s -> ids.add(s.path("id").asLong()));
        return ids;
    }

    @Test
    void 쉬는_동안에는_프로필과_서비스가_찾기에서_빠지고_링크로는_볼_수_있어요() throws Exception {
        String word = "쉬기시험" + solo.id();
        long profile = ok(json(put("/api/market/profiles/me"), Map.of("headline", word, "categories", List.of("DEV_WEB"),
                "isPublic", true, "available", true)), solo).path("id").asLong();
        long service = publishService(profile);
        jdbc.update("update market.services set title = ? where id = ?", word, service);
        assertThat(ok(get("/api/market/profiles").param("q", word), client).size()).isEqualTo(1);
        assertThat(ok(get("/api/market/services").param("q", word), client).size()).isEqualTo(1);
        ok(put("/api/market/favorites/profiles/" + profile), client);

        ok(json(put("/api/market/profiles/me"), Map.of("headline", word, "categories", List.of("DEV_WEB"),
                "isPublic", true, "available", false)), solo);
        assertThat(ok(get("/api/market/profiles").param("q", word), client).size()).isZero();
        assertThat(ok(get("/api/market/profiles/count").param("q", word), client).asLong()).isZero();
        assertThat(ok(get("/api/market/services").param("q", word), client).size()).isZero();
        assertThat(ok(get("/api/market/services/count").param("q", word), client).asLong()).isZero();
        // 링크와 찜 목록으로는 볼 수 있지만 주문은 막혀요
        assertThat(ok(get("/api/market/profiles/" + profile), client).path("profile").path("available").asBoolean()).isFalse();
        JsonNode detail = ok(get("/api/market/services/" + service), client);
        assertThat(ok(get("/api/market/favorites"), client).path("profiles").size()).isEqualTo(1);
        long packageId = detail.path("packages").get(0).path("id").asLong();
        assertThat(status(json(post("/api/market/services/" + service + "/purchase"), Map.of("packageId", packageId)), client))
                .isGreaterThanOrEqualTo(400);
    }

    @Test
    void 새_의뢰는_그_분야의_일을_받는_전문가에게_한_번만_알려요() throws Exception {
        expert(solo, List.of("DEV_WEB"), true);
        expert(leader, List.of("DESIGN"), true);   // 다른 분야
        expert(member, List.of("DEV_WEB"), false); // 지금은 의뢰를 안 받아요
        expert(client, List.of("DEV_WEB"), true);  // 의뢰인 본인
        JsonNode setting = ok(get("/api/market/request-alerts"), solo);
        assertThat(setting.path("enabled").asBoolean()).isTrue();
        assertThat(setting.path("categories").get(0).asString()).isEqualTo("DEV_WEB");
        assertThat(ok(get("/api/market/request-alerts"), member).path("categories").size()).isZero();

        long first = alertRequest("첫 의뢰", "ALL");
        awaitAlerts(solo, first, 1);
        assertThat(alerts(leader, first) + alerts(member, first) + alerts(client, first)).isZero();
        editScope(first, "첫 의뢰", "ALL"); // 고쳐도 다시 알리지 않아요

        // 초대한 전문가만 → 공개로 바꾸면 그때 알려요. 초대받은 사람은 초대 알림만
        long invited = ok(json(post("/api/market/requests"), requestBody("초대 의뢰", "INVITED_ONLY",
                List.of(leader.email()))), client).path("summary").path("id").asLong();
        editScope(invited, "초대 의뢰", "ALL");
        awaitAlerts(solo, invited, 1);

        // 인증 전문가만 받는 의뢰는 인증 기록이 없으면 알리지 않고, 끄면 오지 않아요
        long verified = alertRequest("인증 의뢰", "VERIFIED_ONLY");
        ok(json(put("/api/market/request-alerts"), Map.of("enabled", false)), solo);
        assertThat(ok(get("/api/market/request-alerts"), solo).path("enabled").asBoolean()).isFalse();
        // 차례대로 보내서, 같은 의뢰의 알림이 팀장에게 왔으면 앞의 것까지 다 끝난 거예요
        expert(leader, List.of("DEV_WEB"), true);
        long off = alertRequest("끈 뒤 의뢰", "ALL");
        awaitAlerts(leader, off, 1);
        assertThat(alerts(solo, off)).isZero();
        assertThat(alerts(solo, verified)).isZero();
        assertThat(alerts(solo, first)).isEqualTo(1);
        assertThat(alerts(leader, invited)).isZero();

        ok(json(put("/api/market/request-alerts"), Map.of("enabled", true)), solo);
        awaitAlerts(solo, alertRequest("다시 켠 뒤 의뢰", "ALL"), 1);
    }

    @Test
    void 마켓_알림은_Orbit_알림과_따로_보이고_설정도_따로예요() throws Exception {
        expert(solo, List.of("DEV_WEB"), true);
        String settings = "/api/users/me/notification-settings";
        jdbc.update("insert into orbit.notifications (user_id, type, title) values (?, 'TASK', 'Orbit 할 일')", solo.id());
        long request = alertRequest("알림 나누기 의뢰", "ALL");
        awaitAlerts(solo, request, 1);

        JsonNode orbit = ok(get("/api/notifications?area=ORBIT"), solo).path("items");
        assertThat(orbit.size()).isEqualTo(1);
        assertThat(orbit.get(0).path("title").asString()).isEqualTo("Orbit 할 일");
        assertThat(ok(get("/api/notifications?area=MARKET&tab=REQUEST"), solo).path("items").size()).isEqualTo(1);
        assertThat(ok(get("/api/notifications?area=MARKET&tab=TASK"), solo).path("items").size()).isZero();
        assertThat(ok(get("/api/notifications/unread-count?area=MARKET"), solo).path("total").asLong()).isEqualTo(1);
        ok(post("/api/notifications/read-all?area=MARKET"), solo); // 마켓 것만 읽음
        assertThat(ok(get("/api/notifications/unread-count?area=MARKET"), solo).path("total").asLong()).isZero();
        assertThat(ok(get("/api/notifications/unread-count?area=ORBIT"), solo).path("total").asLong()).isEqualTo(1);

        // 마켓에서 새 의뢰를 끄고 방해 금지를 켜도 Orbit 설정은 그대로예요. 외주 진행은 끌 수 없어요
        ok(json(put(settings + "/market"), Map.of(
                "types", List.of(Map.of("type", "MARKET_REQUEST", "site", false), Map.of("type", "MARKET", "site", false),
                        Map.of("type", "TASK", "site", false)),
                "quietHours", Map.of("enabled", true, "start", "22:00", "end", "07:30", "days", List.of("MONDAY"),
                        "allowMention", false))), solo);
        JsonNode market = ok(get(settings + "/market"), solo);
        assertThat(market.path("quietHours").path("enabled").asBoolean()).isTrue();
        assertThat(market.path("quietHours").path("end").asString()).startsWith("07:30");
        assertThat(ok(get("/api/market/request-alerts"), solo).path("enabled").asBoolean()).isFalse();
        assertThat(count("select count(*) from orbit.notification_settings where user_id = ?", solo.id())).isEqualTo(1);
        JsonNode mine = ok(get(settings), solo);
        assertThat(mine.path("quietHours").path("enabled").asBoolean()).isFalse();
        assertThat(mine.path("types").get(0).path("site").asBoolean()).isTrue();
    }

    @Test
    void 분야를_고르지_않은_의뢰는_기타에_모여요() throws Exception {
        alertRequest("웹 의뢰", "ALL");
        Map<String, Object> body = new java.util.HashMap<>(requestBody("분야 없는 의뢰", "ALL", List.of()));
        body.put("category", "");
        long etc = ok(json(post("/api/market/requests"), body), client).path("summary").path("id").asLong();

        JsonNode found = ok(get("/api/market/requests?category=NONE&size=50"), solo);
        List<Long> ids = new java.util.ArrayList<>();
        found.forEach(r -> {
            ids.add(r.path("id").asLong());
            assertThat(r.path("category").isNull()).isTrue();
        });
        assertThat(ids).contains(etc);
        assertThat(ok(get("/api/market/requests/count?category=NONE"), solo).asLong()).isEqualTo(ids.size());
        ok(get("/api/market/requests/" + etc), solo);
    }

    private void expert(Person who, List<String> categories, boolean available) throws Exception {
        ok(json(put("/api/market/profiles/me"), Map.of("headline", "소개", "categories", categories, "skills", List.of(),
                "isPublic", true, "available", available)), who);
    }

    private Map<String, Object> requestBody(String title, String scope, List<String> emails) {
        return Map.of("category", "DEV_WEB", "title", title, "description", "새 의뢰 알림 시험이에요. 자세한 내용은 비밀이에요.",
                "deliverables", List.of("소스"), "budgetType", "QUOTE", "scope", scope, "inviteEmails", emails);
    }

    private long alertRequest(String title, String scope) throws Exception {
        return ok(json(post("/api/market/requests"), requestBody(title, scope, List.of())), client)
                .path("summary").path("id").asLong();
    }

    private void editScope(long id, String title, String scope) throws Exception {
        ok(json(put("/api/market/requests/" + id), requestBody(title, scope, List.of())), client);
    }

    private long alerts(Person who, long request) {
        return count("select count(*) from orbit.notifications where user_id = ? and link_url = ? and title like '새 의뢰가 올라왔어요%'",
                who.id(), "/market/requests/" + request);
    }

    /** 새 의뢰 알림은 저장한 뒤 따로 보내서 잠깐 기다려요 */
    private void awaitAlerts(Person who, long request, long n) throws InterruptedException {
        for (int i = 0; i < 100 && alerts(who, request) < n; i++) {
            Thread.sleep(50);
        }
        assertThat(alerts(who, request)).isEqualTo(n);
    }

    // ── 약관 ─────────────────────────────────────────────

    @Test
    void 약관에_동의하기_전에는_읽기만_되고_동의하면_다음부터_바로_써요() throws Exception {
        jdbc.update("delete from market.market_terms_agreements where user_id = ?", solo.id());
        var write = Map.of("headline", "소개", "categories", List.of("DEV_WEB"), "skills", List.of(), "isPublic", true, "available", true);
        assertThat(ok(get("/api/market/terms/me"), solo).path("agreed").asBoolean()).isFalse();
        assertThat(status(json(put("/api/market/profiles/me"), write), solo)).isEqualTo(403);
        ok(get("/api/market/profiles/me"), solo);

        String version = com.orbit.market.terms.MarketTermsService.VERSION;
        var all = Map.of("version", version, "age", true, "service", true, "trade", true, "privacy", true);
        var missing = Map.of("version", version, "age", true, "service", true, "privacy", true);
        assertThat(status(json(post("/api/market/terms/agree"), missing), solo)).isEqualTo(400);
        var old = Map.of("version", "2000-01-01", "age", true, "service", true, "trade", true, "privacy", true);
        assertThat(status(json(post("/api/market/terms/agree"), old), solo)).isEqualTo(400);
        assertThat(ok(get("/api/market/terms/me"), solo).path("agreed").asBoolean()).isFalse();

        assertThat(ok(json(post("/api/market/terms/agree"), all), solo).path("agreed").asBoolean()).isTrue();
        JsonNode again = ok(json(post("/api/market/terms/agree"), all), solo); // 두 번 눌러도 한 줄
        assertThat(again.path("marketing").asBoolean()).isFalse();
        assertThat(ok(json(put("/api/market/terms/marketing"), Map.of("on", true)), solo).path("marketing").asBoolean()).isTrue();
        ok(json(put("/api/market/profiles/me"), write), solo);
        assertThat(ok(get("/api/market/terms/me"), client).path("marketing").asBoolean()).isFalse(); // 남의 동의는 그대로
    }

    // ── 의뢰 흐름 ────────────────────────────────────────

    @Test
    void 의뢰부터_정산까지_안전결제() throws Exception {
        long team = team();
        long teamProfile = teamProfile(team);
        long soloProfile = personalProfile(solo);

        long request = createRequest("안전결제 의뢰");
        long application = apply(request, teamProfile, leader);
        apply(request, soloProfile, solo);
        assertThat(ok(get("/api/market/requests/" + request + "/applications"), client)).hasSize(2);
        assertThat(ok(get("/api/market/studio/inbox?profileId=" + teamProfile), leader)).hasSize(1);
        // 내가 지원한 의뢰는 메뉴의 "의뢰함" 숫자(안 열어 본 새 의뢰)에 들어가지 않아요
        assertThat(ok(get("/api/market/studio/summary"), leader).path("newInbox").asInt()).isZero();
        // 안 열어 본 새 의뢰는 세고, 열어 보면 빠져요
        long inboxItem = ok(get("/api/market/studio/inbox?profileId=" + teamProfile), leader).get(0).path("id").asLong();
        assertThat(jdbc.update("update market.studio_inbox set status = 'NEW', seen_at = null where id = ?", inboxItem)).isEqualTo(1);
        assertThat(ok(get("/api/market/studio/summary"), leader).path("newInbox").asInt()).isEqualTo(1);
        ok(post("/api/market/studio/inbox/" + inboxItem + "/seen"), leader);
        assertThat(ok(get("/api/market/studio/summary"), leader).path("newInbox").asInt()).isZero();

        Contract contract = started(ok(post("/api/market/applications/" + application + "/accept"), client));
        assertContract(contract.id(), "PENDING_PAYMENT", "ESCROW", "REQUEST");
        // 선정되면 의뢰함에서 빠지고 판매 관리로 옮겨 가요
        assertThat(ok(get("/api/market/studio/inbox?profileId=" + teamProfile), leader)).isEmpty();
        assertThat(mine(leader, contract.id()).path("undecided").asBoolean()).isFalse();
        assertThat(one("select status from market.client_requests where id = ?", request)).isEqualTo("AWARDED");
        assertThat(one("select status from market.request_applications where id = ?", application)).isEqualTo("ACCEPTED");
        assertThat(one("select status from market.request_applications where request_id = ? and profile_id = ?",
                request, soloProfile)).isEqualTo("REJECTED");
        assertThat(milestones(contract.id())).hasSize(2);
        assertPayment(contract.id(), "READY", PRICE);

        assertThat(ok(get("/api/market/payments/" + contract.orderId()), client).path("amount").asInt()).isEqualTo(PRICE);
        ok(json(post("/api/market/payments/" + contract.orderId() + "/pay"), Map.of("method", "CARD")), client);
        ok(json(post("/api/market/payments/" + contract.orderId() + "/pay"), Map.of("method", "CARD")), client); // 두 번 눌러도
        assertContract(contract.id(), "IN_PROGRESS", "ESCROW", "REQUEST");
        assertPayment(contract.id(), "PAID", PRICE);
        long workspace = assertWorkspace(contract.id(), leader, List.of(leader, member), 2);

        // 내 팀 목록(orbit)이 market.contracts 에서 외주 번호를 읽어요
        for (Person worker : List.of(leader, member)) {
            assertThat(myTeam(worker, workspace).path("contractId").asLong()).isEqualTo(contract.id());
        }
        assertThat(myTeam(leader, team).path("contractId").isNull()).isTrue();
        assertThat(ok(get("/api/market/contracts/" + contract.id() + "/progress"), client).path("available").asBoolean())
                .isTrue();

        List<Long> steps = milestones(contract.id());
        String base = "/api/market/contracts/" + contract.id() + "/milestones/";
        ok(json(post(base + steps.get(0) + "/submit"), Map.of("note", "1차 납품")), leader);
        ok(json(post(base + steps.get(0) + "/revision"), Map.of("note", "색을 바꿔 주세요")), client);
        ok(json(post(base + steps.get(0) + "/submit"), Map.of("note", "다시 납품")), member);
        // 무료 수정을 다 쓰면 더 요청할 수 없고, 단계와 쓴 횟수도 그대로예요
        jdbc.update("update market.contracts set revisions = revisions_used where id = ?", contract.id());
        assertThat(status(json(post(base + steps.get(0) + "/revision"), Map.of("note", "한 번 더")), client)).isEqualTo(409);
        assertThat(one("select status from market.milestones where id = ?", steps.get(0))).isEqualTo("SUBMITTED");
        assertThat(count("select revisions_used from market.contracts where id = ?", contract.id())).isEqualTo(1);
        // 합의하면 팀장이 1회 늘려 줘요. 의뢰인·팀원은 못 늘리고, 두 번 눌러도 한 번만 늘어요
        String more = "/api/market/contracts/" + contract.id() + "/revisions/add";
        assertThat(status(post(more), client)).isEqualTo(403);
        assertThat(status(post(more), member)).isEqualTo(403);
        assertThat(ok(post(more), leader).path("revisions").asInt()).isEqualTo(2);
        assertThat(status(post(more), leader)).isEqualTo(409);
        ok(json(post(base + steps.get(0) + "/revision"), Map.of("note", "합의한 수정")), client);
        ok(json(post(base + steps.get(0) + "/submit"), Map.of("note", "세 번째 납품")), member);
        // 예전에 횟수를 넘겨 쓴 외주도 꼭 1회가 남아요
        jdbc.update("update market.contracts set revisions = 0 where id = ?", contract.id());
        assertThat(ok(post(more), leader).path("revisions").asInt()).isEqualTo(3);
        ok(post(base + steps.get(0) + "/approve"), client);
        assertThat(count("select count(*) from market.settlements where contract_id = ? and status = 'PAID'", contract.id()))
                .isEqualTo(1);
        // 한 단계만 승인된 때는 아직 후기를 못 써요 (외주가 모두 끝난 뒤에)
        assertThat(status(json(post("/api/market/contracts/" + contract.id() + "/review"), Map.of("rating", 5)), client))
                .isEqualTo(409);
        ok(post(base + steps.get(1) + "/submit"), leader);
        ok(post(base + steps.get(1) + "/approve"), client);

        assertContract(contract.id(), "COMPLETED", "ESCROW", "REQUEST");
        assertThat(count("select count(*) from market.milestones where contract_id = ? and status = 'APPROVED'",
                contract.id())).isEqualTo(2);
        // 40% + 60%, 수수료 10% 를 뺀 90만 원은 모두 팀장에게
        assertThat(count("select sum(gross) from market.settlements where contract_id = ?", contract.id())).isEqualTo(PRICE);
        assertThat(count("select sum(fee) from market.settlements where contract_id = ?", contract.id())).isEqualTo(100_000);
        assertThat(earned(contract.id(), leader)).isEqualTo(900_000);
        assertThat(earned(contract.id(), member)).isZero();

        ok(json(post("/api/market/contracts/" + contract.id() + "/review"), Map.of("rating", 5, "content", "좋았어요")),
                client);
        ok(json(post("/api/market/contracts/" + contract.id() + "/review/reply"), Map.of("reply", "감사해요")), leader);
        assertThat(one("select reply from market.reviews where contract_id = ?", contract.id())).isEqualTo("감사해요");

        // 쓴 사람만 고치고 지워요: 리뷰는 의뢰인, 답글은 전문가
        String review = "/api/market/contracts/" + contract.id() + "/review";
        assertThat(status(json(put(review), Map.of("rating", 1)), leader)).isEqualTo(403);
        assertThat(status(delete(review), leader)).isEqualTo(403);
        assertThat(status(delete(review + "/reply"), client)).isEqualTo(403);
        assertThat(status(json(put(review), Map.of("rating", 6)), client)).isEqualTo(400);
        JsonNode fixed = ok(json(put(review), Map.of("rating", 4, "content", "고친 리뷰")), client).path("review");
        assertThat(fixed.path("rating").asInt()).isEqualTo(4);
        assertThat(fixed.path("reply").asString()).isEqualTo("감사해요");
        assertThat(ok(delete(review + "/reply"), leader).path("review").path("reply").isNull()).isTrue();
        assertThat(status(delete(review + "/reply"), leader)).isEqualTo(409);
        // 관리자가 숨긴 리뷰는 지우고 다시 쓸 수 없어요
        jdbc.update("update market.reviews set hidden = true where contract_id = ?", contract.id());
        assertThat(status(delete(review), client)).isEqualTo(409);
        jdbc.update("update market.reviews set hidden = false where contract_id = ?", contract.id());
        assertThat(ok(delete(review), client).path("review").isNull()).isTrue();
        ok(json(post(review), Map.of("rating", 5, "content", "다시 썼어요")), client);

        // market_profile_stats 뷰를 거치는 화면
        JsonNode stats = ok(get("/api/market/profiles/" + teamProfile), client).path("stats");
        assertThat(stats.path("completedContracts").asInt()).isEqualTo(1);
        assertThat(stats.path("approvedMilestones").asInt()).isEqualTo(2);
        assertThat(stats.path("reviewCount").asInt()).isEqualTo(1);

        // 정산·수익 조회와 출금
        assertThat(ok(get("/api/market/studio/summary"), leader).path("working").asInt()).isZero();
        JsonNode money = ok(get("/api/market/studio/money"), leader);
        assertThat(money.path("received").asInt()).isEqualTo(PRICE);
        assertThat(money.path("myReceived").asInt()).isEqualTo(900_000);
        assertThat(ok(get("/api/market/earnings"), member).path("availableAmount").asInt()).isZero(); // 팀원 몫은 팀장이 따로 챙겨요
        assertThat(ok(get("/api/market/earnings"), leader).path("availableAmount").asInt()).isEqualTo(900_000);
        // 달별 수익: 방금 받은 돈은 이번 달(한국 시각) 한 줄로 모이고, 다 더하면 받은 돈과 같아요
        JsonNode monthly = ok(get("/api/market/earnings"), leader).path("monthly");
        assertThat(monthly).hasSize(1);
        assertThat(monthly.get(0).path("month").asText())
                .isEqualTo(java.time.YearMonth.now(java.time.ZoneId.of("Asia/Seoul")).toString());
        assertThat(monthly.get(0).path("amount").asInt()).isEqualTo(900_000);
        ok(json(put("/api/market/earnings/account"),
                Map.of("bank", "국민", "accountNo", "123456-78-901234", "holder", "작업팀장")), leader);
        JsonNode after = ok(post("/api/market/earnings/withdraw"), leader);
        assertThat(after.path("availableAmount").asInt()).isZero();
        assertThat(count("select sum(amount) from market.withdrawals where user_id = ? and status = 'PAID'", leader.id()))
                .isEqualTo(900_000);
        assertThat(ok(get("/api/market/contracts"), client)).hasSize(1);
    }

    @Test
    void 의뢰부터_정산까지_직접_송금() throws Exception {
        useDirectPay();
        long profile = personalProfile(solo);
        long request = createRequest("직접 송금 의뢰");
        long application = apply(request, profile, solo);
        Contract contract = started(ok(post("/api/market/applications/" + application + "/accept"), client));
        assertContract(contract.id(), "PENDING_PAYMENT", "DIRECT", "REQUEST");
        assertPayment(contract.id(), "READY", 300_000);

        ok(post("/api/market/payments/" + contract.orderId() + "/sent"), client);
        assertPayment(contract.id(), "SENT", 300_000);
        assertThat(ok(get("/api/market/studio/summary"), solo).path("moneyToConfirm").asInt()).isEqualTo(1);
        ok(post("/api/market/contracts/" + contract.id() + "/deposit/received"), solo);
        assertContract(contract.id(), "IN_PROGRESS", "DIRECT", "REQUEST");
        assertPayment(contract.id(), "PAID", 300_000);
        assertThat(one("select kind || ':' || status || ':' || gross from market.settlements where contract_id = ?",
                contract.id())).isEqualTo("DEPOSIT:PAID:300000");
        assertWorkspace(contract.id(), solo, List.of(solo), 2);

        String base = "/api/market/contracts/" + contract.id() + "/milestones/";
        for (Long step : milestones(contract.id())) {
            ok(post(base + step + "/submit"), solo);
            ok(post(base + step + "/approve"), client);
            assertThat(one("select status from market.settlements where milestone_id = ?", step)).isEqualTo("PENDING");
            ok(post(base + step + "/sent"), client);
            assertThat(one("select status from market.settlements where milestone_id = ?", step)).isEqualTo("SENT");
            ok(post(base + step + "/received"), solo);
            assertThat(one("select status from market.settlements where milestone_id = ?", step)).isEqualTo("PAID");
        }
        assertContract(contract.id(), "COMPLETED", "DIRECT", "REQUEST");
        assertThat(count("select sum(gross) from market.settlements where contract_id = ?", contract.id())).isEqualTo(PRICE);
        assertThat(earned(contract.id(), solo)).isEqualTo(PRICE);
        assertThat(ok(get("/api/market/studio/money"), solo).path("received").asInt()).isEqualTo(PRICE);
    }

    // ── 서비스 흐름 ──────────────────────────────────────

    @Test
    void 서비스_구매_수락_진행_안전결제() throws Exception {
        long profile = personalProfile(solo);
        Contract contract = buyService(profile);
        assertContract(contract.id(), "PENDING_PAYMENT", "ESCROW", "PACKAGE");
        // 문의 없이 바로 산 외주의 대화방도 어느 서비스 것인지 알려 줘요 (목록을 상품별로 묶어요)
        JsonNode room = ok(get("/api/market/threads"), solo).get(0);
        assertThat(room.path("serviceTitle").asString()).isEqualTo("홈페이지 제작");
        assertThat(room.path("contractStatus").asString()).isEqualTo("PENDING_PAYMENT");

        ok(post("/api/market/payments/" + contract.orderId() + "/pay"), client);
        assertContract(contract.id(), "IN_PROGRESS", "ESCROW", "PACKAGE");
        // 수락하기 전에는 의뢰함에만 있고, 판매 관리 숫자에는 들어가지 않아요
        JsonNode order = mine(solo, contract.id());
        assertThat(order.path("undecided").asBoolean()).isTrue();
        assertThat(order.path("profileId").asLong()).isEqualTo(profile);
        JsonNode before = ok(get("/api/market/studio/summary"), solo);
        assertThat(before.path("newInbox").asInt()).isEqualTo(1);
        assertThat(before.path("working").asInt()).isZero();
        // 수락하기 전에는 팀 공간이 없어요
        assertThat(one("select accepted_at from market.contracts where id = ?", contract.id())).isNull();
        assertThat(one("select workspace_team_id from market.contracts where id = ?", contract.id())).isNull();

        JsonNode decision = ok(post("/api/market/contracts/" + contract.id() + "/order/accept"), solo);
        assertThat(one("select accepted_at from market.contracts where id = ?", contract.id())).isNotNull();
        assertThat(mine(solo, contract.id()).path("undecided").asBoolean()).isFalse();
        JsonNode after = ok(get("/api/market/studio/summary"), solo);
        assertThat(after.path("newInbox").asInt()).isZero();
        assertThat(after.path("working").asInt()).isEqualTo(1);
        assertThat(count("select count(*) from market.market_messages where thread_id = ?",
                decision.path("threadId").asLong())).isEqualTo(1);
        assertWorkspace(contract.id(), solo, List.of(solo), 1);

        ok(post("/api/market/contracts/" + contract.id() + "/milestones/" + milestones(contract.id()).get(0) + "/submit"),
                solo);
        assertThat(one("select status from market.milestones where contract_id = ?", contract.id())).isEqualTo("SUBMITTED");
    }

    @Test
    void 서비스_구매_수락_진행_직접_송금() throws Exception {
        useDirectPay();
        long profile = personalProfile(solo);
        Contract contract = buyService(profile);
        ok(post("/api/market/payments/" + contract.orderId() + "/sent"), client);
        // 직접 송금은 계약금을 받았다고 하면 수락이에요
        ok(post("/api/market/contracts/" + contract.id() + "/deposit/received"), solo);
        assertContract(contract.id(), "IN_PROGRESS", "DIRECT", "PACKAGE");
        assertThat(one("select accepted_at from market.contracts where id = ?", contract.id())).isNotNull();
        assertWorkspace(contract.id(), solo, List.of(solo), 1);
        ok(post("/api/market/contracts/" + contract.id() + "/milestones/" + milestones(contract.id()).get(0) + "/submit"),
                solo);
        assertThat(one("select status from market.milestones where contract_id = ?", contract.id())).isEqualTo("SUBMITTED");
    }

    // ── 대화방 견적 ──────────────────────────────────────

    @Test
    void 대화방에서_견적을_보내고_수락해요() throws Exception {
        long profile = personalProfile(solo);
        long thread = ok(json(post("/api/market/threads"), Map.of("profileId", profile, "body", "문의드려요")), client)
                .path("id").asLong();
        long quote = ok(json(post("/api/market/threads/" + thread + "/quotes"), Map.of(
                "title", "맞춤 견적", "price", 500_000, "days", 7, "revisions", 1)), solo).path("id").asLong();
        assertThat(one("select status from market.quotes where id = ?", quote)).isEqualTo("SENT");

        Contract contract = started(ok(post("/api/market/quotes/" + quote + "/accept"), client));
        assertThat(one("select status from market.quotes where id = ?", quote)).isEqualTo("ACCEPTED");
        assertContract(contract.id(), "PENDING_PAYMENT", "ESCROW", "QUOTE");
        assertPayment(contract.id(), "READY", 500_000);
        assertThat(ok(get("/api/market/threads/" + thread), client).path("quotes").get(0).path("contractId").asLong())
                .isEqualTo(contract.id());
        assertThat(ok(get("/api/market/threads/" + thread + "/messages"), solo).size()).isGreaterThanOrEqualTo(3);
        // 결제 전에도 외주 화면의 대화는 문의하던 방이고, 결제하면 그 방이 외주 대화방이 돼요 (새로 생기지 않아요)
        assertThat(threadOf(contract.id(), client)).isEqualTo(thread);
        ok(post("/api/market/payments/" + contract.orderId() + "/pay"), client);
        assertThat(one("select contract_id from market.market_threads where id = ?", thread)).isEqualTo(contract.id());
        assertThat(threadOf(contract.id(), solo)).isEqualTo(thread);
        assertThat(ok(get("/api/market/threads"), solo)).hasSize(1);
        // 같은 작업자에게 새로 문의하면 진행 중인 외주와 섞이지 않게 새 방
        assertThat(ok(json(post("/api/market/threads"), Map.of("profileId", profile)), client).path("id").asLong())
                .isNotEqualTo(thread);
    }

    @Test
    void 서비스에_문의하던_방이_외주로_이어지고_거절하면_문의로_돌아와요() throws Exception {
        long profile = personalProfile(solo);
        long service = publishService(profile);
        long thread = ok(json(post("/api/market/threads"), Map.of("serviceId", service, "body", "이것도 되나요?")), client)
                .path("id").asLong();
        Contract contract = purchase(service);
        assertThat(count("select count(*) from market.market_threads where profile_id = ?", profile)).isEqualTo(1);
        // 결제하기 전에는 아직 문의 방이라 맞춤 견적을 보낼 수 있어요
        assertThat(one("select contract_id from market.market_threads where id = ?", thread)).isNull();

        ok(post("/api/market/payments/" + contract.orderId() + "/pay"), client);
        assertThat(one("select contract_id from market.market_threads where id = ?", thread)).isEqualTo(contract.id());

        JsonNode decision = ok(json(post("/api/market/contracts/" + contract.id() + "/order/decline"),
                Map.of("reason", "일정이 꽉 찼어요")), solo);
        assertThat(decision.path("threadId").asLong()).isEqualTo(thread);
        assertThat(one("select contract_id from market.market_threads where id = ?", thread)).isNull();
        // 문의하던 이야기와 거절 사유가 의뢰인 목록에 남아 있어요
        assertThat(ok(get("/api/market/threads"), client)).hasSize(1);
        assertThat(ok(get("/api/market/threads/" + thread + "/messages"), client)).hasSize(2);
    }

    @Test
    void 의뢰에_문의하던_방이_외주로_이어져요() throws Exception {
        long profile = personalProfile(solo);
        long request = createRequest("문의가 있는 의뢰");
        long thread = ok(json(post("/api/market/threads"),
                Map.of("profileId", profile, "requestId", request, "body", "로고도 필요한가요?")), solo).path("id").asLong();
        long application = apply(request, profile, solo);
        Contract contract = started(ok(post("/api/market/applications/" + application + "/accept"), client));
        ok(post("/api/market/payments/" + contract.orderId() + "/pay"), client);
        assertThat(threadOf(contract.id(), client)).isEqualTo(thread);
        assertThat(ok(get("/api/market/contracts"), client).get(0).path("threadId").asLong()).isEqualTo(thread);
        // 의뢰 화면에서 다시 문의해도 같은 방이에요
        assertThat(ok(json(post("/api/market/threads"), Map.of("profileId", profile, "requestId", request)), client)
                .path("id").asLong()).isEqualTo(thread);
        assertThat(ok(get("/api/market/threads"), client)).hasSize(1);
    }

    private long threadOf(long contract, Person who) throws Exception {
        return ok(get("/api/market/contracts/" + contract), who).path("threadId").asLong();
    }

    // ── 취소 ─────────────────────────────────────────────

    @Test
    void 납품이_있는_안전결제_외주는_취소를_요청하고_수락해요() throws Exception {
        long profile = personalProfile(solo);
        long request = createRequest("취소할 의뢰");
        long application = apply(request, profile, solo);
        Contract contract = started(ok(post("/api/market/applications/" + application + "/accept"), client));
        ok(post("/api/market/payments/" + contract.orderId() + "/pay"), client);
        long workspace = assertWorkspace(contract.id(), solo, List.of(solo), 2);
        String url = "/api/market/contracts/" + contract.id();
        ok(post(url + "/milestones/" + milestones(contract.id()).get(0) + "/submit"), solo);

        ok(json(post(url + "/cancel-request"), Map.of("reason", "일정이 바뀌었어요")), client);
        assertThat(one("select status from market.contract_cancel_requests where contract_id = ?", contract.id()))
                .isEqualTo("OPEN");
        // 취소 요청에 답이 나기 전에는 확정도, 올린 상황 고치기도 안 되고 수정 요청만 돼요
        String first = url + "/milestones/" + milestones(contract.id()).get(0);
        assertThat(status(post(first + "/approve"), client)).isEqualTo(409);
        long log = ok(json(post(url + "/devlogs"), Map.of("title", "여기까지 했어요")), solo).path("id").asLong();
        ok(post(url + "/devlogs/" + log + "/share"), solo);
        assertThat(status(json(put(url + "/devlogs/" + log), Map.of("title", "바꿈")), solo)).isEqualTo(409);
        ok(json(post(first + "/revision"), Map.of("note", "색을 바꿔 주세요")), client);
        assertThat(status(post(first + "/submit"), solo)).isEqualTo(409);
        ok(post(url + "/cancel-request/accept"), solo);

        assertContract(contract.id(), "CANCELLED", "ESCROW", "REQUEST");
        assertThat(one("select status from market.contract_cancel_requests where contract_id = ?", contract.id()))
                .isEqualTo("ACCEPTED");
        assertPayment(contract.id(), "REFUNDED", PRICE);
        assertThat(count("select refunded_amount from market.payments where contract_id = ?", contract.id()))
                .isEqualTo(PRICE);
        assertThat(count("select count(*) from market.settlements where contract_id = ?", contract.id())).isZero();
        assertThat(one("select status from market.client_requests where id = ?", request)).isNotEqualTo("AWARDED");
        assertThat(one("select archived_at from teams where id = ?", workspace)).isNotNull();
    }

    @Test
    void 직접_송금_외주는_계약금_전에_취소해요() throws Exception {
        useDirectPay();
        long profile = personalProfile(solo);
        long request = createRequest("바로 취소할 의뢰");
        long application = apply(request, profile, solo);
        Contract contract = started(ok(post("/api/market/applications/" + application + "/accept"), client));

        ok(post("/api/market/contracts/" + contract.id() + "/cancel"), client);
        assertContract(contract.id(), "CANCELLED", "DIRECT", "REQUEST");
        assertPayment(contract.id(), "CANCELLED", 300_000);
        assertThat(one("select status from market.client_requests where id = ?", request)).isNotEqualTo("AWARDED");
        assertThat(one("select workspace_team_id from market.contracts where id = ?", contract.id())).isNull();
    }

    // ── 늦으면 알림 · 마감 지연 표시 · 예산 참고값 (V82, 12/17) ─────────

    @Test
    void 마감이_지나면_목록에_보이고_양쪽에_한_번만_알린다() throws Exception {
        long team = team();
        long teamProfile = teamProfile(team);
        long request = createRequest("마감 지연 의뢰");
        long application = apply(request, teamProfile, leader);
        Contract contract = started(ok(post("/api/market/applications/" + application + "/accept"), client));
        ok(json(post("/api/market/payments/" + contract.orderId() + "/pay"), Map.of("method", "CARD")), client);
        jdbc.update("update market.contracts set accepted_at = coalesce(accepted_at, now()) where id = ?", contract.id());
        long first = milestones(contract.id()).get(0);
        jdbc.update("update market.milestones set due_date = (now() at time zone 'Asia/Seoul')::date - 3 where id = ?", first);

        // 목록: 차례가 온 단계가 3일 늦었어요
        JsonNode mine = null;
        for (JsonNode c : ok(get("/api/market/contracts"), client)) {
            if (c.path("id").asLong() == contract.id()) {
                mine = c;
            }
        }
        assertThat(mine).isNotNull();
        assertThat(mine.path("overdueDays").asInt()).isEqualTo(3);
        assertThat(mine.path("overdueStep").asString()).isEqualTo("설계");

        // 알림: 의뢰인과 크루원에게 한 번만
        String late = "select count(*) from notifications where user_id = ? and title like ?";
        lateWatch.notifyLateSteps();
        lateWatch.notifyLateSteps();
        assertThat(count(late, client.id(), "%설계 단계가 마감일을 3일 넘겼어요")).isEqualTo(1);
        assertThat(count(late, leader.id(), "%설계 단계 마감이 3일 지났어요")).isEqualTo(1);

    }

    @Test
    void 예산_참고값은_그_분야_것만_쓰고_외주가_적으면_서비스_가격으로_계산해요() throws Exception {
        // 다른 테스트가 남긴 것과 섞이지 않게 영상 분야를 비우고 시작해요
        String cat = "VIDEO";
        jdbc.update("update market.services set category = null where category = ?", cat);
        jdbc.update("update market.client_requests set category = null where category = ?", cat);
        String url = "/api/market/requests/budget-hint?category=" + cat;
        JsonNode none = ok(get(url), client);
        assertThat(none.path("basis").isNull()).isTrue();
        assertThat(none.path("amountMid").isNull()).isTrue(); // 다른 분야 금액으로 채우지 않아요

        long profile = personalProfile(solo);
        long service = publishService(profile); // 200,000원 · 7일
        jdbc.update("update market.services set category = ? where id = ?", cat, service);
        purchase(service);
        JsonNode few = ok(get(url), client);
        assertThat(few.path("basis").asString()).isEqualTo("SERVICE");
        assertThat(few.path("samples").asInt()).isEqualTo(1);
        assertThat(few.path("amountMid").asInt()).isEqualTo(200_000);
        assertThat(few.path("daysMid").asInt()).isEqualTo(7);

        for (int i = 0; i < 2; i++) { // 같은 서비스를 또 사면 새 외주가 안 생겨서 다른 서비스로
            long other = publishService(profile);
            jdbc.update("update market.services set category = ? where id = ?", cat, other);
            purchase(other);
        }
        jdbc.update("update market.contracts set total_amount = 300000 where client_id = ?", client.id());
        JsonNode deals = ok(get(url), client);
        assertThat(deals.path("basis").asString()).isEqualTo("CONTRACT");
        assertThat(deals.path("samples").asInt()).isEqualTo(3);
        assertThat(deals.path("amountMid").asInt()).isEqualTo(300_000);
    }

    // ── 진행 일지 · 공개 동의 · 사례 (V80) ──────────────────────

    @Test
    void 진행_일지를_공유하고_끝난_외주가_사례가_된다() throws Exception {
        long team = team();
        long teamProfile = teamProfile(team);
        long request = createRequest("진행 일지 의뢰");
        long application = apply(request, teamProfile, leader);
        Contract contract = started(ok(post("/api/market/applications/" + application + "/accept"), client));
        ok(json(post("/api/market/payments/" + contract.orderId() + "/pay"), Map.of("method", "CARD")), client);
        String logs = "/api/market/contracts/" + contract.id() + "/devlogs";

        // Orbit 의 "외주 프로젝트" 목록: 결제하면 작업이 시작된 외주로 보이고, 공유된 일지만 안 읽은 수로 세요
        assertThat(listed(contract.id(), client).path("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(listed(contract.id(), client).path("awaitingAcceptance").asBoolean()).isFalse();

        // 작업자 초안은 의뢰인에게 안 보여요
        long log = ok(json(post(logs), Map.of("title", "1주차: 기획을 확정했어요", "body", "- 화면 흐름 3가지 비교",
                "question", "예약 취소는 몇 시간 전까지 될까요?",
                "links", List.of(Map.of("label", "노션", "url", "https://notion.so/x")))), member).path("id").asLong();
        assertThat(ok(get(logs), client).path("items")).isEmpty();
        assertThat(ok(get(logs), leader).path("items")).hasSize(1);
        assertThat(ok(get(logs), leader).path("canWrite").asBoolean()).isTrue();
        assertThat(status(json(post(logs), Map.of("title", "의뢰인은 못 써요")), client)).isEqualTo(403);
        assertThat(status(json(post(logs), Map.of("title", "x", "links", List.of(Map.of("url", "javascript:alert(1)")))),
                leader)).isEqualTo(400);

        assertThat(listed(contract.id(), client).path("unreadLogs").asInt()).isZero(); // 초안은 안 세요
        ok(post(logs + "/" + log + "/share"), leader);
        assertThat(listed(contract.id(), client).path("unreadLogs").asInt()).isEqualTo(1);
        assertThat(listed(contract.id(), leader).path("unreadLogs").asInt()).isZero();
        assertThat(status(get("/api/market/contracts/" + contract.id()), solo)).isNotEqualTo(200); // 남의 외주
        JsonNode seen = ok(get(logs), client);
        assertThat(seen.path("items")).hasSize(1);
        assertThat(seen.path("unread").asInt()).isEqualTo(1);
        assertThat(seen.path("disclosure").asString()).isEqualTo("NONE");
        // 마지막에 올린 글은 그 자리에서 고쳐요: 새 글이 생기지 않고, 의뢰인에게 다시 안 읽음으로. 지울 수는 없어요
        ok(post(logs + "/" + log + "/read"), client);
        assertThat(status(json(put(logs + "/" + log), Map.of("title", "의뢰인")), client)).isEqualTo(403);
        ok(json(put(logs + "/" + log), Map.of("title", "1주차: 기획을 확정했어요", "body", "- 화면 흐름 4가지 비교")), leader);
        JsonNode edited = ok(get(logs), client);
        assertThat(edited.path("items")).hasSize(1);
        assertThat(edited.path("unread").asInt()).isEqualTo(1);
        assertThat(edited.path("items").get(0).path("body").asString()).contains("4가지");
        assertThat(edited.path("items").get(0).path("question").asString()).contains("예약 취소"); // 예전 질문은 남아요
        assertThat(status(delete(logs + "/" + log), leader)).isEqualTo(409);

        assertThat(seen.path("lastSharedAt").isNull()).isFalse();

        ok(json(post(logs + "/" + log + "/answer"), Map.of("answer", "3시간 전까지요")), client);
        assertThat(one("select answer from market.devlogs where id = ?", log)).isEqualTo("3시간 전까지요");
        assertThat(ok(get(logs), client).path("unread").asInt()).isZero();
        assertThat(count("select count(*) from market.market_messages m join market.market_threads t on t.id = m.thread_id "
                + "where t.contract_id = ? and m.body like '[작업 소식 답]%'", contract.id())).isEqualTo(1);

        // 공개 동의(의뢰인만) → 끝나면 프로필 사례
        assertThat(status(json(put("/api/market/contracts/" + contract.id() + "/disclosure"),
                Map.of("disclosure", "PROCESS")), leader)).isEqualTo(403);
        ok(json(put("/api/market/contracts/" + contract.id() + "/disclosure"), Map.of("disclosure", "RESULT")), client);
        assertThat(ok(get("/api/market/profiles/" + teamProfile + "/cases"), client).path("cases")).isEmpty(); // 아직 진행 중

        String base = "/api/market/contracts/" + contract.id() + "/milestones/";
        for (long step : milestones(contract.id())) {
            ok(post(base + step + "/submit"), leader);
            ok(post(base + step + "/approve"), client);
        }
        assertThat(status(json(put(logs + "/" + log), Map.of("title", "끝난 뒤")), leader)).isEqualTo(409);
        ok(json(post("/api/market/contracts/" + contract.id() + "/review"), Map.of("rating", 5, "content", "좋았어요")),
                client);
        JsonNode cases = ok(get("/api/market/profiles/" + teamProfile + "/cases"), solo);
        assertThat(cases.path("sharedDevlogs").asInt()).isEqualTo(1);
        assertThat(cases.path("cases")).hasSize(1);
        JsonNode page = ok(get("/api/market/cases/" + contract.id()), solo);
        assertThat(page.path("review").path("rating").asInt()).isEqualTo(5);
        assertThat(page.toString()).doesNotContain("예약 취소는").doesNotContain("화면 흐름").doesNotContain("의뢰인");

        // 예전 화면이 "과정까지" 를 보내도 마지막 사진만 공개해요. 공개 안 함이면 사례도 없어요
        ok(json(put("/api/market/contracts/" + contract.id() + "/disclosure"), Map.of("disclosure", "PROCESS")), client);
        assertThat(one("select client_disclosure from market.contracts where id = ?", contract.id())).isEqualTo("RESULT");
        ok(json(put("/api/market/contracts/" + contract.id() + "/disclosure"), Map.of("disclosure", "NONE")), client);
        assertThat(status(get("/api/market/cases/" + contract.id()), solo)).isEqualTo(404);
    }

    @Test
    void 마켓에서_바로_크루를_만들면_Orbit_팀이_같이_생긴다() throws Exception {
        JsonNode crew = ok(json(post("/api/market/crews"), Map.of("name", "픽셀랩 크루", "headline", "웹·앱 MVP",
                "categories", List.of("DEV_WEB", "DESIGN"))), solo);
        long teamId = crew.path("teamId").asLong();
        assertThat(crew.path("slug").asString()).isNotBlank();
        assertThat(crew.path("profile").path("ownerType").asString()).isEqualTo("TEAM");
        assertThat(crew.path("profile").path("isPublic").asBoolean()).isTrue();
        assertThat(one("select role from orbit.team_members where team_id = ? and user_id = ?", teamId, solo.id()))
                .isEqualTo("LEADER");
        assertThat(one("select template from orbit.teams where id = ?", teamId)).isEqualTo("DEV");
        assertThat(ok(get("/api/market/profiles/me"), solo).path("teams").get(0).path("profile").path("id").asLong())
                .isEqualTo(crew.path("profile").path("id").asLong());
        assertThat(status(json(post("/api/market/crews"), Map.of("name", " ")), solo)).isEqualTo(400);
    }

    @Test
    void 쓰던_Orbit_팀은_작업팀으로_바꿀_수_없어요() throws Exception {
        long team = team();
        assertThat(status(json(put("/api/market/teams/" + team + "/profile"), profileForm()), leader)).isEqualTo(400);
        assertThat(count("select count(*) from market.market_profiles where team_id = ?", team)).isZero();
        // 마켓에서 만든 작업팀은 고칠 수 있어요
        long crew = ok(json(post("/api/market/crews"), Map.of("name", "새 작업팀")), leader).path("teamId").asLong();
        assertThat(ok(json(put("/api/market/teams/" + crew + "/profile"), profileForm()), leader).path("headline").asString())
                .isEqualTo("웹 만들어요");
    }

    // ── API 로 준비하기 ──────────────────────────────────

    /** 작업팀: 팀은 API 로 만들고, 팀원만 SQL 로 넣어요 */
    private long team() throws Exception {
        long id = ok(json(post("/api/teams"), Map.of("name", "작업팀", "template", "DEV")), leader)
                .path("team").path("id").asLong();
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", id, member.id());
        return id;
    }

    /** 쓰던 Orbit 팀에는 API 로 프로필을 못 붙여서(새 작업팀만), 먼저 빈 프로필을 SQL 로 넣고 고쳐요 */
    private long teamProfile(long team) throws Exception {
        jdbc.update("insert into market.market_profiles (owner_type, team_id) values ('TEAM', ?)", team);
        return ok(json(put("/api/market/teams/" + team + "/profile"), profileForm()), leader).path("id").asLong();
    }

    private long personalProfile(Person who) throws Exception {
        return ok(json(put("/api/market/profiles/me"), profileForm()), who).path("id").asLong();
    }

    private static Map<String, Object> profileForm() {
        return Map.of("headline", "웹 만들어요", "categories", List.of("DEV_WEB"), "isPublic", true);
    }

    private long createRequest(String title) throws Exception {
        return ok(json(post("/api/market/requests"), Map.of("category", "DEV_WEB", "title", title,
                "description", "홈페이지를 만들어 주세요", "budgetType", "FIXED", "budgetMin", PRICE)), client)
                .path("summary").path("id").asLong();
    }

    private long apply(long request, long profile, Person who) throws Exception {
        return ok(json(post("/api/market/requests/" + request + "/applications"), Map.of(
                "profileId", profile, "price", PRICE, "days", 14, "revisions", 1,
                "milestones", List.of(Map.of("title", "설계", "ratioPct", 40, "days", 5),
                        Map.of("title", "구현", "ratioPct", 60, "days", 9)))), who).path("id").asLong();
    }

    private Contract buyService(long profile) throws Exception {
        return purchase(publishService(profile));
    }

    private long publishService(long profile) throws Exception {
        JsonNode made = ok(json(post("/api/market/services"), Map.of(
                "profileId", profile, "title", "홈페이지 제작", "category", "DEV_WEB",
                "packages", List.of(Map.of("tier", "BASIC", "price", 200_000, "days", 7, "revisions", 1)))), solo);
        long service = made.path("id").asLong();
        ok(json(patch("/api/market/services/" + service + "/status"), Map.of("status", "PUBLISHED")), solo);
        return service;
    }

    private Contract purchase(long service) throws Exception {
        long packageId = ok(get("/api/market/services/" + service), client).path("packages").get(0).path("id").asLong();
        JsonNode bought = ok(json(post("/api/market/services/" + service + "/purchase"), Map.of("packageId", packageId)),
                client);
        assertThat(bought.path("amount").asInt()).isEqualTo(200_000);
        return started(bought);
    }

    private static Contract started(JsonNode data) {
        return new Contract(data.path("contractId").asLong(), data.path("orderId").asString());
    }

    /** 내 외주 목록에서 이 외주 */
    private JsonNode mine(Person who, long contract) throws Exception {
        for (JsonNode c : ok(get("/api/market/contracts"), who)) {
            if (c.path("id").asLong() == contract) {
                return c;
            }
        }
        throw new AssertionError("내 외주 목록에 " + contract + " 이 없어요");
    }

    private JsonNode myTeam(Person who, long team) throws Exception {
        for (JsonNode t : ok(get("/api/teams"), who)) {
            if (t.path("id").asLong() == team) {
                return t;
            }
        }
        throw new AssertionError("내 팀 목록에 " + team + " 팀이 없어요");
    }

    // ── 관리자 ───────────────────────────────────────────

    @Test
    void 관리자로_정한_이메일만_관리자_API_를_쓸_수_있어요() throws Exception {
        Person admin = admin();
        List<String> pages = List.of("summary", "members", "services", "requests", "contracts", "reviews",
                "withdrawals", "actions", "fees", "reports", "inquiries");
        for (String page : pages) {
            assertThat(status(get("/api/market/admin/" + page), client)).as(page).isEqualTo(403);
            assertThat(MockMvcBuilders.webAppContextSetup(context).build().perform(get("/api/market/admin/" + page))
                    .andReturn().getResponse().getStatus()).as(page).isEqualTo(401);
            ok(get("/api/market/admin/" + page), admin);
        }
        for (String act : List.of("services/1/stop", "services/1/release", "requests/1/stop", "requests/1/release",
                "services/1/delete", "requests/1/delete", "reviews/1/delete",
                "disputes/1/resolve", "reviews/1/hide", "reviews/1/show", "reports/1/handle", "inquiries/1/answer")) {
            assertThat(status(json(post("/api/market/admin/" + act), Map.of("reason", "x")), client)).as(act).isEqualTo(403);
        }
        assertThat(ok(get("/api/market/admin/me"), client).path("admin").asBoolean()).isFalse();
        assertThat(ok(get("/api/market/admin/me"), admin).path("canAct").asBoolean()).isTrue();
        // 거르기 값이 이상하면 400, 검색어의 % 는 글자 그대로
        assertThat(status(get("/api/market/admin/services?status=NOPE"), admin)).isEqualTo(400);
        assertThat(ok(get("/api/market/admin/members").param("q", "%"), admin).path("total").asLong()).isZero();
        assertThat(ok(get("/api/market/admin/members").param("q", client.email()), admin).path("items").get(0).path("id").asLong())
                .isEqualTo(client.id());
    }

    @Test
    void 관리자가_멈춘_서비스와_의뢰는_풀기_전까지_다시_열_수_없어요() throws Exception {
        Person admin = admin();
        long service = publishService(personalProfile(solo));
        String at = "/api/market/admin/services/" + service;
        assertThat(status(json(post(at + "/stop"), Map.of("reason", " ")), admin)).isEqualTo(400);
        ok(json(post(at + "/stop"), Map.of("reason", "허위 내용")), admin);
        assertThat(status(json(post(at + "/stop"), Map.of("reason", "또")), admin)).isEqualTo(409);
        assertThat(status(get("/api/market/services/" + service), client)).isEqualTo(404);
        assertThat(status(json(patch("/api/market/services/" + service + "/status"), Map.of("status", "PUBLISHED")), solo)).isEqualTo(400);
        assertThat(adminHas(admin, "services?status=STOPPED", service)).isTrue();
        assertThat(count("select count(*) from orbit.notifications where user_id = ? and body like '%허위 내용%'", solo.id())).isEqualTo(1);
        ok(json(post(at + "/release"), Map.of("reason", "고쳤어요")), admin);
        assertThat(adminHas(admin, "services?status=STOPPED", service)).isFalse();
        ok(json(patch("/api/market/services/" + service + "/status"), Map.of("status", "PUBLISHED")), solo);

        long request = createRequest("멈출 의뢰");
        long application = apply(request, personalProfile(solo), solo);
        ok(json(post("/api/market/admin/requests/" + request + "/stop"), Map.of("reason", "금지된 일")), admin);
        assertThat(one("select status from market.client_requests where id = ?", request)).isEqualTo("CLOSED");
        assertThat(status(post("/api/market/requests/" + request + "/reopen"), client)).isGreaterThanOrEqualTo(400);
        assertThat(status(post("/api/market/applications/" + application + "/accept"), client)).isGreaterThanOrEqualTo(400);
        ok(json(post("/api/market/admin/requests/" + request + "/release"), Map.of("reason", "확인했어요")), admin);
        ok(post("/api/market/requests/" + request + "/reopen"), client);
        assertThat(ok(get("/api/market/admin/actions"), admin).path("items").get(0).path("action").asString()).isEqualTo("RELEASE");
    }

    @Test
    void 견적_마감일을_안_정하면_30일_받고_끝나기_전에_한_번_알려요() throws Exception {
        long request = createRequest("천천히 고를 의뢰");
        String at = "/api/market/requests/" + request;
        String left = "select (recruit_until - current_date)::int from market.client_requests where id = ?";
        String asked = "select count(*) from orbit.notifications where user_id = ? and title = '아직 전문가를 찾고 있나요?'";
        assertThat(ok(get(at), client).path("summary").path("recruitAuto").asBoolean()).isTrue();
        assertThat(count(left, request)).isEqualTo(30);

        requestService.remindRecruitEnding();
        assertThat(count(asked, client.id())).isZero(); // 아직 멀었어요
        jdbc.update("update market.client_requests set recruit_until = current_date + 3 where id = ?", request);
        requestService.remindRecruitEnding();
        requestService.remindRecruitEnding();
        assertThat(count(asked, client.id())).isEqualTo(1);

        // 남이 늘릴 수 없고, 의뢰인이 늘리면 오늘부터 30일 (두 번 눌러도 같아요)
        assertThat(status(post(at + "/extend"), solo)).isGreaterThanOrEqualTo(400);
        ok(post(at + "/extend"), client);
        ok(post(at + "/extend"), client);
        assertThat(count(left, request)).isEqualTo(30);

        // 끝난 뒤에는 새 견적을 막고, 늘리면 다시 받아요
        jdbc.update("update market.client_requests set recruit_until = current_date - 1 where id = ?", request);
        assertThat(status(json(post(at + "/applications"), Map.of("profileId", personalProfile(solo), "price", PRICE,
                "days", 14, "revisions", 1)), solo)).isEqualTo(409);
        ok(post(at + "/extend"), client);
        apply(request, personalProfile(solo), solo);

        // 마감일을 정한 의뢰는 미리 묻지 않고, 더 받기 대신 고치기로 바꿔요
        jdbc.update("update market.client_requests set recruit_auto = false, recruit_until = current_date + 2 where id = ?", request);
        requestService.remindRecruitEnding();
        assertThat(count(asked, client.id())).isEqualTo(1);
        assertThat(status(post(at + "/extend"), client)).isEqualTo(400);
    }

    @Test
    void 의뢰인이_도움을_청하면_돈이_멈추고_관리자가_풀면_내용이_양쪽에_보이고_리뷰를_숨기면_별점에서_빠져요() throws Exception {
        Person admin = admin();
        long profile = personalProfile(solo);
        Contract c = buyService(profile);
        ok(json(post("/api/market/payments/" + c.orderId() + "/pay"), Map.of("method", "CARD")), client);
        assertThat(adminHas(admin, "contracts?status=WAITING", c.id())).isTrue();
        String help = "/api/market/contracts/" + c.id() + "/inquiries";
        assertThat(status(json(post(help), Map.of("reason", "NOPE", "body", "?")), client)).isEqualTo(400);
        assertThat(status(json(post(help), Map.of("reason", "QUALITY", "body", " ")), client)).isEqualTo(400);
        assertThat(status(json(post(help), Map.of("reason", "QUESTION", "body", "남의 외주")), admin)).isEqualTo(404);
        // 전문가가 묻거나 그냥 궁금한 것이면 돈은 그대로 두고 문의만 남아요
        assertThat(ok(json(post(help), Map.of("reason", "NO_RESPONSE", "body", "의뢰인이 답이 없어요")), solo).path("held").asBoolean()).isFalse();
        assertThat(ok(json(post(help), Map.of("reason", "QUESTION", "body", "궁금해요")), client).path("held").asBoolean()).isFalse();
        assertThat(count("select count(*) from market.disputes where contract_id = ?", c.id())).isZero();

        JsonNode sent = ok(json(post(help), Map.of("reason", "NO_RESPONSE", "body", "답이 없어요")), client);
        assertThat(sent.path("held").asBoolean()).isTrue();
        long dispute = count("select dispute_id from market.market_inquiries where id = ?", sent.path("id").asLong());
        assertThat(ok(json(post(help), Map.of("reason", "QUALITY", "body", "하나 더요")), client).path("held").asBoolean()).isFalse(); // 이미 멈춰 있어요
        assertThat(adminHas(admin, "inquiries?status=HELD", sent.path("id").asLong())).isTrue();
        assertThat(ok(get("/api/market/inquiries"), client).get(1).path("contract").path("held").asBoolean()).isTrue();
        // 상대에게는 멈췄다는 것만 보여요
        JsonNode other = ok(get("/api/market/contracts/" + c.id()), solo).path("disputes").get(0);
        assertThat(other.path("status").asString()).isEqualTo("OPEN");
        assertThat(other.path("reason").isNull()).isTrue();
        // 푸는 건 도움을 청한 쪽이나 관리자만. 풀자마자 돈이 나가지 않게 하루는 남겨요
        assertThat(status(post("/api/market/contracts/" + c.id() + "/disputes/close"), solo)).isEqualTo(409);
        jdbc.update("update market.milestones set status = 'SUBMITTED', auto_approve_at = now() - interval '1 hour' where contract_id = ?", c.id());
        assertThat(status(post("/api/market/contracts/" + c.id() + "/milestones/" + milestones(c.id()).get(0) + "/approve"), client))
                .isEqualTo(409); // 풀리기 전에는 의뢰인도 확정할 수 없어요
        ok(json(post("/api/market/admin/disputes/" + dispute + "/resolve"), Map.of("reason", "전문가와 연락이 됐어요")), admin);
        assertThat(status(json(post("/api/market/admin/disputes/" + dispute + "/resolve"), Map.of("reason", "또")), admin)).isEqualTo(409);
        assertThat(count("select count(*) from market.milestones where contract_id = ? and auto_approve_at < now() + interval '23 hours'", c.id())).isZero();
        assertThat(one("select answer from market.market_inquiries where id = ?", sent.path("id").asLong())).isEqualTo("전문가와 연락이 됐어요");
        assertThat(adminHas(admin, "inquiries?status=HELD", sent.path("id").asLong())).isFalse();
        JsonNode shown = ok(get("/api/market/contracts/" + c.id()), solo).path("disputes").get(0);
        assertThat(shown.path("status").asString()).isEqualTo("RESOLVED");
        assertThat(shown.path("resolution").asString()).isEqualTo("전문가와 연락이 됐어요");

        jdbc.update("insert into market.reviews (contract_id, client_id, profile_id, rating, content) values (?, ?, ?, 1, '욕설')",
                c.id(), client.id(), profile);
        long review = count("select id from market.reviews where contract_id = ?", c.id());
        String reviews = "select review_count from market.market_profile_stats where profile_id = ?";
        assertThat(count(reviews, profile)).isEqualTo(1);
        assertThat(adminHas(admin, "reviews?filter=LOW", review)).isTrue();
        assertThat(report(client, "REVIEW", review, "ABUSE", null)).isEqualTo(400); // 내가 쓴 리뷰
        assertThat(report(solo, "REVIEW", review, "ABUSE", null)).isEqualTo(200);
        ok(json(post("/api/market/admin/reports/" + reportGroup(admin, "OPEN", "REVIEW", review).path("id").asLong() + "/handle"),
                Map.of("result", "HIDE", "note", "욕설")), admin);
        assertThat(count(reviews, profile)).isZero();
        ok(json(post("/api/market/admin/reviews/" + review + "/show"), Map.of("reason", "다시 확인")), admin);
        assertThat(count(reviews, profile)).isEqualTo(1);
    }

    @Test
    void 신고는_볼_수_있는_남의_것만_한_번씩_되고_처리하면_모두에게_결과가_가요() throws Exception {
        Person admin = admin();
        Person other = user("구경꾼");
        long profile = personalProfile(solo);
        long service = publishService(profile);
        assertThat(report(client, "SERVICE", service, "FRAUD", null)).isEqualTo(200);
        assertThat(report(client, "SERVICE", service, "SPAM", null)).isEqualTo(409); // 처리 전에 또
        assertThat(report(other, "SERVICE", service, "OUTSIDE", "계좌로 보내래요")).isEqualTo(200);
        assertThat(report(solo, "SERVICE", service, "FRAUD", null)).isEqualTo(400); // 내 것
        assertThat(report(client, "PROFILE", profile, "OTHER", " ")).isEqualTo(400); // 기타는 내용이 있어야
        assertThat(report(client, "PROFILE", profile, "NOPE", null)).isEqualTo(400);
        assertThat(report(client, "SERVICE", 999_999_999L, "FRAUD", null)).isEqualTo(404);

        JsonNode group = reportGroup(admin, "OPEN", "SERVICE", service);
        assertThat(group.path("count").asInt()).isEqualTo(2);
        assertThat(group.path("reports").get(0).path("detail").asString()).isEqualTo("계좌로 보내래요");
        assertThat(group.path("reports").get(0).path("evidence").get(0).path("text").asString()).contains("홈페이지");
        String handle = "/api/market/admin/reports/" + group.path("id").asLong() + "/handle";
        assertThat(status(json(post(handle), Map.of("result", "HIDE", "note", "x")), admin)).isEqualTo(400);
        assertThat(status(json(post(handle), Map.of("result", "STOP", "note", "")), admin)).isEqualTo(400);
        ok(json(post(handle), Map.of("result", "STOP", "note", "외부 결제를 유도했어요")), admin);
        assertThat(status(json(post(handle), Map.of("result", "DISMISS", "note", "또")), admin)).isEqualTo(409);
        assertThat(one("select status from market.services where id = ?", service)).isEqualTo("PAUSED");
        for (Person p : List.of(client, other)) {
            assertThat(ok(get("/api/market/reports/mine"), p).get(0).path("status").asString()).isEqualTo("ACTIONED");
            assertThat(count("select count(*) from orbit.notifications where user_id = ? and title like '신고하신%'", p.id())).isEqualTo(1);
        }
        assertThat(reportGroup(admin, "ACTIONED", "SERVICE", service).path("strikes").asInt()).isEqualTo(1);
        // 신고당한 사람은 자기 신고 내역에 아무것도 없고, 알림에 신고한 사람 이름이 없어요
        assertThat(ok(get("/api/market/reports/mine"), solo).size()).isZero();
        assertThat(count("select count(*) from orbit.notifications n join orbit.users u on u.id = ? where n.user_id = ?"
                + " and (n.title || coalesce(n.body, '')) like '%' || u.name || '%'", other.id(), solo.id())).isZero();
    }

    @Test
    void 관리자_목록은_많이_신고된_것부터_횟수와_사유를_보여요() throws Exception {
        Person admin = admin();
        Person other = user("구경꾼");
        Person third = user("지나가던이");
        long most = publishService(personalProfile(solo));
        long less = publishService(personalProfile(solo));
        long none = publishService(personalProfile(solo));
        report(client, "SERVICE", less, "SPAM", null);
        report(client, "SERVICE", most, "SPAM", null);
        report(other, "SERVICE", most, "FRAUD", null);
        report(third, "SERVICE", most, "FRAUD", null);

        List<Long> order = new java.util.ArrayList<>();
        int before = Integer.MAX_VALUE;
        for (JsonNode row : ok(get("/api/market/admin/services"), admin).path("items")) {
            assertThat(row.path("reports").asInt()).isLessThanOrEqualTo(before);
            before = row.path("reports").asInt();
            order.add(row.path("id").asLong());
            if (row.path("id").asLong() == most) {
                assertThat(row.path("reports").asInt()).isEqualTo(3);
                assertThat(row.path("reportReasons").get(0).asString()).isEqualTo("FRAUD"); // 많은 사유부터
                assertThat(row.path("reportReasons").get(1).asString()).isEqualTo("SPAM");
            }
        }
        assertThat(order).containsSubsequence(most, less, none);

        // '문제 없음'으로 끝난 신고는 세지 않아요
        ok(json(post("/api/market/admin/reports/" + reportGroup(admin, "OPEN", "SERVICE", most).path("id").asLong() + "/handle"),
                Map.of("result", "DISMISS", "note", "괜찮아요")), admin);
        for (JsonNode row : ok(get("/api/market/admin/services"), admin).path("items")) {
            if (row.path("id").asLong() == most) {
                assertThat(row.path("reports").asInt()).isZero();
                assertThat(row.path("reportReasons").size()).isZero();
            }
        }
        ok(get("/api/market/admin/requests"), admin);
        ok(get("/api/market/admin/reviews"), admin);
    }

    @Test
    void 메시지_신고는_참여자가_상대_것만_할_수_있고_그_메시지만_관리자에게_보여요() throws Exception {
        Person admin = admin();
        Person other = user("구경꾼");
        long thread = ok(json(post("/api/market/threads"), Map.of("profileId", personalProfile(solo), "body", "비밀 이야기")), client).path("id").asLong();
        long mine = count("select max(id) from market.market_messages where thread_id = ?", thread);
        long bad = ok(json(post("/api/market/threads/" + thread + "/messages"), Map.of("body", "나쁜 말")), solo).path("id").asLong();
        assertThat(report(other, "MESSAGE", bad, "ABUSE", null)).isEqualTo(404);
        assertThat(report(other, "THREAD", thread, "ABUSE", null)).isEqualTo(404);
        assertThat(report(client, "MESSAGE", mine, "ABUSE", null)).isEqualTo(400);
        assertThat(report(client, "MESSAGE", bad, "ABUSE", null)).isEqualTo(200);
        JsonNode group = reportGroup(admin, "OPEN", "MESSAGE", bad);
        assertThat(group.path("reports").get(0).path("evidence").size()).isEqualTo(1);
        assertThat(group.path("reports").get(0).path("evidence").get(0).path("text").asString()).isEqualTo("나쁜 말");
        ok(json(post("/api/market/admin/reports/" + group.path("id").asLong() + "/handle"), Map.of("result", "WARN", "note", "욕설")), admin);
        assertThat(count("select count(*) from orbit.notifications where user_id = ? and title like '%경고%' and body like '%욕설%'", solo.id())).isEqualTo(1);

        assertThat(report(solo, "THREAD", thread, "SPAM", null)).isEqualTo(200);
        JsonNode chat = reportGroup(admin, "OPEN", "THREAD", thread);
        assertThat(chat.path("reports").get(0).path("evidence").size()).isEqualTo(2);
        ok(json(post("/api/market/admin/reports/" + chat.path("id").asLong() + "/handle"), Map.of("result", "DISMISS", "note", "평범한 문의예요")), admin);
        assertThat(ok(get("/api/market/reports/mine"), solo).get(0).path("status").asString()).isEqualTo("DISMISSED");
        assertThat(ok(get("/api/market/admin/actions"), admin).path("items").get(0).path("action").asString()).isEqualTo("DISMISS");
    }

    @Test
    void 나에_대한_신고는_신고한_사람이_가려지고_내가_처리할_수_없어요() throws Exception {
        Person admin = admin();
        long profile = personalProfile(admin);
        assertThat(report(client, "PROFILE", profile, "FAKE_ID", "김의뢰가 신고해요")).isEqualTo(200);
        JsonNode group = reportGroup(admin, "OPEN", "PROFILE", profile);
        assertThat(group.path("aboutMe").asBoolean()).isTrue();
        assertThat(group.path("reports").get(0).path("reporterName").asString()).isEqualTo("비공개");
        assertThat(group.path("reports").get(0).path("detail").isNull()).isTrue();
        assertThat(status(json(post("/api/market/admin/reports/" + group.path("id").asLong() + "/handle"),
                Map.of("result", "DISMISS", "note", "괜찮아요")), admin)).isEqualTo(400);

        // 대화방 신고는 내용에 신고한 사람 이름이 있어서 내용까지 가려요
        long thread = ok(json(post("/api/market/threads"), Map.of("profileId", profile, "body", "안녕하세요")), client).path("id").asLong();
        assertThat(report(client, "THREAD", thread, "ABUSE", null)).isEqualTo(200);
        JsonNode chat = reportGroup(admin, "OPEN", "THREAD", thread);
        assertThat(chat.path("aboutMe").asBoolean()).isTrue();
        assertThat(chat.path("reports").get(0).path("evidence").size()).isZero();
    }

    @Test
    void 관리자가_멈추거나_지우면_사진과_이유가_담긴_안내가_가고_지운_것은_사라져요() throws Exception {
        Person admin = admin();
        String photo = "/api/market/images/" + "a".repeat(32);
        long profile = personalProfile(solo);
        long service = publishService(profile);
        jdbc.update("update market.services set thumbnail_url = ? where id = ?", photo, service);
        String at = "/api/market/admin/services/" + service;
        Map<String, String> why = Map.of("reason", "허위 내용");
        assertThat(status(json(post(at + "/delete"), why), admin)).isEqualTo(409); // 멈춘 것만 지워요
        ok(json(post(at + "/stop"), why), admin);
        JsonNode notice = ok(get("/api/market/notices"), solo).get(0);
        assertThat(notice.path("action").asString()).isEqualTo("STOP");
        assertThat(notice.path("imageUrl").asString()).isEqualTo(photo);
        assertThat(notice.path("reason").asString()).isEqualTo("허위 내용");
        String mine = "/api/market/notices/" + notice.path("id").asLong();
        assertThat(count("select count(*) from orbit.notifications where user_id = ? and link_url = ?", solo.id(),
                "/market/products?notice=" + notice.path("id").asLong())).isEqualTo(1);
        assertThat(status(get(mine), client)).isEqualTo(404); // 남의 안내
        ok(post(mine + "/seen"), client);
        assertThat(ok(get("/api/market/notices"), solo)).hasSize(1);
        ok(post(mine + "/seen"), solo);
        assertThat(ok(get("/api/market/notices"), solo)).isEmpty();
        ok(get(mine), solo); // 본 뒤에도 알림에서 다시 열 수 있어요

        // 풀면 아직 안 본 안내는 뜨지 않아요
        ok(json(post(at + "/release"), why), admin);
        ok(json(post(at + "/stop"), why), admin);
        ok(json(post(at + "/release"), why), admin);
        assertThat(ok(get("/api/market/notices"), solo)).isEmpty();

        ok(json(post(at + "/stop"), why), admin);
        ok(json(post(at + "/delete"), why), admin);
        JsonNode left = ok(get("/api/market/notices"), solo);
        assertThat(left).hasSize(1);
        assertThat(left.get(0).path("action").asString()).isEqualTo("DELETE");
        assertThat(status(get("/api/market/services/" + service), solo)).isEqualTo(404);
        assertThat(ok(get("/api/market/services/mine"), solo)).isEmpty();
        assertThat(adminHas(admin, "services", service)).isFalse();
        assertThat(status(json(post(at + "/release"), why), admin)).isEqualTo(404);
        assertThat(status(json(patch("/api/market/services/" + service + "/status"), Map.of("status", "PUBLISHED")), solo)).isEqualTo(404);

        long request = createRequest("지울 의뢰");
        apply(request, profile, solo);
        ok(json(post("/api/market/admin/requests/" + request + "/stop"), why), admin);
        ok(json(post("/api/market/admin/requests/" + request + "/delete"), why), admin);
        assertThat(count("select count(*) from market.client_requests where id = ?", request)).isZero();
        assertThat(ok(get("/api/market/notices"), client).get(0).path("title").asString()).isEqualTo("지울 의뢰");
        assertThat(count("select count(*) from orbit.notifications where user_id = ? and body = '관리자가 의뢰를 내렸어요'", solo.id())).isEqualTo(1);
    }

    @Test
    void 숨긴_리뷰를_지우면_목록에서_빠지고_다시_쓸_수_없어요() throws Exception {
        Person admin = admin();
        long profile = personalProfile(solo);
        Contract c = buyService(profile);
        jdbc.update("insert into market.reviews (contract_id, client_id, profile_id, rating, content) values (?, ?, ?, 1, '욕설')",
                c.id(), client.id(), profile);
        long review = count("select id from market.reviews where contract_id = ?", c.id());
        String at = "/api/market/admin/reviews/" + review;
        Map<String, String> why = Map.of("reason", "욕설");
        assertThat(status(json(post(at + "/delete"), why), admin)).isEqualTo(409); // 숨긴 것만 지워요
        ok(json(post(at + "/hide"), why), admin);
        ok(json(post(at + "/delete"), why), admin);
        assertThat(adminHas(admin, "reviews", review)).isFalse();
        assertThat(status(json(post(at + "/show"), why), admin)).isEqualTo(404);
        JsonNode notices = ok(get("/api/market/notices"), client);
        assertThat(notices).hasSize(1);
        assertThat(notices.get(0).path("excerpt").asString()).isEqualTo("욕설");
        assertThat(count("select count(*) from market.reviews where id = ? and hidden", review)).isEqualTo(1);
        assertThat(count("select review_count from market.market_profile_stats where profile_id = ?", profile)).isZero();
    }

    @Test
    void 문의하면_관리자에게_숫자가_뜨고_답변하면_문의한_사람에게_뜨고_읽으면_사라져요() throws Exception {
        Person admin = admin();
        long before = ok(get("/api/market/admin/summary"), admin).path("openInquiries").asLong();
        Map<String, Object> form = Map.of("role", "WORKER", "category", "WITHDRAWAL", "title", "출금이 안 돼요", "body", "버튼이 안 눌려요");
        for (Map.Entry<String, Object> wrong : Map.<String, Object>of("role", "ADMIN", "category", "NOPE", "title", " ", "body", "가".repeat(2001),
                "images", List.of("https://evil.example/x.png")).entrySet()) {
            Map<String, Object> bad = new java.util.HashMap<>(form);
            bad.put(wrong.getKey(), wrong.getValue());
            assertThat(status(json(post("/api/market/inquiries"), bad), solo)).as(wrong.getKey()).isEqualTo(400);
        }
        long id = ok(json(post("/api/market/inquiries"), form), solo).asLong();
        assertThat(ok(get("/api/market/admin/summary"), admin).path("openInquiries").asLong()).isEqualTo(before + 1);
        assertThat(adminHas(admin, "inquiries?status=OPEN", id)).isTrue();
        assertThat(ok(get("/api/market/inquiries"), client)).isEmpty(); // 남의 문의는 안 보여요
        assertThat(ok(get("/api/market/inquiries/unread-count"), solo).path("count").asInt()).isZero();

        String answer = "/api/market/admin/inquiries/" + id + "/answer";
        assertThat(status(json(post(answer), Map.of("answer", " ")), admin)).isEqualTo(400);
        ok(json(post(answer), Map.of("answer", "계좌를 먼저 등록해 주세요")), admin);
        assertThat(status(json(post(answer), Map.of("answer", "또")), admin)).isEqualTo(409);
        assertThat(ok(get("/api/market/admin/summary"), admin).path("openInquiries").asLong()).isEqualTo(before);
        assertThat(adminHas(admin, "inquiries?status=ANSWERED", id)).isTrue();
        assertThat(one("select link_url from orbit.notifications where user_id = ? and title like '문의하신%'", solo.id()))
                .isEqualTo("/studio/inquiries?id=" + id);

        ok(post("/api/market/inquiries/" + id + "/read"), client); // 남이 읽어도 그대로
        assertThat(ok(get("/api/market/inquiries/unread-count"), solo).path("count").asInt()).isEqualTo(1);
        assertThat(ok(get("/api/market/inquiries"), solo).get(0).path("answer").asString()).isEqualTo("계좌를 먼저 등록해 주세요");
        ok(post("/api/market/inquiries/" + id + "/read"), solo);
        assertThat(ok(get("/api/market/inquiries/unread-count"), solo).path("count").asInt()).isZero();
    }

    private int report(Person who, String type, long id, String reason, String detail) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("targetType", type, "targetId", id, "reason", reason));
        body.put("detail", detail);
        return status(json(post("/api/market/reports"), body), who);
    }

    private JsonNode reportGroup(Person admin, String status, String type, long id) throws Exception {
        for (JsonNode row : ok(get("/api/market/admin/reports?status=" + status), admin).path("items")) {
            if (row.path("targetType").asString().equals(type) && row.path("targetId").asLong() == id) {
                return row;
            }
        }
        throw new AssertionError("신고가 목록에 없어요: " + type + " " + id);
    }

    private boolean adminHas(Person admin, String page, long id) throws Exception {
        for (JsonNode row : ok(get("/api/market/admin/" + page), admin).path("items")) {
            if (row.path("id").asLong() == id) {
                return true;
            }
        }
        return false;
    }

    private Person admin() {
        jdbc.update("insert into users (email, name) values (?, '관리자') on conflict do nothing", ADMIN_EMAIL);
        long id = count("select id from orbit.users where email = ?", ADMIN_EMAIL);
        jdbc.update("insert into market.market_terms_agreements (user_id, version) values (?, ?) on conflict do nothing", id,
                com.orbit.market.terms.MarketTermsService.VERSION);
        return new Person(id, ADMIN_EMAIL, tokens.issue(id).value());
    }

    // ── DB 확인 ──────────────────────────────────────────

    private void assertContract(long id, String status, String payMode, String source) {
        assertThat(jdbc.queryForMap("select status, pay_mode, source from market.contracts where id = ?", id))
                .containsEntry("status", status).containsEntry("pay_mode", payMode).containsEntry("source", source);
    }

    private void assertPayment(long contract, String status, int amount) {
        assertThat(jdbc.queryForMap("select status, amount from market.payments where contract_id = ?", contract))
                .containsEntry("status", status).containsEntry("amount", amount);
    }

    /** 외주 팀 공간: 팀장·팀원(의뢰인은 빼고)과 단계마다 할 일 */
    private long assertWorkspace(long contract, Person lead, List<Person> people, int steps) {
        long team = count("select workspace_team_id from market.contracts where id = ?", contract);
        assertThat(jdbc.queryForList("select user_id from orbit.team_members where team_id = ?", Long.class, team))
                .containsExactlyInAnyOrderElementsOf(people.stream().map(Person::id).toList());
        assertThat(count("select user_id from orbit.team_members where team_id = ? and role = 'LEADER'", team))
                .isEqualTo(lead.id());
        List<String> titles = jdbc.queryForList("select title from orbit.tasks where team_id = ?", String.class, team);
        for (int i = 1; i <= steps; i++) {
            String head = i + "단계 · ";
            assertThat(titles).anyMatch(t -> t.startsWith(head));
        }
        return team;
    }

    private List<Long> milestones(long contract) {
        return jdbc.queryForList("select id from market.milestones where contract_id = ? order by sort_order",
                Long.class, contract);
    }

    private long earned(long contract, Person who) {
        return count("""
                select coalesce(sum(r.amount), 0) from market.revenue_shares r
                  join market.settlements s on s.id = r.settlement_id
                 where s.contract_id = ? and r.user_id = ?
                """, contract, who.id());
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private Object one(String sql, Object... args) {
        return jdbc.queryForList(sql, Object.class, args).getFirst();
    }

    // ── 요청 도우미 ──────────────────────────────────────

    private Person user(String name) {
        String email = "mf-" + UUID.randomUUID() + "@x.com";
        long id = jdbc.queryForObject("insert into users (email, name) values (?, ?) returning id", Long.class,
                email, name);
        jdbc.update("insert into market.market_terms_agreements (user_id, version) values (?, ?)", id,
                com.orbit.market.terms.MarketTermsService.VERSION);
        return new Person(id, email, tokens.issue(id).value());
    }

    private AbstractMockHttpServletRequestBuilder<?> json(AbstractMockHttpServletRequestBuilder<?> request, Object body) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8));
    }

    /** 실패해야 하는 요청의 HTTP 상태 */
    private int status(AbstractMockHttpServletRequestBuilder<?> request, Person who) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + who.token());
        return MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse().getStatus();
    }

    /** 성공해야 하는 요청. data 를 돌려줘요 */
    private JsonNode ok(AbstractMockHttpServletRequestBuilder<?> request, Person who) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + who.token());
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isBetween(200, 299);
        return json.readTree(body).path("data");
    }
}

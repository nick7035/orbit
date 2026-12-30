package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.sql.DriverManager;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.TeamLookup;
import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 즐겨찾기와 일정을 따로 (V71): 일정에 넣은 장소는 지도에만 나오고, 즐겨찾기는 일정과 상관없이 남아요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_tripfav" DB 를 새로 만들어 써요 (돌릴 때마다 지우고 다시 만들어요).
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class TripFavoriteDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_tripfav";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    private static final String DAY = "2026-12-20";

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens jwt;
    @Autowired PlaceRepository places;
    @Autowired TripRepository trips;
    @Autowired TeamLookup teamLookup;
    @Autowired StorageService storage;
    @Autowired Clock clock;
    @Autowired KakaoLocalClient kakao;
    @Autowired TourApiClient tour;

    private final JsonMapper json = JsonMapper.builder().build();
    private long me;
    private long mate;
    private long outsider;
    private long team;

    private record Reply(int status, JsonNode body) {
        JsonNode data() {
            return body.path("data");
        }
    }

    private Reply call(MockHttpServletRequestBuilder request, long userId) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(userId).value());
        var response = mvc.perform(request).andReturn().getResponse();
        byte[] body = response.getContentAsByteArray();
        return new Reply(response.getStatus(), body.length == 0 ? null : json.readTree(body));
    }

    private JsonNode ok(MockHttpServletRequestBuilder request, long userId) throws Exception {
        Reply r = call(request, userId);
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
        return r.data();
    }

    private long user(String email, String name) {
        return jdbc.queryForObject("insert into users (email, name) values (?, ?) returning id", Long.class, email, name);
    }

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, teams restart identity cascade");
        me = user("me@x.com", "나");
        mate = user("mate@x.com", "짝꿍");
        outsider = user("out@x.com", "남");
        team = jdbc.queryForObject("insert into teams (name, template) values ('여행', 'TRAVEL') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER'), (?, ?, 'MEMBER')", team, me, team, mate);
    }

    // ── 도움 함수 ──

    private String url(String path) {
        return "/api/teams/" + team + "/trip" + path;
    }

    private static Map<String, Object> place(String externalId) {
        Map<String, Object> p = new HashMap<>();
        p.put("source", "KAKAO");
        p.put("externalId", externalId);
        p.put("kind", "SIGHT");
        p.put("name", "오죽헌 " + externalId);
        p.put("lat", 37.779);
        p.put("lng", 128.878);
        return p;
    }

    private static Map<String, Object> schedule(String start, Map<String, Object> place, Long placeId) {
        Map<String, Object> s = new HashMap<>();
        s.put("day", DAY);
        s.put("startTime", start);
        s.put("durationMinutes", 60);
        s.put("title", "구경");
        s.put("placeName", "오죽헌");
        s.put("place", place);
        s.put("placeId", placeId);
        return s;
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object value) {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(value));
    }

    private Reply postSchedule(String start, Map<String, Object> place) throws Exception {
        return call(body(post(url("/schedule")), schedule(start, place, null)), me);
    }

    private JsonNode addSchedule(String start, String externalId) throws Exception {
        Reply r = postSchedule(start, place(externalId));
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
        return r.data();
    }

    private void deleteSchedule(JsonNode item) throws Exception {
        ok(delete(url("/schedule/" + item.path("id").asLong())), me);
    }

    private void favorite(String externalId, long userId) throws Exception {
        ok(body(post(url("/places")), place(externalId)), userId);
    }

    private JsonNode favorites() throws Exception {
        return ok(get(url("/places")), me);
    }

    private JsonNode onMap() throws Exception {
        return ok(get(url("/places/map")), me);
    }

    private JsonNode scheduleList() throws Exception {
        return ok(get(url("/schedule")), me);
    }

    private int rows() {
        return jdbc.queryForObject("select count(*) from trip_places", Integer.class);
    }

    // ── 테스트 ──

    @Test
    void 일정에_추가하면_지도에만_나오고_즐겨찾기에는_안_들어가요() throws Exception {
        JsonNode item = addSchedule("10:00", "1");

        assertThat(favorites().size()).isZero();
        assertThat(onMap().size()).isEqualTo(1);
        assertThat(onMap().get(0).path("favorite").asBoolean()).isFalse();
        assertThat(ok(get(url("/dashboard")), me).path("placeCount").asInt()).isZero();
        assertThat(item.path("placeId").asLong()).isEqualTo(onMap().get(0).path("id").asLong());
    }

    @Test
    void 일정을_지우면_지도에서도_사라져요() throws Exception {
        deleteSchedule(addSchedule("10:00", "1"));

        assertThat(onMap().size()).isZero();
    }

    @Test
    void 같은_장소를_쓰는_다른_일정이_있으면_지도에_남아요() throws Exception {
        JsonNode first = addSchedule("10:00", "1");
        addSchedule("13:00", "1");

        deleteSchedule(first);

        assertThat(onMap().size()).isEqualTo(1);
    }

    @Test
    void 일정에_넣은_뒤_다시_즐겨찾기한_장소는_일정을_지워도_남아요() throws Exception {
        JsonNode item = addSchedule("10:00", "1");
        favorite("1", me);
        deleteSchedule(item);

        assertThat(onMap().size()).isEqualTo(1);
        assertThat(favorites().size()).isEqualTo(1);
    }

    @Test
    void 즐겨찾기에서_빼도_일정이_있으면_지도에_남아요() throws Exception {
        favorite("1", me);
        long placeId = addSchedule("10:00", "1").path("placeId").asLong();

        ok(delete(url("/places/" + placeId)), me);

        assertThat(favorites().size()).isZero();
        assertThat(onMap().size()).isEqualTo(1);
        assertThat(scheduleList().get(0).path("placeId").asLong()).isEqualTo(placeId);
    }

    @Test
    void 일정에만_있던_장소를_즐겨찾기하면_그_사람이_지금_저장한_것이_돼요() throws Exception {
        Map<String, Object> first = place("1");
        first.put("imageUrl", "https://tong.visitkorea.or.kr/a.jpg");
        postSchedule("10:00", first);
        Map<String, Object> renamed = place("1");
        renamed.put("name", "새 이름");

        ok(body(post(url("/places")), renamed), mate);

        assertThat(favorites().size()).isEqualTo(1);
        assertThat(favorites().get(0).path("savedByName").asString()).isEqualTo("짝꿍");
        assertThat(favorites().get(0).path("name").asString()).isEqualTo("새 이름");
        assertThat(favorites().get(0).path("imageUrl").asString()).isEqualTo("https://tong.visitkorea.or.kr/a.jpg");
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void 즐겨찾기인_장소를_일정에_넣으면_즐겨찾기에서_빠지고_지도에는_남아요() throws Exception {
        favorite("1", me);

        addSchedule("10:00", "1");

        assertThat(favorites().size()).isZero();
        assertThat(onMap().size()).isEqualTo(1);
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void 일정이_없는_즐겨찾기를_빼면_어디에도_안_보여요() throws Exception {
        favorite("1", me);

        ok(delete(url("/places/" + favorites().get(0).path("id").asLong())), me);

        assertThat(favorites().size()).isZero();
        assertThat(onMap().size()).isZero();
    }

    @Test
    void 지도에서_지우면_장소와_일정이_모두_지워져요() throws Exception {
        long placeId = addSchedule("10:00", "1").path("placeId").asLong();

        ok(delete(url("/places/" + placeId + "?withSchedule=true")), me);

        assertThat(rows()).isZero();
        assertThat(scheduleList().size()).isZero();
    }

    @Test
    void 시간이_겹쳐서_못_넣으면_장소도_남지_않아요() throws Exception {
        ok(body(post(url("/schedule")), schedule("10:00", null, null)), me);

        assertThat(postSchedule("10:30", place("1")).status()).isEqualTo(409);

        assertThat(rows()).isZero();
    }

    @Test
    void favorite_를_모르는_예전_코드가_넣은_장소는_즐겨찾기예요() throws Exception {
        jdbc.update("insert into trip_places (team_id, source, external_id, kind, name, saved_by) "
                + "values (?, 'KAKAO', '1', 'SIGHT', '오죽헌', ?)", team, me);

        assertThat(favorites().size()).isEqualTo(1);
        assertThat(favorites().get(0).path("favorite").asBoolean()).isTrue();
    }

    @Test
    void 칸이_없는_DB_에서는_예전처럼_동작해요() {
        jdbc.execute("alter table trip_places drop column favorite");
        try {
            PlaceRepository old = new PlaceRepository(jdbc, clock);
            PlaceDtos.SaveRequest a = request("1");
            PlaceDtos.SaveRequest b = request("2");

            assertThat(old.favoriteReady()).isFalse();
            old.save(team, me, a);
            old.save(team, mate, a); // 두 번 눌러도 하나
            long first = old.list(team).get(0).id();
            long second = old.saveForSchedule(team, me, b);
            assertThat(old.saveForSchedule(team, mate, a)).isEqualTo(first);
            assertThat(old.list(team)).extracting(PlaceDtos.Saved::id).containsExactlyInAnyOrder(first, second);
            assertThat(old.list(team)).allMatch(PlaceDtos.Saved::favorite);
            assertThat(old.listOnMap(team)).isEqualTo(old.list(team));
            assertThat(old.savedIds(team)).containsEntry("KAKAO:1", first).containsEntry("KAKAO:2", second);
            assertThat(old.count(team)).isEqualTo(2);
            old.unfavorite(team, second);
            assertThat(rows()).isEqualTo(1);

            TripService trip = new TripService(trips, old, teamLookup, storage, clock);
            PlaceService service = new PlaceService(trip, old, kakao, tour, clock, new PlaceLimiter());
            assertThat(trip.info(team, me).favoriteReady()).isFalse();
            long placeId = trip.addSchedule(team, me, new TripDtos.ScheduleRequest(LocalDate.parse(DAY),
                    LocalTime.of(10, 0), 60, "구경", "오죽헌", null, null, null, null, request("3"))).placeId();
            // 일정에 넣으면 즐겨찾기에도 보여요
            assertThat(service.saved(team, me)).extracting(PlaceDtos.Saved::id).contains(placeId);
            assertThat(service.onMap(team, me)).isEqualTo(service.saved(team, me));
            assertThat(trip.dashboard(team, me).placeCount()).isEqualTo(2);
            // 즐겨찾기에서 빼면 지워지고 일정의 장소 연결이 풀려요
            service.delete(team, me, placeId);
            assertThat(rows()).isEqualTo(1);
            assertThat(trip.schedule(team, me).get(0).placeId()).isNull();
        } finally {
            jdbc.execute("alter table trip_places add column if not exists favorite boolean not null default true");
        }
    }

    private static PlaceDtos.SaveRequest request(String externalId) {
        return new PlaceDtos.SaveRequest("KAKAO", externalId, "SIGHT", "장소 " + externalId, null, null, null, null,
                37.779, 128.878, null, null);
    }

    @Test
    void 장소_찾기의_별표에는_일정에만_쓰는_장소가_없어요() throws Exception {
        favorite("1", me);
        addSchedule("10:00", "2");

        assertThat(places.savedIds(team)).containsOnlyKeys("KAKAO:1");
    }

    @Test
    void 일정에서_장소_연결을_끊으면_지도에서_사라져요() throws Exception {
        JsonNode item = addSchedule("10:00", "1");

        ok(body(put(url("/schedule/" + item.path("id").asLong())), schedule("10:00", null, null)), me);

        assertThat(onMap().size()).isZero();
    }

    @Test
    void 일정에만_쓰는_장소를_그대로_두고_시간만_바꿀_수_있어요() throws Exception {
        JsonNode item = addSchedule("10:00", "1");
        long placeId = item.path("placeId").asLong();

        ok(body(put(url("/schedule/" + item.path("id").asLong())), schedule("14:00", null, placeId)), me);

        assertThat(onMap().size()).isEqualTo(1);
    }

    @Test
    void 이미_즐겨찾기인_장소를_다른_사람이_다시_저장해도_그대로예요() throws Exception {
        favorite("1", me);
        jdbc.update("update trip_places set created_at = now() - interval '1 day'");
        Map<String, Object> before = jdbc.queryForMap("select saved_by, created_at from trip_places");

        favorite("1", mate);

        assertThat(jdbc.queryForMap("select saved_by, created_at from trip_places")).isEqualTo(before);
    }

    @Test
    void 일정을_지워서_숨은_장소를_다시_일정에_넣을_수_있어요() throws Exception {
        deleteSchedule(addSchedule("10:00", "1"));

        addSchedule("10:00", "1");

        assertThat(onMap().size()).isEqualTo(1);
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void 일정을_지워서_숨은_장소를_즐겨찾기할_수_있어요() throws Exception {
        deleteSchedule(addSchedule("10:00", "1"));

        favorite("1", me);

        assertThat(favorites().size()).isEqualTo(1);
        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void 같은_숙소로_체크인과_체크아웃을_넣어도_장소는_하나예요() throws Exception {
        Map<String, Object> in = schedule("15:00", place("1"), null);
        in.put("kind", "CHECK_IN");
        Map<String, Object> out = schedule("11:00", place("1"), null);
        out.put("kind", "CHECK_OUT");

        ok(body(post(url("/schedule")), in), me);
        ok(body(post(url("/schedule")), out), me);

        assertThat(rows()).isEqualTo(1);
        assertThat(onMap().get(0).path("scheduleCount").asInt()).isEqualTo(2);
    }

    @Test
    void 좌표가_없거나_카카오가_아닌_장소는_거절하고_아무것도_안_남아요() throws Exception {
        Map<String, Object> noLat = place("1");
        noLat.put("lat", null);
        Map<String, Object> naver = place("2");
        naver.put("source", "NAVER");

        assertThat(postSchedule("10:00", noLat).status()).isEqualTo(400);
        assertThat(postSchedule("10:00", naver).status()).isEqualTo(400);

        assertThat(rows()).isZero();
        assertThat(scheduleList().size()).isZero();
    }

    @Test
    void 여행_정보가_즐겨찾기를_따로_쓸_수_있다고_알려_줘요() throws Exception {
        assertThat(ok(get(url("")), me).path("favoriteReady").asBoolean()).isTrue();
    }

    @Test
    void 다른_팀_사람은_지도_장소를_못_봐요() throws Exception {
        assertThat(call(get(url("/places/map")), outsider).status()).isEqualTo(403);
    }

    @Test
    void 예산을_안_보내면_그대로_두고_돌아오는_날은_마감일에도_적어요() throws Exception {
        Map<String, Object> info = new HashMap<>(Map.of("destination", "강릉", "startDate", "2026-12-20",
                "endDate", "2026-12-22", "budget", 500000));
        ok(body(put("/api/teams/" + team + "/trip"), info), me);
        assertThat(jdbc.queryForObject("select final_deadline from teams where id = ?", LocalDate.class, team))
                .isEqualTo(LocalDate.of(2026, 12, 22));

        info.remove("budget");
        info.put("endDate", "2026-12-23");
        assertThat(ok(body(put("/api/teams/" + team + "/trip"), info), me).path("budget").asLong()).isEqualTo(500000);
        assertThat(jdbc.queryForObject("select final_deadline from teams where id = ?", LocalDate.class, team))
                .isEqualTo(LocalDate.of(2026, 12, 23));

        info.put("budget", 0);
        info.remove("endDate");
        assertThat(ok(body(put("/api/teams/" + team + "/trip"), info), me).path("budget").asLong()).isZero();
        assertThat(jdbc.queryForObject("select final_deadline from teams where id = ?", LocalDate.class, team)).isNull();
    }

    // ── 함께 고치기 (실제 DB) ──

    @Test
    void 메모만_고치면_팀원이_바꾼_시간은_남고_지역만_바꾸면_날짜와_예산이_남아요() throws Exception {
        long id = ok(body(post("/api/teams/" + team + "/trip/schedule"),
                Map.of("day", DAY, "startTime", "10:00", "durationMinutes", 60, "title", "점심")), me).path("id").asLong();
        ok(body(patch("/api/teams/" + team + "/trip/schedule/" + id),
                Map.of("changed", java.util.List.of("startTime"), "value", Map.of("day", DAY, "startTime", "15:00", "title", "점심"))), mate);
        JsonNode memo = ok(body(patch("/api/teams/" + team + "/trip/schedule/" + id),
                Map.of("changed", java.util.List.of("memo"), "value", Map.of("day", DAY, "startTime", "10:00", "title", "점심", "memo", "예약함"))), me);
        assertThat(memo.path("startTime").asString()).startsWith("15:00");
        assertThat(memo.path("memo").asString()).isEqualTo("예약함");
        assertThat(memo.path("durationMinutes").asInt()).isEqualTo(60);

        ok(body(put("/api/teams/" + team + "/trip"), Map.of("startDate", DAY, "endDate", "2026-12-22", "budget", 500_000)), me);
        JsonNode info = ok(body(patch("/api/teams/" + team + "/trip/region"),
                Map.of("regionCode", "BUSAN", "destination", "부산")), me);
        assertThat(info.path("budget").asLong()).isEqualTo(500_000);
        assertThat(info.path("endDate").asString()).isEqualTo("2026-12-22");
        assertThat(info.path("destination").asString()).isEqualTo("부산");
        // 이미 정한 여행지는 바꾸지 않아요
        assertThat(ok(body(patch("/api/teams/" + team + "/trip/region"),
                Map.of("regionCode", "SEOUL", "destination", "서울")), me).path("destination").asString()).isEqualTo("부산");
    }

    @Test
    void 확인창에_없던_일정이_있으면_장소를_지우지_않아요() throws Exception {
        long placeId = places.saveForSchedule(team, me, request("1"));
        java.util.List<Long> ids = new java.util.ArrayList<>();
        for (String time : new String[] {"10:00", "12:00"}) {
            ids.add(ok(body(post("/api/teams/" + team + "/trip/schedule"), Map.of("day", DAY, "startTime", time,
                    "durationMinutes", 60, "title", "들르기", "placeId", placeId)), me).path("id").asLong());
        }
        String url = "/api/teams/" + team + "/trip/places/" + placeId + "?withSchedule=true&schedules=";
        assertThat(call(delete(url + ids.get(0)), me).status()).isEqualTo(409);
        assertThat(call(delete(url), me).status()).isEqualTo(409); // 일정이 없는 줄 알았을 때
        assertThat(rows()).isEqualTo(1);
        ok(delete(url + ids.get(1) + "," + ids.get(0)), me);
        assertThat(rows()).isZero();
        assertThat(trips.schedule(team)).isEmpty();
    }

    @Test
    void 여행_팀의_마감일은_여행_정보에서만_바뀌어요() throws Exception {
        ok(body(put("/api/teams/" + team + "/trip"), Map.of("startDate", DAY, "endDate", "2026-12-22")), me);
        ok(body(patch("/api/teams/" + team),
                Map.of("name", "새 이름", "finalDeadline", "2027-03-01")), me);
        assertThat(jdbc.queryForObject("select name || ' ' || final_deadline from teams where id = ?", String.class, team))
                .isEqualTo("새 이름 2026-12-22");
    }
}

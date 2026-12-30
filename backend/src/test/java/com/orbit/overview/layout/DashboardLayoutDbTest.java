package com.orbit.overview.layout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.ArrayList;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 대시보드 배치 저장을 진짜 DB 로 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class DashboardLayoutDbTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @MockitoSpyBean DashboardLayoutRepository repository;

    private final JsonMapper json = JsonMapper.builder().build();
    private long userId;
    private long teamId;
    private String token;

    private record Reply(int status, JsonNode body) {
        JsonNode data() {
            return body.path("data");
        }
    }

    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private long user() {
        return jdbc.queryForObject("insert into users (email, name) values (?, '이름') returning id",
                Long.class, "d" + (++sequence) + "@x.com");
    }

    @BeforeEach
    void setUp() throws Exception {
        userId = user();
        token = tokens.issue(userId).value();
        Reply team = call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/teams"),
                token, json.writeValueAsString(Map.of("name", "팀", "template", "DEV")));
        teamId = team.data().path("team").path("id").asLong();
        assertThat(teamId).isPositive();
    }

    private Reply call(MockHttpServletRequestBuilder request, String bearer, String body) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private Reply load() throws Exception {
        return call(get("/api/teams/" + teamId + "/dashboard-layout"), token, null);
    }

    private Reply saveRaw(String body) throws Exception {
        return call(put("/api/teams/" + teamId + "/dashboard-layout"), token, body);
    }

    private Reply save(int version, List<?> widgets) throws Exception {
        return saveRaw(json.writeValueAsString(
                Map.of("version", version, "layout", Map.of("v", 3, "widgets", widgets))));
    }

    private static Map<String, Object> widget(String type, Map<String, Object> cfg) {
        return Map.of("id", "w" + (++sequence), "type", type, "w", 4, "cfg", cfg);
    }

    @Test
    void 저장하고_다시_읽고_낡은_버전은_충돌이에요() throws Exception {
        Reply empty = load();
        assertThat(empty.status()).isEqualTo(200);
        assertThat(empty.data().path("available").asBoolean()).isTrue();
        assertThat(empty.data().path("layout").isNull()).isTrue();
        assertThat(empty.data().path("version").asInt(-1)).isZero();

        Reply saved = save(0, List.of(widget("sticky", Map.of("text", "회의록 😀")),
                widget("weather", Map.of("region", "서울", "nested", List.of(1, 2)))));
        assertThat(saved.status()).isEqualTo(200);
        assertThat(saved.data().path("conflict").asBoolean(true)).isFalse();
        assertThat(saved.data().path("version").asInt()).isEqualTo(1);
        assertThat(saved.data().path("layout").isNull()).isTrue();

        JsonNode widgets = load().data().path("layout").path("widgets");
        assertThat(widgets.get(0).path("cfg").path("text").asString()).isEqualTo("회의록 😀");
        // 모르는 종류의 위젯도 그대로 남아요
        assertThat(widgets.get(1).path("type").asString()).isEqualTo("weather");
        assertThat(widgets.get(1).path("cfg").path("region").asString()).isEqualTo("서울");
        assertThat(widgets.get(1).path("cfg").path("nested").size()).isEqualTo(2);

        Reply stale = save(0, List.of());
        assertThat(stale.status()).isEqualTo(200);
        assertThat(stale.data().path("conflict").asBoolean()).isTrue();
        assertThat(stale.data().path("version").asInt()).isEqualTo(1);
        assertThat(stale.data().path("layout").path("widgets").size()).isEqualTo(2);
        assertThat(load().data().path("layout").path("widgets").size()).isEqualTo(2);
    }

    @Test
    void 팀원이_아니면_403_없는_팀은_404() throws Exception {
        String other = tokens.issue(user()).value();
        assertThat(call(get("/api/teams/" + teamId + "/dashboard-layout"), other, null).status()).isEqualTo(403);
        assertThat(call(put("/api/teams/" + teamId + "/dashboard-layout"), other, "{}").status()).isEqualTo(403);
        assertThat(call(get("/api/teams/987654321/dashboard-layout"), token, null).status()).isEqualTo(404);
        assertThat(call(put("/api/teams/987654321/dashboard-layout"), token,
                "{\"version\":0,\"layout\":{\"widgets\":[]}}").status()).isEqualTo(404);
    }

    @Test
    void 저장하는_사이_팀에서_빠지면_403() throws Exception {
        assertThat(save(0, List.of()).status()).isEqualTo(200);
        org.mockito.Mockito.doAnswer(call -> {
            jdbc.update("delete from team_members where team_id = ? and user_id = ?", teamId, userId);
            return call.callRealMethod();
        }).when(repository).update(org.mockito.ArgumentMatchers.eq(teamId), org.mockito.ArgumentMatchers.eq(userId),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyInt());

        Reply reply = save(1, List.of());

        assertThat(reply.status()).isEqualTo(403);
        assertThat(reply.body().path("error").path("code").asString()).isEqualTo("NOT_TEAM_MEMBER");
    }

    @Test
    void 너무_크거나_형식이_틀리면_400() throws Exception {
        List<Object> many = new ArrayList<>();
        for (int i = 0; i < 41; i++) {
            many.add(widget("clock", Map.of()));
        }
        String[] bad = {
                "{\"version\":0,\"layout\":{\"widgets\":[]},\"pad\":\"" + "a".repeat(70_000) + "\"}",
                // 70,000 바이트 안이지만 정리 뒤 65,536 바이트를 넘어요 (한글은 3바이트)
                json.writeValueAsString(Map.of("version", 0, "layout",
                        Map.of("widgets", List.of(widget("sticky", Map.of("text", "가".repeat(22_000))))))),
                "{\"version\":0,\"layout\":{\"widgets\":{}}}",
                json.writeValueAsString(Map.of("version", 0, "layout", Map.of("widgets", many))),
                "{\"version\":-1,\"layout\":{\"widgets\":[]}}",
                "{\"layout\":{\"widgets\":[]}}",
                "{\"version\":\"0\",\"layout\":{\"widgets\":[]}}",
                "{\"version\":0.5,\"layout\":{\"widgets\":[]}}",
                "{\"version\":0,\"layout\":[]}",
                "[]", "null", "{", "\"x\"",
                "{\"version\":0,\"layout\":{\"widgets\":[{\"type\":\"sticky\",\"cfg\":{\"text\":\"a\\ud800b\"}}]}}",
                "{\"version\":0,\"layout\":{\"widgets\":[],\"\\udc00\":1}}",
                // 칸 이름에 널 문자를 끼워 위젯 개수 검사를 피하려는 경우
                "{\"version\":0,\"layout\":{\"widgets\":[],\"wid\\u0000gets\":" + json.writeValueAsString(many) + "}}",
                // 널 문자를 지우면 이름이 겹쳐요
                "{\"version\":0,\"layout\":{\"widgets\":[],\"a\":1,\"a\\u0000\":2}}",
        };
        for (String body : bad) {
            Reply reply = saveRaw(body);
            assertThat(reply.status()).as(body.substring(0, Math.min(80, body.length()))).isEqualTo(400);
        }
        assertThat(load().data().path("version").asInt()).isZero();
    }

    @Test
    void 바로가기는_웹_주소만_20개까지_남아요() throws Exception {
        List<Object> items = new ArrayList<>();
        for (String url : new String[] {"JaVaScRiPt:alert(1)", "java\tscript:1", "data:text/html,x", "https:alert(1)",
                "http:///x", "https://a.com/\u0001", "https://a.com/ b", "https://a.com/" + "x".repeat(500)}) {
            items.add(Map.of("label", "나쁜", "url", url));
        }
        items.add("https://not-an-object.com");
        items.add(Map.of("label", "노션".repeat(30), "url", "https://www.notion.so/회의록-123", "extra", "x"));
        for (int i = 0; i < 24; i++) {
            items.add(Map.of("url", "http://example.com/" + i));
        }

        assertThat(save(0, List.of(widget("links", Map.of("team", true, "items", items)),
                widget("links", Map.of("items", "nope")))).status()).isEqualTo(200);

        JsonNode widgets = load().data().path("layout").path("widgets");
        JsonNode kept = widgets.get(0).path("cfg").path("items");
        assertThat(kept.size()).isEqualTo(20);
        assertThat(kept.get(0).path("url").asString()).isEqualTo("https://www.notion.so/회의록-123");
        assertThat(kept.get(0).path("label").asString()).hasSize(40);
        assertThat(kept.get(0).has("extra")).isFalse();
        assertThat(kept.get(1).path("url").asString()).isEqualTo("http://example.com/0");
        assertThat(widgets.get(0).path("cfg").path("team").asBoolean()).isTrue();
        assertThat(widgets.get(1).path("cfg").path("items").size()).isZero();
    }

    @Test
    void 널_문자는_지우고_저장해요() throws Exception {
        assertThat(saveRaw("{\"version\":0,\"layout\":{\"widgets\":[{\"type\":\"sticky\","
                + "\"cfg\":{\"text\":\"a\\u0000b\",\"k\\u0000ey\":1}}]}}").status()).isEqualTo(200);

        JsonNode cfg = load().data().path("layout").path("widgets").get(0).path("cfg");
        assertThat(cfg.path("text").asString()).isEqualTo("ab");
        assertThat(cfg.has("key")).isTrue();
    }

    @Test
    void 널_문자로_이름을_숨겨도_바로가기는_걸러져요() throws Exception {
        String js = "javascript:alert(1)";
        String ok = "https://ok.com/a";
        String body = "{\"version\":0,\"layout\":{\"widgets\":["
                + "{\"type\":\"lin\\u0000ks\",\"cfg\":{\"items\":[{\"url\":\"" + js + "\"},{\"url\":\"" + ok + "\"}]}},"
                + "{\"type\":\"links\",\"cfg\":{\"it\\u0000ems\":[{\"url\":\"" + js + "\"},{\"url\":\"" + ok + "\"}]}},"
                + "{\"type\":\"links\",\"cfg\":{\"items\":[{\"ur\\u0000l\":\"" + js + "\"},{\"url\":\"" + ok + "\"}]}}"
                + "]}}";
        assertThat(saveRaw(body).status()).isEqualTo(200);

        JsonNode widgets = load().data().path("layout").path("widgets");
        for (int i = 0; i < 3; i++) {
            JsonNode items = widgets.get(i).path("cfg").path("items");
            assertThat(items.toString()).as("위젯 " + i).doesNotContain("javascript");
            assertThat(items.size()).as("위젯 " + i).isEqualTo(1);
        }
    }

    @Test
    void 방향_바꾸는_글자가_든_주소는_빠져요() throws Exception {
        List<Object> items = List.of(Map.of("url", "https://a.com/‮exe.txt"),
                Map.of("url", "https://b.com/⁦x"), Map.of("url", "https://c.com/"));
        assertThat(save(0, List.of(widget("links", Map.of("items", items)))).status()).isEqualTo(200);

        JsonNode kept = load().data().path("layout").path("widgets").get(0).path("cfg").path("items");
        assertThat(kept.size()).isEqualTo(1);
        assertThat(kept.get(0).path("url").asString()).isEqualTo("https://c.com/");
    }
}

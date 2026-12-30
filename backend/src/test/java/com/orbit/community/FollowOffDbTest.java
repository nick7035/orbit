package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import java.sql.DriverManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import com.orbit.common.auth.UserTokens;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V76 까지만 실행하고 V77(따라 만들기)은 아직 없는 DB: 커뮤니티는 503, 팀 목록 · 팀 만들기는 그대로예요.
 * (공용 DB 에 V77 을 넣기 전, 새 코드로 서버를 켠 상태)
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_v76follow" DB 를 새로 만들어 쓰고 끝나면 지워요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        // 옛 DB 에는 나중에 생긴 칸(V96 content_hash 등)이 없어서, 켤 때 칸이 다 있는지 보는 검사는 꺼요
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=true", "spring.flyway.target=76", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class FollowOffDbTest {

    private static String adminUrl;
    private static String dbName;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        int slash = base.lastIndexOf('/');
        int query = base.indexOf('?', slash);
        String prefix = base.substring(0, slash + 1);
        String suffix = query < 0 ? "" : base.substring(query);
        dbName = (query < 0 ? base.substring(slash + 1) : base.substring(slash + 1, query)) + "_v76follow";
        adminUrl = base;
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + dbName + " with (force)");
            statement.execute("create database " + dbName);
        }
        registry.add("spring.datasource.url", () -> prefix + dbName + suffix);
    }

    @AfterAll
    static void dropDatabase() throws Exception {
        try (var connection = DriverManager.getConnection(adminUrl, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + dbName + " with (force)");
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;

    private final JsonMapper json = JsonMapper.builder().build();

    private record Reply(int status, JsonNode body) {
    }

    private Reply send(AbstractMockHttpServletRequestBuilder<?> request, String bearer) throws Exception {
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        }
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    @Test
    void V77_전에는_커뮤니티와_개인_공간만_503_팀은_그대로() throws Exception {
        long id = jdbc.queryForObject("insert into users (email, name) values ('off77@x.com', '이름') returning id", Long.class);
        String token = tokens.issue(id).value();

        for (var request : java.util.List.<AbstractMockHttpServletRequestBuilder<?>>of(
                get("/api/community/recipes/1"),
                get("/api/community/recipes?sort=weekly"),
                get("/api/community/recipes/1/follow"),
                get("/api/community/recipes/1/start-bundle"),
                post("/api/community/recipes/1/follow").contentType(MediaType.APPLICATION_JSON).content("{}"),
                post("/api/teams/personal"))) {
            Reply reply = send(request, token);
            assertThat(reply.status()).isEqualTo(503);
            assertThat(reply.body().path("error").path("code").asString()).isEqualTo("COMMUNITY_NOT_READY");
        }

        // 보통 팀 만들기 · 내 팀 목록 · 팀 상세는 personal 칸 없이도 돼요 (모두 false)
        Reply created = send(post("/api/teams").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"보통 팀\",\"template\":\"DEV\"}"), token);
        assertThat(created.status()).isEqualTo(201);
        long teamId = created.body().path("data").path("team").path("id").asLong();
        assertThat(created.body().path("data").path("team").path("personal").asBoolean()).isFalse();

        Reply teams = send(get("/api/teams"), token);
        assertThat(teams.status()).isEqualTo(200);
        assertThat(teams.body().path("data").size()).isEqualTo(1);
        assertThat(teams.body().path("data").get(0).path("personal").asBoolean()).isFalse();

        Reply mine = send(get("/api/users/me/teams"), token);
        assertThat(mine.status()).isEqualTo(200);
        assertThat(mine.body().path("data").get(0).path("personal").asBoolean()).isFalse();

        assertThat(send(get("/api/teams/" + teamId), token).status()).isEqualTo(200);
    }
}

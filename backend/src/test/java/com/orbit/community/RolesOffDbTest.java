package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.DriverManager;
import java.util.List;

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
 * V87 까지만 실행해서 역할 표(V88)만 없는 DB: 서버는 켜지고 커뮤니티 API 만 503 이에요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_v87roles" DB 를 새로 만들어 쓰고 끝나면 지워요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        // 옛 DB 에는 나중에 생긴 칸(V96 content_hash 등)이 없어서, 켤 때 칸이 다 있는지 보는 검사는 꺼요
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=true", "spring.flyway.target=87", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class RolesOffDbTest {

    private static String adminUrl;
    private static String dbName;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        int slash = base.lastIndexOf('/');
        int query = base.indexOf('?', slash);
        String prefix = base.substring(0, slash + 1);
        String suffix = query < 0 ? "" : base.substring(query);
        dbName = (query < 0 ? base.substring(slash + 1) : base.substring(slash + 1, query)) + "_v87roles";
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
    void 역할_표만_없어도_커뮤니티는_503() throws Exception {
        long id = jdbc.queryForObject("insert into users (email, name) values ('roles-off@x.com', '이름') returning id",
                Long.class);
        String token = tokens.issue(id).value();
        // V90 의 카테고리 칸은 손으로 더해서 "역할 표만 없을 때"라는 뜻을 지켜요
        jdbc.execute("alter table community.recipes add column category varchar(20)");
        assertThat(jdbc.queryForObject("select to_regclass('community.recipe_setup_reviews') is not null", Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForObject("select to_regclass('community.recipe_roles') is null", Boolean.class)).isTrue();
        for (var request : List.of(get("/api/community/recipes"), get("/api/community/recipes/1"),
                post("/api/community/recipes").contentType(MediaType.APPLICATION_JSON).content("{}"))) {
            Reply reply = send(request, token);
            assertThat(reply.status()).isEqualTo(503);
            assertThat(reply.body().path("error").path("code").asString()).isEqualTo("COMMUNITY_NOT_READY");
        }
        assertThat(send(get("/api/users/me"), token).status()).isEqualTo(200);
    }
}

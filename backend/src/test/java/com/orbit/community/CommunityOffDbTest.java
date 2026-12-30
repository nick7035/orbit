package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V74 까지만 실행하고 V75(설정 확인)는 아직 없는 DB: 서버는 켜지고 커뮤니티 API 만 503 이에요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_v74community" DB 를 새로 만들어 쓰고 끝나면 지워요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        // 옛 DB 에는 나중에 생긴 칸(V96 content_hash 등)이 없어서, 켤 때 칸이 다 있는지 보는 검사는 꺼요
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=true", "spring.flyway.target=74", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class CommunityOffDbTest {

    private static String adminUrl;
    private static String dbName;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        int slash = base.lastIndexOf('/');
        int query = base.indexOf('?', slash);
        String prefix = base.substring(0, slash + 1);
        String suffix = query < 0 ? "" : base.substring(query);
        dbName = (query < 0 ? base.substring(slash + 1) : base.substring(slash + 1, query)) + "_v74community";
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
    void V75_전에는_커뮤니티만_503() throws Exception {
        long id = jdbc.queryForObject("insert into users (email, name) values ('off@x.com', '이름') returning id", Long.class);
        String token = tokens.issue(id).value();
        String base = "/api/community";

        List<AbstractMockHttpServletRequestBuilder<?>> requests = List.of(
                get(base + "/recipes"),
                get(base + "/recipes/1"),
                get(base + "/og"),
                get(base + "/og/recipes/1"),
                post(base + "/recipes").contentType(MediaType.APPLICATION_JSON).content("{}"),
                put(base + "/recipes/1").contentType(MediaType.APPLICATION_JSON).content("{}"),
                delete(base + "/recipes/1"),
                put(base + "/recipes/1/like"),
                delete(base + "/recipes/1/like"),
                put(base + "/recipes/1/save"),
                delete(base + "/recipes/1/save"),
                get(base + "/recipes/1/comments"),
                post(base + "/recipes/1/comments").contentType(MediaType.APPLICATION_JSON).content("{}"),
                delete(base + "/comments/1"),
                multipart(base + "/images").file(new MockMultipartFile("file", "a.png", "image/png", new byte[] {1})),
                get(base + "/images/" + "a".repeat(32)),
                post(base + "/secret-check").contentType(MediaType.APPLICATION_JSON).content("{}"),
                post(base + "/ai-check").contentType(MediaType.APPLICATION_JSON).content("{}"),
                post(base + "/admin/recipes/1/setups/" + "a".repeat(64) + "/ai-opinion?position=1"),
                get(base + "/profiles"),
                get(base + "/profiles/recipes"),
                get(base + "/profiles/results"),
                put(base + "/me/avatar").contentType(MediaType.APPLICATION_JSON).content("{}"),
                get(base + "/me"),
                put(base + "/me").contentType(MediaType.APPLICATION_JSON).content("{}"),
                get(base + "/me/recipes"),
                get(base + "/me/saved"),
                put(base + "/profiles/follow"),
                delete(base + "/profiles/follow"),
                get(base + "/me/following"),
                get(base + "/me/notifications"),
                get(base + "/me/notifications/unread"),
                put(base + "/me/notifications/1/read"),
                put(base + "/me/notifications/read?upTo=1"),
                get(base + "/import/teams"),
                get(base + "/import?teamId=1"),
                post(base + "/recipes/1/report").contentType(MediaType.APPLICATION_JSON).content("{}"),
                post(base + "/comments/1/report").contentType(MediaType.APPLICATION_JSON).content("{}"),
                get(base + "/admin/reports"),
                put(base + "/admin/recipes/1/hidden"),
                delete(base + "/admin/recipes/1/hidden"),
                put(base + "/admin/comments/1/hidden"),
                delete(base + "/admin/comments/1/hidden"),
                post(base + "/admin/recipes/1/dismiss"),
                post(base + "/admin/comments/1/dismiss"),
                get(base + "/admin/setups"),
                put(base + "/admin/recipes/1/setups/" + "a".repeat(64) + "/review")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"));
        for (var request : requests) {
            Reply reply = send(request, token);
            assertThat(reply.status()).isEqualTo(503);
            assertThat(reply.body().path("error").path("code").asString()).isEqualTo("COMMUNITY_NOT_READY");
        }
        // 로그인하지 않아도 같아요. 다른 기능은 그대로예요
        assertThat(send(get(base + "/recipes"), null).status()).isEqualTo(503);
        assertThat(send(get("/api/users/me"), token).status()).isEqualTo(200);
    }
}

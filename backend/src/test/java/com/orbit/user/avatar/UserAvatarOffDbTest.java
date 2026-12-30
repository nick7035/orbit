package com.orbit.user.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;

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
 * V51 을 아직 실행하지 않은 DB: 사진 올리기만 "준비 중" 안내로 막고, 기본 이미지·지우기·목록은 돼요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_v48avatar" DB 를 새로 만들어 쓰고 끝나면 지워요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        // 옛 DB 에는 나중에 생긴 칸(V96 content_hash 등)이 없어서, 켤 때 칸이 다 있는지 보는 검사는 꺼요
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=true", "spring.flyway.target=48", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class UserAvatarOffDbTest {

    private static String adminUrl;
    private static String dbName;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        int slash = base.lastIndexOf('/');
        int query = base.indexOf('?', slash);
        String prefix = base.substring(0, slash + 1);
        String suffix = query < 0 ? "" : base.substring(query);
        dbName = (query < 0 ? base.substring(slash + 1) : base.substring(slash + 1, query)) + "_v48avatar";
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
    void V51_전에는_올리기만_막히고_나머지는_돼요() throws Exception {
        long id = jdbc.queryForObject("insert into users (email, name) values ('off@x.com', '이름') returning id", Long.class);
        String token = tokens.issue(id).value();

        Reply upload = send(multipart("/api/users/me/avatar")
                .file(new MockMultipartFile("file", "a.png", "image/png", new byte[] {1, 2, 3})), token);
        assertThat(upload.status()).isEqualTo(400);
        assertThat(upload.body().path("error").path("message").asString()).contains("준비 중");

        Reply preset = send(put("/api/users/me/avatar").contentType(MediaType.APPLICATION_JSON)
                .content("{\"preset\":\"panda\"}".getBytes(StandardCharsets.UTF_8)), token);
        assertThat(preset.status()).isEqualTo(200);
        assertThat(preset.body().path("data").path("avatarUrl").asString()).isEqualTo("/avatars/panda.svg");

        Reply list = send(get("/api/users/me/avatars"), token);
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().path("data")).hasSize(1);

        // 사진 보기는 로그인 없이 열리는 주소예요
        assertThat(send(get("/api/users/avatars/" + "a".repeat(32)), null).status()).isEqualTo(404);

        Reply removed = send(delete("/api/users/me/avatar"), token);
        assertThat(removed.status()).isEqualTo(200);
        assertThat(removed.body().path("data").path("avatarUrl").isNull()).isTrue();
    }
}

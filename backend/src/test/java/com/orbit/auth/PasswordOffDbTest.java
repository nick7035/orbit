package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;
import com.orbit.common.mail.OrbitMailer;
import com.orbit.common.realtime.ServerNotice;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V41 을 아직 실행하지 않은 DB: 로그인은 지금처럼, 비밀번호는 바뀌지만 다른 로그인은 안 끊겨요. 실행하면 재시작 없이 켜져요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_v38" DB 를 새로 만들어 써요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        // 옛 DB 에는 나중에 생긴 칸(V96 content_hash 등)이 없어서, 켤 때 칸이 다 있는지 보는 검사는 꺼요
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=true", "spring.flyway.target=38", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class PasswordOffDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_v38";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @MockitoBean OrbitMailer mailer;

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, String> codes = new ConcurrentHashMap<>();

    private record Reply(int status, JsonNode body) {
    }

    private Reply call(MockHttpServletRequestBuilder request, String token, Map<String, ?> content) throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (content != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(content));
        }
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private String login(String password) throws Exception {
        Reply reply = call(post("/api/auth/login"), null, Map.of("email", "off@x.com", "password", password));
        assertThat(reply.status()).isEqualTo(200);
        return reply.body().path("data").path("accessToken").asString();
    }

    private int me(String token) throws Exception {
        return call(get("/api/users/me"), token, null).status();
    }

    private Reply change(String token, String current, String next) throws Exception {
        return call(patch("/api/users/me/password"), token, Map.of("currentPassword", current, "newPassword", next));
    }

    @Test
    void V41_전에는_안_끊기고_실행하면_켜져요() throws Exception {
        doAnswer(i -> codes.put(i.getArgument(0), i.getArgument(3)))
                .when(mailer).sendCode(anyString(), anyString(), anyString(), anyString());
        jdbc.update("insert into users (email, password_hash, name) values ('off@x.com', ?, '이름')",
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode("Example74!"));
        String first = login("Example74!");
        assertThat(me(first)).isEqualTo(200);

        Reply changed = change(first, "Example74!", "orbit5678!");
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.body().path("data").path("sessionsRevoked").asBoolean(true)).isFalse();
        assertThat(me(first)).isEqualTo(200);

        call(post("/api/auth/password-reset/code"), null, Map.of("email", "off@x.com"));
        assertThat(call(post("/api/auth/password-reset"), null,
                Map.of("email", "off@x.com", "code", codes.get("off@x.com"), "newPassword", "orbit9999!")).status())
                .isEqualTo(200);
        assertThat(me(first)).isEqualTo(200);
        String second = login("orbit9999!");

        jdbc.execute(new ClassPathResource("db/migration/V41__token_version.sql").getContentAsString(StandardCharsets.UTF_8));
        assertThat(tokens.ready()).isFalse(); // 방금 확인해서 1분 동안은 다시 보지 않아요
        // 칸이 있는 다른 서버의 알림이 오면 바로 다시 확인해요
        context.publishEvent(new ServerNotice("token-revoked", Map.of("userId", 999_999, "version", 1)));
        assertThat(tokens.ready()).isTrue();

        assertThat(me(second)).isEqualTo(200); // 켜져도 지금 로그인은 그대로 (버전 0)
        Reply again = change(second, "orbit9999!", "orbit0000!");
        assertThat(again.body().path("data").path("sessionsRevoked").asBoolean()).isTrue();
        assertThat(me(second)).isEqualTo(401);
        assertThat(me(first)).isEqualTo(401);
    }
}

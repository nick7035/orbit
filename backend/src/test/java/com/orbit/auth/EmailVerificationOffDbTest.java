package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Map;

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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V38 을 아직 실행하지 않은 DB 에서도 가입·내 정보가 지금처럼 되는지, 실행하면 재시작 없이 켜지는지.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_v34" DB 를 새로 만들어 써요 (돌릴 때마다 지우고 다시 만들어요).
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        // 옛 DB 에는 나중에 생긴 칸(V96 content_hash 등)이 없어서, 켤 때 칸이 다 있는지 보는 검사는 꺼요
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=true", "spring.flyway.target=34", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class EmailVerificationOffDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_v34";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens jwt;
    @Autowired EmailVerificationRepository repository;

    private final JsonMapper json = JsonMapper.builder().build();

    private record Reply(int status, JsonNode body) {
    }

    private Reply call(MockHttpServletRequestBuilder request, Long userId, Map<String, ?> content) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        if (userId != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(userId).value());
        }
        if (content != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(content));
        }
        var response = mvc.perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private boolean enabled() throws Exception {
        return call(get("/api/auth/email-verification"), null, null).body().path("data").path("enabled").asBoolean(true);
    }

    private long id(String email) {
        return jdbc.queryForObject("select id from users where email = ?", Long.class, email);
    }

    private Boolean verified(String email) {
        return jdbc.queryForObject("select email_verified_at is not null from users where email = ?", Boolean.class, email);
    }

    @Test
    void V38_전에는_지금처럼_가입하고_실행하면_켜지면서_소셜_회원만_인증돼요() throws Exception {
        assertThat(enabled()).isFalse();
        assertThat(call(post("/api/users/signup"), null,
                Map.of("email", "pw@x.com", "password", "Example74!", "name", "이름")).status()).isEqualTo(201);
        assertThat(call(post("/api/auth/email-code"), null, Map.of("email", "new@x.com"))
                .body().path("error").path("code").asString("")).isEqualTo("EMAIL_VERIFICATION_NOT_READY");
        Reply me = call(get("/api/users/me"), id("pw@x.com"), null);
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.body().path("data").path("emailVerified").isNull()).isTrue();

        for (String email : new String[] {"social@x.com", "github_1@users.noreply.github.com", "kakao_1@kakao.orbit.local"}) {
            jdbc.update("insert into users (email, name) values (?, '이름')", email);
        }
        jdbc.execute(new ClassPathResource("db/migration/V38__email_verification.sql")
                .getContentAsString(StandardCharsets.UTF_8));
        ReflectionTestUtils.setField(repository, "checkedAt", 0L); // 1분 지난 것처럼

        assertThat(enabled()).isTrue();
        assertThat(verified("social@x.com")).isTrue();
        assertThat(verified("pw@x.com")).isFalse();
        assertThat(verified("github_1@users.noreply.github.com")).isFalse();
        assertThat(verified("kakao_1@kakao.orbit.local")).isFalse();
    }
}

package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로그인 안 한 커뮤니티 요청의 주소별 제한을 진짜 Tomcat 으로 확인해요 (한도 5).
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=5"
})
class CommunityAnonLimitDbTest {

    @Value("${local.server.port}") int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private HttpResponse<String> get(String path, String from, String authorization) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (from != null) {
            request.header("X-Forwarded-For", from);
        }
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String address() {
        return "203.0.113." + (1 + (++sequence % 250));
    }

    private String token() {
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, '이름', ?) returning id",
                Long.class, "anon-limit-" + (++sequence) + "@x.com", "n" + sequence);
        return tokens.issue(id).value();
    }

    @Test
    void 같은_주소는_5번까지_200_6번째는_429_와_Retry_After() throws Exception {
        String from = address();
        for (int i = 0; i < 5; i++) {
            assertThat(get("/api/community/recipes", from, null).statusCode()).isEqualTo(200);
        }
        HttpResponse<String> limited = get("/api/community/recipes", from, null);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).contains("60");
        JsonNode body = json.readTree(limited.body());
        assertThat(body.path("error").path("code").asString()).isEqualTo("COMMUNITY_RATE_LIMITED");

        // 다른 주소는 따로 세요
        assertThat(get("/api/community/recipes", "198.51.100.77", null).statusCode()).isEqualTo(200);
    }

    @Test
    void 시작_묶음에도_로그인_없는_요청_제한이_걸려요() throws Exception {
        String from = address();
        for (int i = 0; i < 5; i++) {
            assertThat(get("/api/community/recipes/999999999/start-bundle", from, null).statusCode()).isEqualTo(404);
        }
        HttpResponse<String> limited = get("/api/community/recipes/999999999/start-bundle", from, null);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).contains("60");
    }

    @Test
    void 유효한_출입증은_6번째도_200() throws Exception {
        String from = address();
        String token = token();
        for (int i = 0; i < 8; i++) {
            assertThat(get("/api/community/recipes", from, "Bearer " + token).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void 사진_보기는_출입증이_있어도_세요() throws Exception {
        String from = address();
        String token = token();
        for (int i = 0; i < 5; i++) {
            assertThat(get("/api/community/images/999999999", from, "Bearer " + token).statusCode())
                    .isNotEqualTo(429);
        }
        assertThat(get("/api/community/images/999999999", from, "Bearer " + token).statusCode()).isEqualTo(429);
    }

    @Test
    void 가짜_출입증은_한도_전에는_401_뒤에는_429() throws Exception {
        String from = address();
        for (int i = 0; i < 5; i++) {
            assertThat(get("/api/community/recipes", from, "Bearer x").statusCode()).isEqualTo(401);
        }
        assertThat(get("/api/community/recipes", from, "Bearer x").statusCode()).isEqualTo(429);
    }
}

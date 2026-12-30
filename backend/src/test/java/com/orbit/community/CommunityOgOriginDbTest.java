package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 공개 주소를 비웠을 때 요청(Host · X-Forwarded-Proto)으로 만든 절대 주소를 진짜 Tomcat 으로 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0", "orbit.public-url="
})
class CommunityOgOriginDbTest {

    @Value("${local.server.port}") int port;
    @Autowired JdbcTemplate jdbc;

    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private long recipe() {
        long n = ++sequence;
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, '이름', ?) returning id",
                Long.class, "og-origin-" + n + "@x.com", "o" + n);
        jdbc.update("insert into community.community_profiles (user_id, nickname) values (?, ?)", id, "origin" + n);
        return jdbc.queryForObject("insert into community.recipes (author_id, title, tools, models) "
                + "values (?, '주소 시험', array['T'], array['M']) returning id", Long.class, id);
    }

    /** HttpClient 는 Host 헤더를 마음대로 못 바꾸니 소켓으로 직접 보내요 */
    private String raw(String path, String host, String proto) throws Exception {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            StringBuilder request = new StringBuilder("GET " + path + " HTTP/1.1\r\n");
            if (host != null) {
                request.append("Host: ").append(host).append("\r\n");
            }
            if (proto != null) {
                request.append("X-Forwarded-Proto: ").append(proto).append("\r\n");
            }
            request.append("Connection: close\r\n\r\n");
            socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void Host_와_X_Forwarded_Proto_로_주소를_만들어요() throws Exception {
        long id = recipe();
        String reply = raw("/api/community/og/recipes/" + id, "localhost:3000", "https");
        assertThat(reply).startsWith("HTTP/1.1 200");
        assertThat(reply).contains("<meta property=\"og:url\" content=\"https://localhost:3000/community/blueprint/" + id + "\">")
                .contains("<link rel=\"canonical\" href=\"https://localhost:3000/community/blueprint/" + id + "\">")
                .contains("https://localhost:3000/og/community.png");
    }

    @Test
    void 이상한_Host_는_서버_이름으로() throws Exception {
        long id = recipe();
        // 대부분은 Tomcat 이 먼저 400 으로 막아요. 받아 준 값이 우리 검사에 안 맞으면 서버 이름을 쓰고,
        // 어느 쪽이든 따옴표·태그가 HTML 에 날것으로 나오지 않아요
        for (String host : new String[] {"evil.example\"><x", "under_score.example", "a b", "a/b", "ex%61mple"}) {
            String reply = raw("/api/community/og/recipes/" + id, host, null);
            if (reply.startsWith("HTTP/1.1 200")) {
                assertThat(reply).as(host).containsPattern(
                        "og:url\" content=\"http://[A-Za-z0-9._\\[\\]:-]+/community/blueprint/" + id + "\"");
            } else {
                assertThat(reply).as(host).startsWith("HTTP/1.1 400");
            }
            assertThat(reply).as(host).doesNotContain("\"><x");
        }
    }

    @Test
    void 평범한_요청은_http_와_Host() throws Exception {
        long id = recipe();
        HttpResponse<String> response = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
                .send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/community/og")).build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("og:url\" content=\"http://127.0.0.1:" + port + "/community\"");
        assertThat(id).isPositive();
    }
}

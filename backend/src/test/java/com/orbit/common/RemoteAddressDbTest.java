package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 진짜 Tomcat 이 X-Forwarded-* 를 읽는 규칙을 확인해요 (application.yml 의 server.tomcat.remoteip).
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class RemoteAddressDbTest {

    @TestConfiguration
    static class Config {
        @Bean
        EchoController echoController() {
            return new EchoController();
        }
    }

    @RestController
    static class EchoController {
        @GetMapping("/remote-echo")
        Map<String, Object> echo(HttpServletRequest request) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("remote", request.getRemoteAddr());
            out.put("secure", request.isSecure());
            out.put("port", request.getServerPort());
            out.put("name", request.getServerName());
            return out;
        }
    }

    @Value("${local.server.port}") int port;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final JsonMapper json = JsonMapper.builder().build();

    private JsonNode echoVia(String host, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://" + host + ":" + port + "/remote-echo"));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private JsonNode echo(String... headers) throws Exception {
        return echoVia("127.0.0.1", headers);
    }

    @Test
    void 믿는_프록시가_넘긴_주소를_써요() throws Exception {
        assertThat(echo("X-Forwarded-For", "203.0.113.7").path("remote").asString()).isEqualTo("203.0.113.7");
    }

    @Test
    void 믿는_프록시는_건너뛰고_처음_나오는_주소() throws Exception {
        assertThat(echo("X-Forwarded-For", "198.51.100.1, 172.18.0.5").path("remote").asString())
                .isEqualTo("198.51.100.1");
    }

    @Test
    void 사무실_망_주소는_믿지_않아요() throws Exception {
        assertThat(echo("X-Forwarded-For", "198.51.100.1, 192.168.0.9").path("remote").asString())
                .isEqualTo("192.168.0.9");
    }

    @Test
    void 헤더가_없으면_붙은_주소() throws Exception {
        assertThat(echo().path("remote").asString()).isEqualTo("127.0.0.1");
    }

    @Test
    void IPv6_루프백으로_붙어도_믿는_프록시예요() throws Exception {
        JsonNode plain = echoVia("[::1]");
        assertThat(plain.path("remote").asString()).startsWith("0:0:0:0:0:0:0:1").isNotEqualTo("203.0.113.7");
        assertThat(echoVia("[::1]", "X-Forwarded-For", "203.0.113.7").path("remote").asString())
                .isEqualTo("203.0.113.7");
    }

    @Test
    void Proto_https_면_isSecure() throws Exception {
        assertThat(echo().path("secure").asBoolean()).isFalse();
        assertThat(echo("X-Forwarded-Proto", "https").path("secure").asBoolean()).isTrue();
    }

    @Test
    void Host_Port_헤더는_믿지_않아요() throws Exception {
        JsonNode reply = echo("X-Forwarded-Port", "9999", "X-Forwarded-Host", "evil.example");
        assertThat(reply.path("port").asInt()).isEqualTo(port);
        assertThat(reply.path("name").asString()).isEqualTo("127.0.0.1");
    }
}

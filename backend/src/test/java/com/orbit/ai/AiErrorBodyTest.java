package com.orbit.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;

/** AI 서버 오류 본문 읽기: 화면 문구는 그대로, 로그에는 loc·type 만 */
class AiErrorBodyTest {

    private static final String FALLBACK = "기본 문구";

    /** 진짜 RestClient 가 만든 예외여야 getResponseBodyAs 가 JSON 을 읽어요 (JDK 내장 HTTP 서버로 흉내 내요) */
    private static RestClientResponseException error(int status, String body) {
        HttpServer server = null;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            server.createContext("/", exchange -> {
                exchange.getResponseHeaders().add("Content-Type",
                        body.startsWith("<") ? "text/html; charset=utf-8" : "application/json");
                exchange.sendResponseHeaders(status, out.length);
                exchange.getResponseBody().write(out);
                exchange.close();
            });
            server.start();
            try {
                RestClient.create("http://127.0.0.1:" + server.getAddress().getPort()).get().uri("/").retrieve()
                        .body(String.class);
            } catch (RestClientResponseException e) {
                return e;
            }
            throw new IllegalStateException("오류 응답이 아니에요");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            if (server != null) {
                server.stop(0);
            }
        }
    }

    private static List<String> logs(Runnable run) {
        Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(AiErrorBody.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level before = logger.getLevel();
        logger.setLevel(Level.WARN);
        try {
            run.run();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
        return new ArrayList<>(appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }

    @Test
    void message_가_있으면_그대로_쓰고_로그는_남기지_않는다() {
        List<String> out = new ArrayList<>();
        List<String> logs = logs(() -> out.add(AiErrorBody.messageOf(
                error(502, "{\"code\":\"AI_ERROR\",\"message\":\"키가 맞지 않아요\"}"), "/summarize", FALLBACK)));

        assertThat(out).containsExactly("키가 맞지 않아요");
        assertThat(logs).isEmpty();
    }

    @Test
    void detail_목록이면_기본_문구를_쓰고_loc_와_type_만_5개까지_기록한다() {
        String items = String.join(",", java.util.Collections.nCopies(7,
                "{\"type\":\"too_long\",\"loc\":[\"body\",\"members\",3],\"msg\":\"List should have at most 100 items\","
                        + "\"input\":\"비밀 사용자 글\",\"ctx\":{\"max_length\":100}}"));
        List<String> out = new ArrayList<>();

        List<String> logs = logs(() -> out.add(AiErrorBody.messageOf(
                error(422, "{\"detail\":[" + items + "]}"), "/meetings/minutes", FALLBACK)));

        assertThat(out).containsExactly(FALLBACK);
        assertThat(logs).hasSize(1);
        String line = logs.get(0);
        assertThat(line).contains("/meetings/minutes").contains("HTTP 422").contains("loc=body.members.3 type=too_long");
        assertThat(line.split("loc=", -1)).hasSize(6); // 5개
        assertThat(line).doesNotContain("비밀 사용자 글").doesNotContain("List should").doesNotContain("max_length");
    }

    @Test
    void detail_이_글이면_내용은_기록하지_않고_상태_코드만() {
        List<String> logs = logs(() -> AiErrorBody.messageOf(
                error(404, "{\"detail\":\"사용자 글이 섞인 Not Found\"}"), "/transcribe", FALLBACK));

        assertThat(logs).hasSize(1);
        assertThat(logs.get(0)).contains("/transcribe").contains("HTTP 404").doesNotContain("사용자 글");
    }

    @Test
    void JSON_이_아니어도_기본_문구와_상태_코드_기록() {
        List<String> out = new ArrayList<>();
        List<String> logs = logs(() -> out.add(AiErrorBody.messageOf(error(500, "<html>boom 비밀</html>"),
                "/summarize", FALLBACK)));

        assertThat(out).containsExactly(FALLBACK);
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0)).contains("HTTP 500").doesNotContain("비밀");
    }

    @Test
    void 본문_해석은_따로_시험할_수_있다() {
        assertThat(AiErrorBody.parse(Map.of("message", "  ")).message()).isNull();
        assertThat(AiErrorBody.parse(null).message()).isNull();
        assertThat(AiErrorBody.parse(Map.of("detail", List.of("글", Map.of("loc", List.of("a\nb"), "type", "x"))))
                .detail()).isEqualTo("loc=a b type=x");
    }
}

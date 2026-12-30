package com.orbit.meeting.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

import com.orbit.meeting.recording.SttClient.SttException;
import com.sun.net.httpserver.HttpServer;

/** AI 서버가 어떤 상태 코드로 답하느냐에 따른 변환 실패 구분 (JDK 내장 HTTP 서버로 흉내 내요) */
class SttClientTest {

    private HttpServer server;
    private int status;
    private String body;
    private SttClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/transcribe", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        client = new SttClient("http://127.0.0.1:" + server.getAddress().getPort(), "");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private SttException failure() {
        return (SttException) org.assertj.core.api.Assertions.catchThrowable(
                () -> client.transcribe(new ByteArrayResource(new byte[] {1})));
    }

    @Test
    void 모델을_올리다_실패한_503_은_준비_안_됨이_아니라_일반_실패로_센다() {
        status = 503;
        body = "{\"code\":\"AI_ERROR\",\"message\":\"음성 모델을 불러오지 못했어요\"}";

        SttException e = failure();

        assertThat(e.unavailable()).isFalse(); // 시도 횟수에 들어가서 세 번이면 FAILED 로 끝나요
        assertThat(e.getMessage()).isEqualTo("음성 모델을 불러오지 못했어요");
    }

    @Test
    void 토큰이_틀린_401_과_옛_서버의_404_는_계속_준비_안_됨으로_본다() {
        status = 401;
        body = "{\"code\":\"UNAUTHORIZED\",\"message\":\"토큰이 맞지 않아요\"}";
        assertThat(failure().unavailable()).isTrue();

        status = 404;
        body = "{\"detail\":\"Not Found\"}";
        SttException e = failure();
        assertThat(e.unavailable()).isTrue();
        assertThat(e.getMessage()).isEqualTo(SttClient.FAILED); // detail 은 화면에 보여 주지 않아요
    }

    @Test
    void 사용_한도를_넘은_429_는_시도로_세지_않고_이유를_알려_준다() {
        status = 429;
        body = "{\"code\":\"AI_ERROR\",\"message\":\"사용 한도를 다 써서 쉬고 있어요\"}";
        SttException e = failure();
        assertThat(e.unavailable()).isTrue(); // 실패로 끝나지 않고 다시 대기로 돌아가요
        assertThat(e.getMessage()).isEqualTo("사용 한도를 다 써서 쉬고 있어요");
    }

    @Test
    void 검증_오류의_detail_은_화면에_보이지_않고_기본_문구() {
        status = 422;
        body = "{\"detail\":[{\"type\":\"too_long\",\"loc\":[\"body\",\"x\"],\"msg\":\"List should have at most 1\","
                + "\"input\":\"사용자가 쓴 글\"}]}";

        assertThatThrownBy(() -> client.transcribe(new ByteArrayResource(new byte[] {1})))
                .isInstanceOf(SttException.class).hasMessage(SttClient.FAILED);
    }
}

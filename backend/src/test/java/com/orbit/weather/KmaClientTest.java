package com.orbit.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.orbit.weather.KmaClient.KmaException;
import com.orbit.weather.KmaClient.KmaException.Kind;

import tools.jackson.databind.json.JsonMapper;

class KmaClientTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void 정상_응답의_항목을_꺼내요() {
        String body = """
                {"response":{"header":{"resultCode":"00","resultMsg":"NORMAL_SERVICE"},
                 "body":{"dataType":"JSON","items":{"item":[
                   {"category":"TMP","fcstDate":"20261201","fcstTime":"1200","fcstValue":"3"},
                   {"category":"SKY","fcstDate":"20261201","fcstTime":"1200","fcstValue":"1"}]}}}}""";
        assertThat(KmaClient.parse(200, body, json)).hasSize(2);
    }

    @Test
    void 자료_없음은_NO_DATA() {
        String body = """
                {"response":{"header":{"resultCode":"03","resultMsg":"NO_DATA"}}}""";
        assertThatThrownBy(() -> KmaClient.parse(200, body, json))
                .isInstanceOfSatisfying(KmaException.class, e -> assertThat(e.kind()).isEqualTo(Kind.NO_DATA));
    }

    @Test
    void 등록_안_된_키는_XML_로_와요() {
        String body = """
                <OpenAPI_ServiceResponse><cmmMsgHeader><errMsg>SERVICE ERROR</errMsg>
                <returnAuthMsg>SERVICE_KEY_IS_NOT_REGISTERED_ERROR</returnAuthMsg>
                <returnReasonCode>30</returnReasonCode></cmmMsgHeader></OpenAPI_ServiceResponse>""";
        assertThatThrownBy(() -> KmaClient.parse(200, body, json))
                .isInstanceOfSatisfying(KmaException.class, e -> assertThat(e.kind()).isEqualTo(Kind.KEY_REJECTED));
    }

    @Test
    void 포털_관문_오류는_JSON_으로도_와요() {
        // 2026-12-01 실제 apis.data.go.kr 에 없는 키로 부른 응답 (HTTP 403)
        String body = """
                {
                  "OpenAPI_ServiceResponse": {
                    "cmmMsgHeader": {
                      "errMsg": "SERVICE_KEY_IS_NOT_REGISTERED_ERROR",
                      "returnAuthMsg": "등록되지 않은 서비스키",
                      "returnReasonCode": "30"
                    }
                  }
                }""";
        assertThatThrownBy(() -> KmaClient.parse(403, body, json))
                .isInstanceOfSatisfying(KmaException.class, e -> assertThat(e.kind()).isEqualTo(Kind.KEY_REJECTED));
        assertThatThrownBy(() -> KmaClient.parse(200, body.replace("\"30\"", "\"22\"")
                        .replace("SERVICE_KEY_IS_NOT_REGISTERED_ERROR", "LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR"), json))
                .isInstanceOfSatisfying(KmaException.class, e -> assertThat(e.kind()).isEqualTo(Kind.LIMIT));
    }

    @Test
    void 한도_초과와_글자_응답() {
        assertThatThrownBy(() -> KmaClient.parse(200, """
                {"response":{"header":{"resultCode":"22","resultMsg":"LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR"}}}""", json))
                .isInstanceOfSatisfying(KmaException.class, e -> assertThat(e.kind()).isEqualTo(Kind.LIMIT));
        assertThatThrownBy(() -> KmaClient.parse(401, "Unauthorized", json))
                .isInstanceOfSatisfying(KmaException.class, e -> assertThat(e.kind()).isEqualTo(Kind.KEY_REJECTED));
        assertThatThrownBy(() -> KmaClient.parse(500, "", json))
                .isInstanceOfSatisfying(KmaException.class, e -> assertThat(e.kind()).isEqualTo(Kind.ERROR));
    }

    @Test
    void JSON_으로_온_429_는_한도_초과() {
        assertThatThrownBy(() -> KmaClient.parse(429, "{\"message\":\"Too Many Requests\"}", json))
                .isInstanceOfSatisfying(KmaException.class, e -> assertThat(e.kind()).isEqualTo(Kind.LIMIT));
    }

    @Test
    void 키_때문에_주소를_못_만들면_키를_남기지_않고_KEY_REJECTED() {
        KmaClient client = new KmaClient("secret%zz key", "https://example.test");

        assertThatThrownBy(() -> client.midTa("11B10101", java.time.LocalDateTime.of(2026, 12, 1, 6, 0)))
                .isInstanceOfSatisfying(KmaException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.KEY_REJECTED);
                    assertThat(e.getMessage()).doesNotContain("secret").doesNotContain("example.test");
                    assertThat(e.getCause()).isNull();
                });
    }

    @Test
    void 디코딩_키는_바꾸고_인코딩_키는_그대로() {
        assertThat(KmaClient.encodeKey("ab+c/d==")).isEqualTo("ab%2Bc%2Fd%3D%3D");
        assertThat(KmaClient.encodeKey("ab%2Bc%2Fd%3D%3D")).isEqualTo("ab%2Bc%2Fd%3D%3D");
        assertThat(KmaClient.encodeKey("")).isEmpty();
        assertThat(new KmaClient("", "https://example.test").configured()).isFalse();
    }
}

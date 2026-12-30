package com.orbit.ai;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClientResponseException;

/**
 * AI 서버가 실패로 답했을 때 본문에서 화면에 보여 줄 문구를 꺼내요 (AiClient·MinutesAiClient·SttClient 가 같이 써요).
 * <p>
 * 본문에 {@code message} 가 있으면 그대로 쓰고, 없으면 호출부가 준 기본 문구를 쓰면서 서버 로그에 원인을 남겨요.
 * FastAPI 의 검증 오류({@code detail})는 영어 개발자용이고 {@code input} 에 사용자가 쓴 글이 들어 있어서,
 * 화면에는 보여 주지 않고 로그에도 {@code loc}·{@code type} 만 (앞 5개까지) 남겨요.
 */
public final class AiErrorBody {

    private static final Logger log = LoggerFactory.getLogger(AiErrorBody.class);
    private static final int MAX_DETAILS = 5;
    private static final int MAX_PART = 60;

    private AiErrorBody() {
    }

    /** 본문을 읽은 결과. message 가 없으면 null, detail 은 로그에 남길 요약(없으면 빈 글) */
    record Parsed(String message, String detail) {
    }

    public static String messageOf(RestClientResponseException e, String kind, String fallback) {
        Object body = null;
        try {
            body = e.getResponseBodyAs(Map.class);
        } catch (RuntimeException ignored) {
            // JSON 이 아니거나 읽지 못하면 아래에서 기본 문구
        }
        Parsed parsed = parse(body);
        if (parsed.message() != null) {
            return parsed.message();
        }
        log.warn("AI 서버가 message 없이 실패로 답했어요 ({}, HTTP {}){}", kind, e.getStatusCode().value(),
                parsed.detail().isEmpty() ? "" : ": " + parsed.detail());
        return fallback;
    }

    static Parsed parse(Object body) {
        if (!(body instanceof Map<?, ?> map)) {
            return new Parsed(null, "");
        }
        if (map.get("message") instanceof String message && !message.isBlank()) {
            return new Parsed(message, "");
        }
        // detail 이 글이면 기록하지 않아요 (사용자 글이 섞여 있을 수 있어요)
        if (!(map.get("detail") instanceof List<?> list)) {
            return new Parsed(null, "");
        }
        StringBuilder out = new StringBuilder();
        int count = 0;
        for (Object item : list) {
            if (count == MAX_DETAILS) {
                break;
            }
            if (item instanceof Map<?, ?> m) {
                if (count > 0) {
                    out.append("; ");
                }
                out.append("loc=").append(loc(m.get("loc"))).append(" type=").append(plain(m.get("type")));
                count++;
            }
        }
        return new Parsed(null, out.toString());
    }

    private static String loc(Object loc) {
        if (!(loc instanceof List<?> parts)) {
            return "?";
        }
        StringBuilder out = new StringBuilder();
        for (Object part : parts) {
            if (out.length() > 0) {
                out.append('.');
            }
            out.append(plain(part));
        }
        return out.toString();
    }

    /** 글자와 숫자만 짧게 (줄바꿈 등으로 로그를 속이지 못하게). 그 밖의 모양은 "?" */
    private static String plain(Object value) {
        if (!(value instanceof String) && !(value instanceof Number)) {
            return "?";
        }
        String s = value.toString().replaceAll("[\\p{Cntrl}\\s]+", " ");
        return s.length() <= MAX_PART ? s : s.substring(0, MAX_PART) + "…";
    }
}

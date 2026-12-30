package com.orbit.auth;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 카카오 서버와 주고받는 부분 (로그인 주소, code → 토큰 → 회원 정보).
 * 카카오 로그인과 "내 정보 > 카카오 연결"이 같이 써요. 테스트에서는 이걸 목으로 바꿔요.
 */
@Component
public class KakaoClient {

    /** 카카오 회원 정보. verifiedEmail 은 카카오가 확인한 이메일일 때만, 아니면 "" */
    public record KakaoProfile(String id, String nickname, String avatarUrl, String verifiedEmail) {
    }

    private static final String KAKAO_AUTH = "https://kauth.kakao.com";
    private static final String KAKAO_API = "https://kapi.kakao.com";
    private static final Logger log = LoggerFactory.getLogger(KakaoClient.class);

    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public KakaoClient(JsonMapper json) {
        this.json = json;
    }

    /** 카카오 로그인 화면 주소 */
    public String authorizeUrl(String clientId, String redirectUri, String state) {
        return KAKAO_AUTH + "/oauth/authorize?response_type=code&client_id=" + enc(clientId)
                + "&redirect_uri=" + enc(redirectUri) + "&state=" + enc(state);
    }

    /** code 로 회원 정보를 받아요. 실패하면 이유를 담은 400 */
    public KakaoProfile fetch(String clientId, String clientSecret, String code, String redirectUri) {
        StringBuilder form = new StringBuilder("grant_type=authorization_code&client_id=").append(enc(clientId))
                .append("&redirect_uri=").append(enc(redirectUri))
                .append("&code=").append(enc(code));
        if (clientSecret != null && !clientSecret.isEmpty()) {
            form.append("&client_secret=").append(enc(clientSecret));
        }
        Map<String, Object> tokenRes = send(HttpRequest.newBuilder(URI.create(KAKAO_AUTH + "/oauth/token"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded;charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(form.toString())).build());
        String accessToken = str(tokenRes, "access_token");
        if (accessToken.isEmpty()) {
            String why = str(tokenRes, "error_description");
            throw new BusinessException(ErrorCode.INVALID_INPUT, "카카오 인증에 실패했어요" + (why.isEmpty() ? "." : ": " + why));
        }

        Map<String, Object> me = send(HttpRequest.newBuilder(URI.create(KAKAO_API + "/v2/user/me"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + accessToken)
                .GET().build());
        Object idValue = me.get("id");
        String kakaoUserId = idValue instanceof Number n ? Long.toString(n.longValue()) : str(me, "id");
        if (kakaoUserId.isEmpty() || "null".equals(kakaoUserId)) {
            // 카카오가 거절한 이유(code, msg)를 그대로 보여 줘요. 예: -401 앱 키·토큰 문제, IP 제한
            String why = first(str(me, "msg"), str(me, "error_description"), str(me, "error"));
            String errorCode = str(me, "code");
            log.warn("카카오 회원 정보 요청 거절: {}", me);
            throw new BusinessException(ErrorCode.INVALID_INPUT, "카카오 회원 정보를 받지 못했어요"
                    + (why.isEmpty() ? "." : ": " + why + (errorCode.isEmpty() ? "" : " (" + errorCode + ")")));
        }
        Map<String, Object> account = obj(me, "kakao_account");
        Map<String, Object> profile = obj(account, "profile");
        Map<String, Object> props = obj(me, "properties");
        String nickname = first(str(profile, "nickname"), str(props, "nickname"), "카카오 사용자");
        String avatar = safeAvatar(first(str(profile, "profile_image_url"), str(props, "profile_image"), ""));
        boolean verified = Boolean.TRUE.equals(account.get("is_email_verified"))
                && !Boolean.FALSE.equals(account.get("is_email_valid"));
        String email = verified ? str(account, "email") : "";
        return new KakaoProfile(kakaoUserId, nickname, avatar, email);
    }

    /**
     * 카카오 사진 주소. http:// 는 https:// 로 바꿔요 (카카오 사진 서버는 https 도 돼요).
     * http(s):// 가 아니면 버려요 ("")
     */
    public static String safeAvatar(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        String u = url.strip();
        if (u.regionMatches(true, 0, "https://", 0, 8)) {
            return u;
        }
        if (u.regionMatches(true, 0, "http://", 0, 7)) {
            return "https://" + u.substring(7);
        }
        return "";
    }

    private Map<String, Object> send(HttpRequest req) {
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            Object v = json.readValue(res.body() == null || res.body().isBlank() ? "{}" : res.body(), Object.class);
            @SuppressWarnings("unchecked")
            Map<String, Object> m = v instanceof Map<?, ?> x ? (Map<String, Object>) x : new LinkedHashMap<>();
            if (res.statusCode() >= 300 && !m.containsKey("error_description")) {
                m.put("error_description", first(str(m, "msg"), str(m, "error"), "응답 " + res.statusCode()));
            }
            return m;
        } catch (JacksonException | java.io.IOException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "카카오에 연결하지 못했어요.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.INVALID_INPUT, "카카오 요청이 중단됐어요.");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v instanceof Map<?, ?> x ? (Map<String, Object>) x : Map.of();
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    private static String first(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}

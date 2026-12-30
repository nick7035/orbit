package com.orbit.community;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 링크 미리보기용 HTML 을 만들어요 (글자 정리 · 이스케이프 · 절대 주소).
 * 글자는 항상 ① 줄바꿈·탭·연속 공백 정리 → ② 코드 포인트 단위로 자르기 → ③ HTML 이스케이프 순서예요.
 */
@Component
public class OgPage {

    public static final int TITLE_MAX = 80;
    public static final int DESCRIPTION_MAX = 150;
    public static final String SITE = "orbit Launchpad";
    public static final String HOME_DESCRIPTION = "AI 로 만든 앱의 도구 · 모델 · 프롬프트를 설계도로 나누는 곳";
    public static final String DEFAULT_IMAGE = "/og/community.png";

    private static final Pattern PUBLIC_URL = Pattern.compile(
            "^https?://([A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+\\])(:[0-9]{1,5})?$");
    private static final Pattern HOST = Pattern.compile(
            "^([A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+\\])(:[0-9]{1,5})?$");
    /** 공백(줄바꿈·탭 포함)과 제어 문자 */
    private static final Pattern BLANKS = Pattern.compile("[\\s\\p{Cntrl}]+");

    private final String publicUrl;

    public OgPage(@Value("${orbit.public-url:}") String publicUrl) {
        this.publicUrl = normalizePublicUrl(publicUrl);
    }

    /** 비면 "" (요청에서 만들어요). 끝의 / 는 떼요. 모양이 틀리면 서버가 켜지지 않게 예외 */
    static String normalizePublicUrl(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String url = value;
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (!PUBLIC_URL.matcher(url).matches()) {
            throw new IllegalStateException("orbit.public-url(ORBIT_PUBLIC_URL) 은 http:// 또는 https:// 로 시작하는 "
                    + "호스트(+ :포트)만 쓸 수 있어요 (경로·공백·따옴표 없이). 지금 값: " + value);
        }
        return url;
    }

    // ── 절대 주소 ──

    /** 서버 설정의 사이트 주소(끝의 / 없음). 비어 있으면 "" — 요청의 Host 는 믿지 않아요 (발사 카드의 출처 줄) */
    public String publicUrl() {
        return publicUrl;
    }

    public String origin(HttpServletRequest request) {
        if (!publicUrl.isEmpty()) {
            return publicUrl;
        }
        String scheme = request.getScheme();
        String host = request.getHeader("Host");
        if (host == null || !HOST.matcher(host).matches()) {
            int port = request.getServerPort();
            boolean basic = port <= 0 || ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
            host = request.getServerName() + (basic ? "" : ":" + port);
        }
        return scheme + "://" + host;
    }

    // ── 글자 ──

    /** 정리 + 코드 포인트 단위 자르기 (넘으면 … 를 붙여 max 안에 맞춰요). 이스케이프는 하지 않아요 */
    static String tidy(String text, int max) {
        String s = text == null ? "" : BLANKS.matcher(text).replaceAll(" ").strip();
        int length = s.codePointCount(0, s.length());
        if (length <= max) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, max - 1)).stripTrailing() + "…";
    }

    /** & 를 가장 먼저 바꿔서 이미 바뀐 글자가 다시 바뀌지 않게 해요 */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** 정리 → 자르기 → 이스케이프 */
    static String text(String text, int max) {
        return escape(tidy(text, max));
    }

    /** 닉네임 님의 설계도 · 도구 · 모델 · 프롬프트 N개. 빈 부분은 빼요. 이스케이프 전 글자예요 */
    static String describe(String nickname, List<String> tools, List<String> models, int promptCount) {
        List<String> parts = new ArrayList<>();
        String nick = tidy(nickname, 40);
        parts.add(nick.isEmpty() ? "설계도" : nick + " 님의 설계도");
        String toolText = join(tools);
        if (!toolText.isEmpty()) {
            parts.add(toolText);
        }
        String modelText = join(models);
        if (!modelText.isEmpty()) {
            parts.add(modelText);
        }
        if (promptCount > 0) {
            parts.add("프롬프트 " + promptCount + "개");
        }
        return String.join(" · ", parts);
    }

    private static String join(List<String> values) {
        if (values == null) {
            return "";
        }
        List<String> kept = new ArrayList<>();
        for (String value : values) {
            String v = tidy(value, 60);
            if (!v.isEmpty()) {
                kept.add(v);
            }
        }
        return String.join(", ", kept);
    }

    // ── HTML ──

    /** 레시피 한 개 */
    public String recipe(String origin, RecipeRepository.OgRow row) {
        String url = origin + "/community/blueprint/" + row.id();
        String image = row.cover() == null ? null : origin + ImageRepository.url(row.cover());
        String description = describe(row.nickname(), row.tools(), row.models(), row.promptCount());
        return html(row.title(), description, "article", url, image == null ? origin + DEFAULT_IMAGE : image,
                image == null, false);
    }

    /** 커뮤니티 첫 화면 */
    public String home(String origin) {
        return html(SITE, HOME_DESCRIPTION, "website", origin + "/community", origin + DEFAULT_IMAGE, true, false);
    }

    /** 숨김 · 삭제 · 없음. 주소는 첫 화면으로 두고 검색에는 남기지 않아요 */
    public String missing(String origin) {
        return html(SITE, HOME_DESCRIPTION, "website", origin + "/community", origin + DEFAULT_IMAGE, true, true);
    }

    private static String html(String title, String description, String type, String url, String image,
                               boolean defaultImage, boolean noindex) {
        String t = text(title, TITLE_MAX);
        String d = text(description, DESCRIPTION_MAX);
        String u = escape(url);
        StringBuilder sb = new StringBuilder(1024);
        sb.append("<!doctype html>\n<html lang=\"ko\"><head>\n<meta charset=\"UTF-8\">\n");
        sb.append("<title>").append(t.equals(escape(SITE)) ? t : t + " · " + escape(SITE)).append("</title>\n");
        sb.append("<meta name=\"description\" content=\"").append(d).append("\">\n");
        sb.append("<meta property=\"og:type\" content=\"").append(type).append("\">\n");
        sb.append("<meta property=\"og:site_name\" content=\"").append(escape(SITE)).append("\">\n");
        sb.append("<meta property=\"og:locale\" content=\"ko_KR\">\n");
        sb.append("<meta property=\"og:title\" content=\"").append(t).append("\">\n");
        sb.append("<meta property=\"og:description\" content=\"").append(d).append("\">\n");
        sb.append("<meta property=\"og:url\" content=\"").append(u).append("\">\n");
        sb.append("<meta property=\"og:image\" content=\"").append(escape(image)).append("\">\n");
        if (defaultImage) {
            sb.append("<meta property=\"og:image:width\" content=\"1200\"> <meta property=\"og:image:height\" content=\"630\">\n");
        }
        sb.append("<meta name=\"twitter:card\" content=\"summary_large_image\">\n");
        sb.append("<link rel=\"canonical\" href=\"").append(u).append("\">\n");
        if (noindex) {
            sb.append("<meta name=\"robots\" content=\"noindex\">\n");
        }
        sb.append("</head><body><a href=\"").append(u).append("\">").append(t).append("</a></body></html>\n");
        return sb.toString();
    }
}

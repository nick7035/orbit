package com.orbit.chat.link;

import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.web.util.HtmlUtils;

/** 웹페이지 앞부분에서 제목·설명·대표 그림(og:*)을 골라요 */
final class LinkPreviewParser {

    private static final Pattern META = Pattern.compile("<meta\\b([^>]{0,4000})>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z:-]{1,40})\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))");
    private static final Pattern TITLE = Pattern.compile("<title\\b[^>]{0,500}>([^<]{0,2000})", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHARSET = Pattern.compile("charset\\s*=\\s*[\"']?([a-zA-Z0-9_-]{2,30})", Pattern.CASE_INSENSITIVE);

    private LinkPreviewParser() {
    }

    static LinkPreview parse(byte[] body, Charset fromHeader, URI base) {
        Charset charset = fromHeader;
        if (charset == null) {
            String head = new String(body, 0, Math.min(body.length, 4096), StandardCharsets.ISO_8859_1);
            Matcher m = CHARSET.matcher(head);
            charset = m.find() ? charset(m.group(1)) : StandardCharsets.UTF_8;
        }
        String html = new String(body, charset);
        Map<String, String> meta = new HashMap<>();
        Matcher tags = META.matcher(html);
        while (tags.find()) {
            Map<String, String> attrs = new HashMap<>();
            Matcher a = ATTR.matcher(tags.group(1));
            while (a.find()) {
                String value = a.group(2) != null ? a.group(2) : a.group(3) != null ? a.group(3) : a.group(4);
                attrs.putIfAbsent(a.group(1).toLowerCase(Locale.ROOT), value);
            }
            String key = attrs.getOrDefault("property", attrs.get("name"));
            if (key != null && attrs.get("content") != null) {
                meta.putIfAbsent(key.toLowerCase(Locale.ROOT), attrs.get("content"));
            }
        }
        Matcher t = TITLE.matcher(html);
        return new LinkPreview(
                text(200, meta.get("og:title"), meta.get("twitter:title"), t.find() ? t.group(1) : null),
                text(300, meta.get("og:description"), meta.get("twitter:description"), meta.get("description")),
                image(base, meta.get("og:image:secure_url"), meta.get("og:image"), meta.get("twitter:image")));
    }

    static Charset charset(String name) {
        try {
            return Charset.forName(name);
        } catch (IllegalArgumentException e) {
            return StandardCharsets.UTF_8;
        }
    }

    private static String text(int max, String... candidates) {
        for (String c : candidates) {
            String s = c == null ? "" : HtmlUtils.htmlUnescape(c).replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
            if (!s.isEmpty()) {
                return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max)) + "…";
            }
        }
        return null;
    }

    /** https 그림만 (우리 화면이 https 라 http 그림은 어차피 안 보여요) */
    private static String image(URI base, String... candidates) {
        for (String c : candidates) {
            if (c == null || c.isBlank()) {
                continue;
            }
            try {
                URI u = base.resolve(HtmlUtils.htmlUnescape(c).strip());
                if ("https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null && u.toString().length() <= 2000) {
                    return u.toString();
                }
            } catch (IllegalArgumentException e) {
                // 이상한 주소는 건너뛰어요
            }
        }
        return null;
    }
}

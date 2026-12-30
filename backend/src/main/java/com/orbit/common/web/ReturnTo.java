package com.orbit.common.web;

/**
 * 계정 연결(GitHub · 카카오)이 끝나고 돌아갈 화면 주소.
 * 같은 사이트 안의 경로만 받아요 (다른 사이트로 보내는 데 쓰이지 않게).
 */
public final class ReturnTo {

    /** 받은 주소가 이상하면 돌아갈 곳 */
    public static final String DEFAULT = "/me";

    private ReturnTo() {
    }

    /** 같은 사이트 안의 경로만. 아니면 /me */
    public static String safe(String returnTo) {
        if (returnTo == null || !returnTo.startsWith("/") || returnTo.startsWith("//") || returnTo.contains("\\")
                || returnTo.contains("|") || !returnTo.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            return DEFAULT;
        }
        try {
            new java.net.URI(returnTo); // 콜백에서 주소로 못 읽는 값이면 안 돼요
        } catch (java.net.URISyntaxException e) {
            return DEFAULT;
        }
        return returnTo;
    }

    /** ?query 는 #조각 앞에 붙여야 서버·화면이 읽어요 */
    public static String withQuery(String path, String query) {
        int hash = path.indexOf('#');
        String base = hash < 0 ? path : path.substring(0, hash);
        String fragment = hash < 0 ? "" : path.substring(hash);
        return base + (base.contains("?") ? "&" : "?") + query + fragment;
    }
}

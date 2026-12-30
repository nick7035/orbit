package com.orbit.user.avatar;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 프로필 사진 주소 규칙. users.avatar_url 에 있어도 화면에 내보낼 수 있는 값은 아래 둘뿐이에요.
 * <ul>
 *   <li>올린 사진: /api/users/avatars/{32자 소문자 hex}</li>
 *   <li>기본 이미지: /avatars/{key}.svg (frontend/public/avatars)</li>
 * </ul>
 * 옛 GitHub·카카오 주소 같은 외부 주소는 방문자 추적에 쓰일 수 있어서 모든 응답에서 null 로 바꿔요 (DB 값은 그대로).
 */
public final class UserAvatars {

    /** 화면에 보이는 순서 */
    public static final List<String> PRESETS = List.of("cat", "dog", "bear", "rabbit", "fox", "penguin", "panda", "koala");

    public static final String UPLOAD_PREFIX = "/api/users/avatars/";

    private static final Set<String> PRESET_URLS = PRESETS.stream().map(UserAvatars::presetUrl).collect(Collectors.toSet());
    private static final Pattern UPLOADED = Pattern.compile("^/api/users/avatars/[0-9a-f]{32}$");

    private UserAvatars() {
    }

    public static String presetUrl(String key) {
        return "/avatars/" + key + ".svg";
    }

    /** 내보내도 되는 주소면 그대로, 아니면 null */
    public static String shown(String url) {
        if (url == null) {
            return null;
        }
        return PRESET_URLS.contains(url) || UPLOADED.matcher(url).matches() ? url : null;
    }
}

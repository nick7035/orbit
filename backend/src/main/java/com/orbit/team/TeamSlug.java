package com.orbit.team;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 팀 가입 주소(/join/{slug}) 규칙. frontend/src/pages/join/joinLink.js 와 맞춰 주세요 */
public final class TeamSlug {

    private static final Pattern FORMAT = Pattern.compile("^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$");
    private static final Set<String> RESERVED = Set.of(
            "new", "admin", "api", "join", "invite", "teams", "team", "settings", "login", "signup", "me");
    private static final String RANDOM_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final int RANDOM_LENGTH = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    private TeamSlug() {
    }

    /** 앞뒤 빈칸을 없애고 소문자로. null 은 빈 글자 */
    public static String normalize(String slug) {
        return slug == null ? "" : slug.trim().toLowerCase(Locale.ROOT);
    }

    /** 정리한 값을 돌려줘요. 형식이 틀리거나 예약어면 예외 */
    public static String validate(String slug) {
        String value = normalize(slug);
        if (!FORMAT.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.TEAM_SLUG_INVALID);
        }
        if (RESERVED.contains(value)) {
            throw new BusinessException(ErrorCode.TEAM_SLUG_RESERVED);
        }
        return value;
    }

    /** 주소를 정하지 않았을 때: 영어 소문자·숫자 10자 (짐작하기 어렵게 SecureRandom) */
    public static String randomDefault() {
        StringBuilder sb = new StringBuilder(RANDOM_LENGTH);
        for (int i = 0; i < RANDOM_LENGTH; i++) {
            sb.append(RANDOM_CHARS.charAt(RANDOM.nextInt(RANDOM_CHARS.length())));
        }
        return sb.toString();
    }
}

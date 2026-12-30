package com.orbit.market.profile;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * A(마켓·판매)에서 쓰는 값 검사 모음.
 * 분야 이름은 DB check 값과 똑같아요. B 가 공통 enum(market/common)을 만들면 그걸로 바꿔도 돼요.
 */
public final class MarketRules {

    public static final Set<String> CATEGORIES = Set.of("DEV_APP", "DEV_WEB", "DESIGN", "DOC", "VIDEO", "MARKETING");

    private MarketRules() {
    }

    /** 분야 하나 (비어 있으면 null) */
    public static String category(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (!CATEGORIES.contains(value)) {
            throw bad("없는 분야예요: " + value);
        }
        return value;
    }

    /** 분야 여러 개 (중복은 하나로) */
    public static List<String> categories(List<String> values) {
        List<String> out = new ArrayList<>();
        for (String v : values == null ? List.<String>of() : new LinkedHashSet<>(values)) {
            String c = category(v);
            if (c != null) {
                out.add(c);
            }
        }
        return out;
    }

    /** 짧은 글 목록 (앞뒤 공백 빼고, 빈 것·중복 빼고, 개수·길이 제한) */
    public static List<String> words(List<String> values, int maxCount, int maxLength, String what) {
        List<String> out = new ArrayList<>();
        for (String v : values == null ? List.<String>of() : values) {
            String w = v == null ? "" : v.trim();
            if (w.isEmpty() || out.contains(w)) {
                continue;
            }
            if (w.length() > maxLength) {
                throw bad(what + "은(는) " + maxLength + "자까지예요");
            }
            out.add(w);
        }
        if (out.size() > maxCount) {
            throw bad(what + "은(는) " + maxCount + "개까지예요");
        }
        return out;
    }

    /** 앞뒤 공백을 뺀 글 (비면 null), 길이 제한 */
    public static String text(String value, int maxLength, String what) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String t = value.trim();
        if (t.length() > maxLength) {
            throw bad(what + "은(는) " + maxLength + "자까지예요");
        }
        return t;
    }

    public static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }

    public static BusinessException notFound(String message) {
        return new BusinessException(ErrorCode.NOT_FOUND, message);
    }

    public static BusinessException forbidden(String message) {
        return new BusinessException(ErrorCode.FORBIDDEN, message);
    }
}

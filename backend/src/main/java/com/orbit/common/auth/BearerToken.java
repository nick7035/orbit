package com.orbit.common.auth;

import java.util.Optional;

/** {@code Authorization: Bearer 출입증} 헤더에서 출입증만 꺼내요. 대소문자 무시, 없거나 모양이 틀리면 empty */
public final class BearerToken {

    private static final String PREFIX = "Bearer ";

    private BearerToken() {
    }

    public static Optional<String> from(String header) {
        if (header == null || !header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return Optional.empty();
        }
        String token = header.substring(PREFIX.length()).trim();
        return token.isEmpty() ? Optional.empty() : Optional.of(token);
    }
}

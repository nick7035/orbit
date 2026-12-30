package com.orbit.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** 비밀번호를 바꾼 뒤: 지금 기기가 쓸 새 출입증 */
public record PasswordChangeResponse(
        LoginResponse token,
        @Schema(description = "다른 로그인을 끊었는지. DB 에 V41 이 없으면 false")
        boolean sessionsRevoked) {
}

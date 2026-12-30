package com.orbit.auth.dto;

import java.time.Instant;

import com.orbit.user.dto.UserResponse;

import io.swagger.v3.oas.annotations.media.Schema;

/** 로그인 성공 응답: 출입증 + 내 정보 */
public record LoginResponse(

        @Schema(description = "출입증(JWT). 요청 헤더에 Authorization: Bearer {accessToken} 으로 보내요")
        String accessToken,

        @Schema(description = "항상 Bearer", example = "Bearer")
        String tokenType,

        @Schema(description = "출입증이 끝나는 시각. 지나면 다시 로그인해야 해요")
        Instant expiresAt,

        UserResponse user) {
}

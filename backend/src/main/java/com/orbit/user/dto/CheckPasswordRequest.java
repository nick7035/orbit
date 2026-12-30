package com.orbit.user.dto;

import com.orbit.common.validation.MaxUtf8Bytes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 비밀번호 바꾸기 첫 단계: 지금 비밀번호가 맞는지만 확인해요 (바꾸지 않아요) */
public record CheckPasswordRequest(

        @Schema(description = "지금 쓰는 비밀번호", example = "Example74!")
        @NotBlank(message = "현재 비밀번호를 입력해 주세요")
        @Size(max = 72, message = "비밀번호는 72자까지 쓸 수 있어요")
        @MaxUtf8Bytes(value = 72, message = "비밀번호가 너무 길어요 (한글은 24자까지)")
        String currentPassword) {
}

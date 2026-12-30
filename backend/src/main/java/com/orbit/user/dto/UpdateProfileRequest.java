package com.orbit.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 내 정보 수정 요청. 두 값을 모두 보내요 (별명을 비우면 별명이 지워져요) */
public record UpdateProfileRequest(

        @Schema(description = "이름", example = "김오빗")
        @NotBlank(message = "이름을 입력해 주세요")
        @Size(max = 100, message = "이름은 100자까지 쓸 수 있어요")
        String name,

        @Schema(description = "별명 (선택). 비우면 이름이 보여요", example = "오빗")
        @Size(max = 50, message = "별명은 50자까지 쓸 수 있어요")
        String nickname) {
}

package com.orbit.auth.dto;

import com.orbit.common.validation.MaxUtf8Bytes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 이메일 로그인 요청 */
public record LoginRequest(

        @Schema(description = "가입한 이메일", example = "orbit@example.com")
        @NotBlank(message = "이메일을 입력해 주세요")
        @Size(max = 255, message = "이메일은 255자까지 쓸 수 있어요")
        String email,

        @Schema(description = "비밀번호", example = "Example74!")
        @NotBlank(message = "비밀번호를 입력해 주세요")
        @Size(max = 72, message = "비밀번호는 72자까지 쓸 수 있어요")
        // 암호 확인(BCrypt)은 72바이트까지만 받아서, 넘으면 500 이 났어요 (검수 M-1). 가입·재설정과 같은 규칙
        @MaxUtf8Bytes(value = 72, message = "비밀번호가 너무 길어요 (한글은 24자까지)")
        String password,

        @Schema(description = "로그인 상태 유지. true 면 출입증이 30일, 없거나 false 면 24시간", example = "false")
        Boolean remember) {

    /** remember 없이 만들기 */
    public LoginRequest(String email, String password) {
        this(email, password, null);
    }
}

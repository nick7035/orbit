package com.orbit.auth.dto;

import com.orbit.common.validation.MaxUtf8Bytes;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 메일 코드로 비밀번호 다시 설정. 코드 형식은 서비스에서 확인해요 */
public record PasswordResetRequest(
        @NotBlank(message = "이메일을 입력해 주세요")
        @Email(message = "이메일 형식이 아니에요")
        @Size(max = 255, message = "이메일은 255자까지 쓸 수 있어요")
        String email,

        @Size(max = 20, message = "인증 코드 6자리를 입력해 주세요")
        String code,

        // 회원가입과 같은 규칙
        @NotBlank(message = "새 비밀번호를 입력해 주세요")
        @Size(min = 8, max = 72, message = "비밀번호는 8~72자로 입력해 주세요")
        @MaxUtf8Bytes(value = 72, message = "비밀번호가 너무 길어요 (한글은 24자까지)")
        String newPassword,

        // 연결된 카카오 · GitHub 도 끊을지. 남이 몰래 연결해 뒀을 수 있을 때 골라요. 안 보내면 그대로 둬요
        Boolean unlinkSocial) {
}

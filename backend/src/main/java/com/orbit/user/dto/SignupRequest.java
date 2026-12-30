package com.orbit.user.dto;

import com.orbit.common.validation.MaxUtf8Bytes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 회원가입 요청 */
public record SignupRequest(

        @Schema(description = "로그인 이메일", example = "orbit@example.com")
        @NotBlank(message = "이메일을 입력해 주세요")
        @Email(message = "이메일 형식이 아니에요")
        @Size(max = 255, message = "이메일은 255자까지 쓸 수 있어요")
        String email,

        // BCrypt 는 72바이트까지만 비교해서 최대 길이를 72로 제한해요
        @Schema(description = "비밀번호 (8~72자)", example = "Example74!")
        @NotBlank(message = "비밀번호를 입력해 주세요")
        @Size(min = 8, max = 72, message = "비밀번호는 8~72자로 입력해 주세요")
        @MaxUtf8Bytes(value = 72, message = "비밀번호가 너무 길어요 (한글은 24자까지)")
        String password,

        @Schema(description = "이름", example = "김오빗")
        @NotBlank(message = "이름을 입력해 주세요")
        @Size(max = 100, message = "이름은 100자까지 쓸 수 있어요")
        String name,

        // 이메일 인증이 켜진 DB 에서만 필요해서 @NotBlank 를 붙이지 않아요. 형식은 서비스에서 확인해요
        @Schema(description = "메일로 받은 6자리 인증 코드 (이메일 인증이 켜져 있을 때)", example = "123456")
        @Size(max = 20, message = "인증 코드 6자리를 입력해 주세요")
        String code) {
}

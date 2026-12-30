package com.orbit.user.dto;

import com.orbit.common.validation.MaxUtf8Bytes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 비밀번호 변경 요청 */
public record ChangePasswordRequest(

        @Schema(description = "지금 쓰는 비밀번호", example = "Example74!")
        @NotBlank(message = "현재 비밀번호를 입력해 주세요")
        @Size(max = 72, message = "비밀번호는 72자까지 쓸 수 있어요")
        @MaxUtf8Bytes(value = 72, message = "비밀번호가 너무 길어요 (한글은 24자까지)")
        String currentPassword,

        // 회원가입과 같은 규칙 (BCrypt 는 72바이트까지만 비교해요)
        @Schema(description = "새 비밀번호 (8~72자)", example = "orbit5678!")
        @NotBlank(message = "새 비밀번호를 입력해 주세요")
        @Size(min = 8, max = 72, message = "비밀번호는 8~72자로 입력해 주세요")
        @MaxUtf8Bytes(value = 72, message = "비밀번호가 너무 길어요 (한글은 24자까지)")
        String newPassword,

        @Schema(description = "지금 로그인이 \"로그인 상태 유지\"면 true. 새 출입증도 같은 기간으로 만들어요", example = "false")
        Boolean remember,

        @Schema(description = "true 면 연결된 카카오 · GitHub 도 모두 끊어요 (남이 몰래 연결해 뒀을 때). 안 보내면 그대로 둬요",
                example = "false")
        Boolean unlinkSocial) {

    /** remember 없이 만들기 */
    public ChangePasswordRequest(String currentPassword, String newPassword) {
        this(currentPassword, newPassword, null, null);
    }
}

package com.orbit.user.dto;

import jakarta.validation.constraints.Size;

/** 내 이메일 인증 코드. 형식은 서비스에서 확인해요 */
public record EmailVerifyRequest(@Size(max = 20, message = "인증 코드 6자리를 입력해 주세요") String code) {
}

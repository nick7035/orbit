package com.orbit.user.dto;

/** 이메일 중복 확인 결과. available 이 true 면 가입할 수 있는 이메일이에요. */
public record EmailCheckResponse(String email, boolean available) {
}

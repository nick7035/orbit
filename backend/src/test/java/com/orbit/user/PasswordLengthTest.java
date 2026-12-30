package com.orbit.user;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.orbit.user.dto.SignupRequest;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

/** 비밀번호는 BCrypt 가 받는 UTF-8 72바이트까지 */
class PasswordLengthTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private boolean valid(String password) {
        return validator.validate(new SignupRequest("a@b.com", password, "이름", null)).isEmpty();
    }

    @Test
    void 영문_72자와_한글_24자는_통과해요() {
        assertThat(valid("a".repeat(72))).isTrue();
        assertThat(valid("가".repeat(24))).isTrue();
    }

    @Test
    void 한글_25자는_거절해요() {
        assertThat(validator.validate(new SignupRequest("a@b.com", "가".repeat(25), "이름", null)))
                .extracting(v -> v.getMessage()).containsExactly("비밀번호가 너무 길어요 (한글은 24자까지)");
    }
}

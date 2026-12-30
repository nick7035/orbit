package com.orbit.auth.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import tools.jackson.databind.json.JsonMapper;

class LoginRequestTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void 긴_한글_비밀번호는_500_대신_입력_오류예요() {
        // 한글 25자 = 75바이트. 72자 제한은 통과하지만 BCrypt(72바이트)는 못 받아요 (검수 M-1)
        var request = new LoginRequest("a@x.com", "가".repeat(25));

        assertThat(validator.validate(request))
                .extracting(v -> v.getPropertyPath().toString())
                .containsExactly("password");
    }

    @Test
    void remember_가_없는_JSON_도_통과해요() {
        JsonMapper json = JsonMapper.builder().build();

        LoginRequest without = json.readValue("{\"email\":\"a@x.com\",\"password\":\"Example74!\"}", LoginRequest.class);
        LoginRequest with = json.readValue(
                "{\"email\":\"a@x.com\",\"password\":\"Example74!\",\"remember\":true}", LoginRequest.class);

        assertThat(without.remember()).isNull();
        assertThat(validator.validate(without)).isEmpty();
        assertThat(with.remember()).isTrue();
    }

    @Test
    void 보통_비밀번호는_통과해요() {
        assertThat(validator.validate(new LoginRequest("a@x.com", "가".repeat(24)))).isEmpty();
        assertThat(validator.validate(new LoginRequest("a@x.com", "Example74!"))).isEmpty();
    }
}

package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;

/** 로그인 시도 제한: 주소와 이메일(대소문자 무시)마다 10번 */
class LoginAttemptsTest {

    private final LoginAttempts attempts = new LoginAttempts();

    @Test
    void 열한_번째는_거절하고_성공하면_지워요() {
        for (int i = 0; i < 10; i++) {
            attempts.check("1.1.1.1", "A@x.com");
        }
        assertThatThrownBy(() -> attempts.check("1.1.1.1", " a@X.com ")).isInstanceOf(BusinessException.class)
                .hasMessageContaining("너무 많이");
        assertThatCode(() -> attempts.check("2.2.2.2", "a@x.com")).doesNotThrowAnyException();
        assertThatCode(() -> attempts.check("1.1.1.1", "b@x.com")).doesNotThrowAnyException();

        attempts.succeeded("1.1.1.1", "a@x.com");
        assertThatCode(() -> attempts.check("1.1.1.1", "a@x.com")).doesNotThrowAnyException();
    }

    @Test
    void 이메일을_바꿔_가며_해도_한_주소에서_100번이면_막아요() {
        for (int i = 0; i < LoginAttempts.MAX_PER_ADDRESS; i++) {
            attempts.check("1.1.1.1", "u" + i + "@x.com");
        }
        assertThatThrownBy(() -> attempts.check("1.1.1.1", "new@x.com")).isInstanceOf(BusinessException.class);
        assertThatCode(() -> attempts.check("2.2.2.2", "new@x.com")).doesNotThrowAnyException();
    }

    @Test
    void 성공한_로그인은_주소의_횟수에_안_들어가요() {
        for (int i = 0; i < LoginAttempts.MAX_PER_ADDRESS * 2; i++) {
            attempts.check("1.1.1.1", "u" + i + "@x.com");
            attempts.succeeded("1.1.1.1", "u" + i + "@x.com");
        }
    }

    @Test
    void IPv6_는_앞의_64비트가_같으면_같은_주소예요() {
        for (int i = 0; i < 10; i++) {
            attempts.check("2001:db8:1:2::" + (i + 1), "a@x.com");
        }
        assertThatThrownBy(() -> attempts.check("2001:db8:1:2::ff", "a@x.com")).isInstanceOf(BusinessException.class);
    }
}

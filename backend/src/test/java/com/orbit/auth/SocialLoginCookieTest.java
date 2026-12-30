package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import jakarta.servlet.http.Cookie;

class SocialLoginCookieTest {

    @Test
    void 퍼센트가_섞인_쿠키도_원본_그대로_읽어요() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.setCookies(new Cookie(SocialLoginController.LOGIN_COOKIE, "abc%zz%"));

        assertThat(SocialLoginController.rawCookie(http, SocialLoginController.LOGIN_COOKIE)).isEqualTo("abc%zz%");
        assertThat(SocialLoginController.rawCookie(http, "none")).isNull();
    }
}

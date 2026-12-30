package com.orbit.common.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BearerTokenTest {

    @Test
    void 대소문자_무시하고_앞뒤_공백을_뺀_출입증() {
        assertThat(BearerToken.from("Bearer abc")).contains("abc");
        assertThat(BearerToken.from("bearer abc")).contains("abc");
        assertThat(BearerToken.from("BEARER   abc  ")).contains("abc");
    }

    @Test
    void 없거나_모양이_틀리면_empty() {
        assertThat(BearerToken.from(null)).isEmpty();
        assertThat(BearerToken.from("")).isEmpty();
        assertThat(BearerToken.from("   ")).isEmpty();
        assertThat(BearerToken.from("Bearer")).isEmpty();
        assertThat(BearerToken.from("Bearer ")).isEmpty();
        assertThat(BearerToken.from("Bearer    ")).isEmpty();
        assertThat(BearerToken.from("Basic abc")).isEmpty();
        assertThat(BearerToken.from("abc")).isEmpty();
    }
}

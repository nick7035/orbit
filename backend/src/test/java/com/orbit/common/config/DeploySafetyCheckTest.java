package com.orbit.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DeploySafetyCheckTest {

    private static final String GOOD = "a-real-random-secret-for-deploy-0123456789abcdef";

    @Test
    void 개발에서는_기본_비밀키로도_켜져요() {
        DeploySafetyCheck.Findings f = DeploySafetyCheck.check(false, DeploySafetyCheck.DEV_JWT_SECRET, false, true, "");

        assertThat(f.errors()).isEmpty();
        assertThat(f.warnings()).isEmpty();
    }

    @Test
    void 개발에서_DEV_AUTH_를_켜면_경고만() {
        DeploySafetyCheck.Findings f = DeploySafetyCheck.check(false, GOOD, true, true, "");

        assertThat(f.errors()).isEmpty();
        assertThat(f.warnings()).singleElement().asString().contains("DEV_AUTH");
    }

    @Test
    void 배포에서_기본_비밀키면_막아요() {
        assertThat(DeploySafetyCheck.check(true, DeploySafetyCheck.DEV_JWT_SECRET, false, false, "k").errors())
                .singleElement().asString().contains("JWT_SECRET");
        assertThat(DeploySafetyCheck.check(true, "my-secret-change-me-please-0123456789", false, false, "k").errors())
                .hasSize(1);
    }

    @Test
    void 배포에서_DEV_AUTH_면_막아요() {
        assertThat(DeploySafetyCheck.check(true, GOOD, true, false, "k").errors())
                .singleElement().asString().contains("DEV_AUTH");
    }

    @Test
    void 배포에서_Swagger_와_토큰_키는_경고만() {
        DeploySafetyCheck.Findings f = DeploySafetyCheck.check(true, GOOD, false, true, " ");

        assertThat(f.errors()).isEmpty();
        assertThat(f.warnings()).hasSize(2);
    }

    @Test
    void 막히면_서버가_시작하지_않아요() {
        assertThatThrownBy(() -> new DeploySafetyCheck(true, DeploySafetyCheck.DEV_JWT_SECRET, false, false, false, "k"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void 제대로_된_배포_설정이면_켜져요() {
        new DeploySafetyCheck(true, GOOD, false, false, false, "k");
    }
}

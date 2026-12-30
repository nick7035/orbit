package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 인증 메일을 한 주소에서 너무 많이 부르지 못하게 */
class MailCodeLimitTest {

    @Test
    void 한_주소의_한도를_넘으면_막고_다른_주소는_그대로예요() {
        MailCodeLimit limit = new MailCodeLimit();
        for (int i = 0; i < MailCodeLimit.PER_TEN_MINUTES; i++) {
            limit.count("1.1.1.1");
        }
        assertThatThrownBy(() -> limit.count("1.1.1.1")).isInstanceOfSatisfying(BusinessException.class,
                e -> org.assertj.core.api.Assertions.assertThat(e.getErrorCode())
                        .isEqualTo(ErrorCode.EMAIL_CODE_RATE_LIMITED));
        assertThatCode(() -> limit.count("2.2.2.2")).doesNotThrowAnyException();
    }
}

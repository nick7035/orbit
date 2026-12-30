package com.orbit.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 팀 가입 주소 규칙 */
class TeamSlugTest {

    @Test
    void 앞뒤_빈칸을_없애고_소문자로_바꾼다() {
        assertThat(TeamSlug.validate("  Capstone-7 ")).isEqualTo("capstone-7");
        assertThat(TeamSlug.validate("abc")).isEqualTo("abc");
        assertThat(TeamSlug.validate("a".repeat(30))).hasSize(30);
    }

    @Test
    void 형식이_틀리면_거부한다() {
        for (String slug : new String[] {null, "", "ab", "a".repeat(31), "-abc", "abc-", "a_bc", "a b", "캡스톤"}) {
            assertError(slug, ErrorCode.TEAM_SLUG_INVALID);
        }
    }

    @Test
    void 예약어는_거부한다() {
        for (String slug : new String[] {"new", "admin", "api", "join", "Teams", "settings", "signup"}) {
            assertError(slug, ErrorCode.TEAM_SLUG_RESERVED);
        }
    }

    @Test
    void 자동_주소는_규칙에_맞는다() {
        for (int i = 0; i < 100; i++) {
            String slug = TeamSlug.randomDefault();
            assertThat(slug).matches("^[a-z0-9]{10}$");
            assertThat(TeamSlug.validate(slug)).isEqualTo(slug);
        }
    }

    private static void assertError(String slug, ErrorCode code) {
        assertThatThrownBy(() -> TeamSlug.validate(slug))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(code);
    }
}

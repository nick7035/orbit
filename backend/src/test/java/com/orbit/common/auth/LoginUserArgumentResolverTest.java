package com.orbit.common.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** @LoginUser 에 회원 id 를 넣는 규칙: 출입증만 믿어요 */
class LoginUserArgumentResolverTest {

    static final String SECRET = "test-secret-0123456789-0123456789-abcdef";
    final JwtProvider jwt = new JwtProvider(SECRET, Duration.ofHours(24));
    /** DB 에 버전 칸이 없을 때처럼 (가짜 DB) */
    @SuppressWarnings("unchecked")
    final LoginUserArgumentResolver resolver = new LoginUserArgumentResolver(
            new UserTokens(jwt, mock(JdbcTemplate.class), mock(ObjectProvider.class)));

    @SuppressWarnings("unused")
    void handler(@LoginUser Long required, @LoginUser(required = false) Long optional) {
    }

    static MethodParameter param(int index) throws NoSuchMethodException {
        Method m = LoginUserArgumentResolverTest.class.getDeclaredMethod("handler", Long.class, Long.class);
        return new MethodParameter(m, index);
    }

    Object resolve(int index, String authorization, String xUserId) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (authorization != null) request.addHeader("Authorization", authorization);
        if (xUserId != null) request.addHeader("X-User-Id", xUserId);
        return resolver.resolveArgument(param(index), null, new ServletWebRequest(request), null);
    }

    void assertUnauthorized(int index, String authorization, String xUserId) {
        assertThatThrownBy(() -> resolve(index, authorization, xUserId))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }

    @Test
    void 진짜_출입증이면_그_안의_회원_id() throws Exception {
        String token = jwt.issue(42L, null).value();

        assertThat(resolve(0, "Bearer " + token, null)).isEqualTo(42L);
        assertThat(resolve(1, "bearer " + token, null)).isEqualTo(42L);
    }

    @Test
    void 출입증이_없으면_필수는_401_선택은_null() throws Exception {
        assertUnauthorized(0, null, null);
        assertThat(resolve(1, null, null)).isNull();
    }

    @SuppressWarnings("unused")
    void primitiveHandler(@LoginUser(required = false) long id) {
    }

    @Test
    void long_파라미터도_받고_출입증이_없으면_401() throws Exception {
        MethodParameter p = new MethodParameter(
                LoginUserArgumentResolverTest.class.getDeclaredMethod("primitiveHandler", long.class), 0);
        assertThat(resolver.supportsParameter(p)).isTrue();

        MockHttpServletRequest request = new MockHttpServletRequest();
        assertThatThrownBy(() -> resolver.resolveArgument(p, null, new ServletWebRequest(request), null))
                .isInstanceOf(BusinessException.class);
        request.addHeader("Authorization", "Bearer " + jwt.issue(42L, null).value());
        assertThat(resolver.resolveArgument(p, null, new ServletWebRequest(request), null)).isEqualTo(42L);
    }

    @Test
    void 예전_X_User_Id_헤더는_더_이상_믿지_않는다() {
        assertUnauthorized(0, null, "1");
    }

    @Test
    void 위조_만료_형식이_틀린_출입증은_선택이어도_401() {
        String expired = new JwtProvider(SECRET, Duration.ofHours(1),
                Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC)).issue(42L, null).value();
        String otherKey = new JwtProvider("another-secret-0123456789-0123456789-xyz", Duration.ofHours(1))
                .issue(42L, null).value();

        assertUnauthorized(1, "Bearer " + expired, null);
        assertUnauthorized(1, "Bearer " + otherKey, null);
        assertUnauthorized(1, "Bearer not-a-jwt", null);
        assertUnauthorized(1, "Basic abc", null);
    }
}

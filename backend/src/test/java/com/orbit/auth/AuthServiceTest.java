package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.orbit.auth.dto.LoginRequest;
import com.orbit.auth.dto.LoginResponse;
import com.orbit.common.auth.JwtProvider;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.User;
import com.orbit.user.UserRepository;

/** 로그인 규칙 확인 (DB 없이 돌아가요) */
class AuthServiceTest {

    UserRepository userRepository;
    PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4); // 테스트는 빠르게
    JwtProvider jwtProvider = new JwtProvider("test-secret-0123456789-0123456789-abcdef", Duration.ofHours(24));
    @SuppressWarnings("unchecked")
    UserTokens tokens = new UserTokens(jwtProvider, mock(JdbcTemplate.class), mock(ObjectProvider.class));
    AuthService authService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        authService = new AuthService(userRepository, passwordEncoder, tokens,
                org.springframework.transaction.support.TransactionOperations.withoutTransaction());
    }

    User member(long id, String email, String rawPassword) {
        User user = User.signUp(email, rawPassword == null ? null : passwordEncoder.encode(rawPassword), "김오빗");
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    @Test
    void 이메일과_비밀번호가_맞으면_출입증과_내_정보를_준다() {
        when(userRepository.findByEmail("orbit@example.com"))
                .thenReturn(Optional.of(member(7L, "orbit@example.com", "Example74!")));

        LoginResponse response = authService.login(new LoginRequest("  Orbit@Example.com ", "Example74!"));

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.user().id()).isEqualTo(7L);
        assertThat(tokens.verify(response.accessToken())).map(UserTokens.Session::userId).contains(7L);
    }

    @Test
    void 로그인_상태_유지를_켜면_30일_아니면_24시간() {
        when(userRepository.findByEmail("orbit@example.com"))
                .thenReturn(Optional.of(member(7L, "orbit@example.com", "Example74!")));

        assertExpiresAfter(true, Duration.ofDays(30));
        assertExpiresAfter(false, Duration.ofHours(24));
        assertExpiresAfter(null, Duration.ofHours(24));
    }

    void assertExpiresAfter(Boolean remember, Duration validity) {
        Instant expected = Instant.now().plus(validity);

        LoginResponse response = authService.login(new LoginRequest("orbit@example.com", "Example74!", remember));

        assertThat(response.expiresAt()).isCloseTo(expected, org.assertj.core.api.Assertions.within(1, ChronoUnit.MINUTES));
    }

    @Test
    void 비밀번호가_틀리면_LOGIN_FAILED() {
        when(userRepository.findByEmail("orbit@example.com"))
                .thenReturn(Optional.of(member(7L, "orbit@example.com", "Example74!")));

        assertLoginFailed(new LoginRequest("orbit@example.com", "wrong-password"));
    }

    @Test
    void 없는_이메일도_같은_LOGIN_FAILED_라서_가입_여부를_알_수_없다() {
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertLoginFailed(new LoginRequest("nobody@example.com", "Example74!"));
    }

    @Test
    void 비밀번호가_없는_회원은_로그인할_수_없다() {
        when(userRepository.findByEmail("social@example.com"))
                .thenReturn(Optional.of(member(8L, "social@example.com", null)));

        assertLoginFailed(new LoginRequest("social@example.com", "orbit-dummy-password"));
    }

    void assertLoginFailed(LoginRequest request) {
        assertThatThrownBy(() -> authService.login(request))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.LOGIN_FAILED);
    }
}

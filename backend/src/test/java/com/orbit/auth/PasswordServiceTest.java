package com.orbit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.auth.JwtProvider;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.mail.OrbitMailer;
import com.orbit.github.GitHubAccountRepository;
import com.orbit.github.GitHubAccountService;
import com.orbit.user.User;
import com.orbit.user.UserRepository;
import com.orbit.user.dto.ChangePasswordRequest;

/** 비밀번호 바꾸기 규칙 (DB 없이 돌아가요. 재설정·출입증 끊기는 PasswordDbTest) */
class PasswordServiceTest {

    final UserRepository users = mock(UserRepository.class);
    final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    final UserTokens tokens = mock(UserTokens.class);
    PasswordService service;
    User user;

    @BeforeEach
    void setUp() {
        service = new PasswordService(users, encoder, tokens, mock(EmailVerificationService.class),
                mock(GitHubAccountRepository.class), mock(GitHubAccountService.class), mock(OrbitMailer.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(com.orbit.phonepass.PhonePassService.class));
        user = User.signUp("orbit@example.com", encoder.encode("Example74!"), "김오빗");
        ReflectionTestUtils.setField(user, "id", 7L);
        when(users.findById(7L)).thenReturn(Optional.of(user));
        when(tokens.bumpVersion(7L)).thenReturn(OptionalInt.of(1));
        when(tokens.issue(7L, 1, false)).thenReturn(new JwtProvider.Token("new-token", Instant.now().plusSeconds(60)));
        when(tokens.issue(7L, 1, true)).thenReturn(new JwtProvider.Token("long-token", Instant.now().plus(Duration.ofDays(30))));
    }

    private void expect(ErrorCode code, String current, String next) {
        assertThatThrownBy(() -> service.change(7L, new ChangePasswordRequest(current, next), null))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    void 현재_비밀번호가_맞으면_바꾸고_새_출입증을_줘요() {
        var response = service.change(7L, new ChangePasswordRequest("Example74!", "orbit5678!"), null);

        assertThat(encoder.matches("orbit5678!", user.getPasswordHash())).isTrue();
        assertThat(response.sessionsRevoked()).isTrue();
        assertThat(response.token().accessToken()).isEqualTo("new-token");
    }

    @Test
    void 로그인_상태_유지였으면_새_출입증도_30일이에요() {
        var response = service.change(7L, new ChangePasswordRequest("Example74!", "orbit5678!", true, null), null);

        assertThat(response.token().accessToken()).isEqualTo("long-token");
        assertThat(response.token().expiresAt()).isAfter(Instant.now().plus(Duration.ofDays(29)));
        verify(tokens).issue(7L, 1, true);
    }

    @Test
    void 확인하는_사이_비밀번호가_바뀌면_저장하지_않고_401() {
        String before = user.getPasswordHash();
        when(tokens.currentVersion(7L)).thenReturn(0);
        when(tokens.lockVersion(7L)).thenReturn(1);

        expect(ErrorCode.UNAUTHORIZED, "Example74!", "orbit5678!");

        assertThat(user.getPasswordHash()).isEqualTo(before);
        verify(tokens, never()).bumpVersion(7L);
    }

    @Test
    void 틀리거나_같으면_안_바꾸고_10분에_5번까지만_해요() {
        String before = user.getPasswordHash();
        expect(ErrorCode.WRONG_PASSWORD, "wrong-pass", "orbit5678!");
        expect(ErrorCode.SAME_PASSWORD, "Example74!", "Example74!");
        for (int i = 0; i < PasswordService.MAX_CHANGES - 2; i++) {
            expect(ErrorCode.WRONG_PASSWORD, "wrong-pass", "orbit5678!");
        }
        expect(ErrorCode.PASSWORD_CHANGE_RATE_LIMITED, "Example74!", "orbit5678!");
        assertThat(user.getPasswordHash()).isEqualTo(before);
    }

    @Test
    void 현재_비밀번호_확인은_맞으면_통과하고_비밀번호는_그대로예요() {
        String before = user.getPasswordHash();

        service.checkCurrent(7L, "Example74!");

        assertThat(user.getPasswordHash()).isEqualTo(before);
    }

    @Test
    void 현재_비밀번호_확인이_틀리면_WRONG_PASSWORD() {
        assertThatThrownBy(() -> service.checkCurrent(7L, "wrong-pass"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.WRONG_PASSWORD));
    }

    @Test
    void 현재_비밀번호_확인은_10분에_10번까지예요() {
        for (int i = 0; i < PasswordService.MAX_CHECKS; i++) {
            try {
                service.checkCurrent(7L, "wrong-pass");
            } catch (BusinessException ignored) {
                // 틀려도 횟수는 세요
            }
        }
        assertThatThrownBy(() -> service.checkCurrent(7L, "Example74!"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PASSWORD_CHANGE_RATE_LIMITED));
    }
}

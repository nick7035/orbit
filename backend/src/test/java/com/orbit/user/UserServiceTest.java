package com.orbit.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.auth.EmailVerificationService;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.dto.SignupRequest;
import com.orbit.user.dto.UpdateProfileRequest;

/** 회원가입 규칙 확인 (DB 없이 돌아가요) */
class UserServiceTest {

    UserRepository userRepository;
    PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    UserService userService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        userService = new UserService(userRepository, passwordEncoder, mock(EmailVerificationService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(com.orbit.common.auth.ActiveUsers.class));
    }

    @Test
    void 비밀번호는_암호화해서_저장하고_이메일은_소문자로_맞춘다() {
        when(userRepository.existsByEmail("orbit@example.com")).thenReturn(false);

        var response = userService.signUp(new SignupRequest("  Orbit@Example.com ", "Example74!", " 김오빗 ", null));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(saved.capture());
        User user = saved.getValue();
        assertThat(user.getEmail()).isEqualTo("orbit@example.com");
        assertThat(user.getName()).isEqualTo("김오빗");
        assertThat(user.getPasswordHash()).isNotEqualTo("Example74!").startsWith("$2");
        assertThat(passwordEncoder.matches("Example74!", user.getPasswordHash())).isTrue();
        assertThat(response.email()).isEqualTo("orbit@example.com");
    }

    @Test
    void 소셜_회원용_대신_주소로는_가입할_수_없다() {
        for (String email : new String[] {"kakao_123@kakao.orbit.local", "github_9@USERS.noreply.github.com"}) {
            assertThatThrownBy(() -> userService.signUp(new SignupRequest(email, "Example74!", "김오빗", null)))
                    .as(email)
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }

    @Test
    void 이미_가입된_이메일이면_EMAIL_DUPLICATED() {
        when(userRepository.existsByEmail("orbit@example.com")).thenReturn(true);

        assertThatThrownBy(() -> userService.signUp(new SignupRequest("orbit@example.com", "Example74!", "김오빗", null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.EMAIL_DUPLICATED);
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void 동시에_같은_이메일로_가입해_DB가_막아도_EMAIL_DUPLICATED() {
        when(userRepository.existsByEmail("orbit@example.com")).thenReturn(false);
        when(userRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThatThrownBy(() -> userService.signUp(new SignupRequest("orbit@example.com", "Example74!", "김오빗", null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.EMAIL_DUPLICATED);
    }

    @Test
    void 이메일_중복_확인은_대소문자를_무시한다() {
        when(userRepository.existsByEmail("orbit@example.com")).thenReturn(true);

        assertThat(userService.isEmailAvailable("ORBIT@example.com")).isFalse();
        assertThat(userService.isEmailAvailable("new@example.com")).isTrue();
    }

    // ── 내 정보 ──

    User member(String rawPassword) {
        User user = User.signUp("orbit@example.com", passwordEncoder.encode(rawPassword), "김오빗");
        ReflectionTestUtils.setField(user, "id", 7L);
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        return user;
    }

    @Test
    void 이름과_별명을_바꾸고_별명이_있으면_별명을_보여_준다() {
        member("Example74!");

        var response = userService.updateProfile(7L, new UpdateProfileRequest(" 김오빗2 ", " 오빗 "));

        assertThat(response.name()).isEqualTo("김오빗2");
        assertThat(response.nickname()).isEqualTo("오빗");
        assertThat(response.displayName()).isEqualTo("오빗");
    }

    @Test
    void 별명을_비우면_지워지고_이름이_보인다() {
        member("Example74!");

        var response = userService.updateProfile(7L, new UpdateProfileRequest("김오빗", "  "));

        assertThat(response.nickname()).isNull();
        assertThat(response.displayName()).isEqualTo("김오빗");
    }

    @Test
    void 탈퇴한_회원이면_USER_NOT_FOUND() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.me(99L))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND);
    }
}

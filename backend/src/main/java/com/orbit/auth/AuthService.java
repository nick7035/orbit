package com.orbit.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.auth.dto.LoginRequest;
import com.orbit.auth.dto.LoginResponse;
import com.orbit.common.auth.JwtProvider;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.User;
import com.orbit.user.UserRepository;
import com.orbit.user.UserService;
import com.orbit.user.dto.UserResponse;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final UserTokens tokens;
    /** 없는 이메일일 때도 비밀번호 비교를 한 번 해서, 응답 시간으로 가입 여부를 알 수 없게 해요 */
    private final String dummyHash;
    /** 버전과 비밀번호를 같은 시점에서 읽는 짧은 읽기 */
    private final TransactionOperations snapshot;

    /** 버전과 회원 (없으면 null) */
    private record Found(int version, User user) {
    }

    @Autowired
    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, UserTokens tokens,
                       PlatformTransactionManager transactions) {
        this(userRepository, passwordEncoder, tokens, snapshotOf(transactions));
    }

    private static TransactionOperations snapshotOf(PlatformTransactionManager transactions) {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.setReadOnly(true);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return tx;
    }

    AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, UserTokens tokens,
                TransactionOperations snapshot) {
        this.snapshot = snapshot;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.dummyHash = passwordEncoder.encode("orbit-dummy-password");
    }

    /**
     * 이메일 로그인: 이메일로 회원 찾기 → 비밀번호 확인 → 출입증 발급.
     * 이메일이 없거나, 비밀번호가 틀리거나, 소셜 로그인 전용 회원이면 모두 같은 LOGIN_FAILED 를 줘요.
     * 버전과 비밀번호는 같은 시점의 것을 읽어요 (REPEATABLE READ). 그 사이에 재설정이 끝나도 어긋나지 않아요.
     * 비밀번호 비교(BCrypt)는 오래 걸려서 읽기를 끝낸 뒤에 해요. 안 그러면 로그인이 몰릴 때 DB 연결이 모자라요 (검수 M-2).
     */
    public LoginResponse login(LoginRequest request) {
        String email = UserService.normalizeEmail(request.email());
        // 회원(비밀번호)을 읽기 전에 버전을 읽어요. 확인하는 사이 비밀번호가 바뀌면 이 출입증은 통과하지 못해요
        Found found = snapshot.execute(status ->
                new Found(tokens.versionByEmail(email), userRepository.findByEmail(email).orElse(null)));
        User user = found.user();
        String hash = user != null && user.getPasswordHash() != null ? user.getPasswordHash() : dummyHash;
        boolean matches = passwordEncoder.matches(request.password(), hash);

        if (user == null || user.getPasswordHash() == null || !matches) {
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }
        JwtProvider.Token token = tokens.issue(user.getId(), found.version(), Boolean.TRUE.equals(request.remember()));
        return new LoginResponse(token.value(), "Bearer", token.expiresAt(), UserResponse.from(user));
    }
}

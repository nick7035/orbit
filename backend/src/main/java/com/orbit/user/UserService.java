package com.orbit.user;

import java.util.Locale;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.auth.EmailVerificationService;
import com.orbit.auth.EmailVerificationService.Purpose;
import com.orbit.common.auth.ActiveUsers;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.dto.SignupRequest;
import com.orbit.user.dto.UpdateProfileRequest;
import com.orbit.user.dto.UserResponse;

@Service
@Transactional(readOnly = true)
public class UserService {

    private static final String LEFT_DOMAIN = "@left.orbit.local";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    private final EmailVerificationService verification;
    private final TransactionTemplate tx;
    private final ActiveUsers activeUsers;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                       EmailVerificationService verification, TransactionTemplate tx,
                       ActiveUsers activeUsers) {
        this.activeUsers = activeUsers;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.verification = verification;
        this.tx = tx;
    }

    /**
     * 이메일 회원가입: 중복 확인 → (인증이 켜져 있으면) 코드 확인 → 비밀번호 암호화 → 저장.
     * 코드 확인이 따로 commit 해야 틀린 횟수가 남아서, 이 메서드는 트랜잭션을 열지 않아요.
     * 이미 열린 트랜잭션 안에서 부르지 마세요.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public UserResponse signUp(SignupRequest request) {
        String email = normalizeEmail(request.email());
        // 소셜 회원용 대신 주소(github_…@users.noreply.github.com, kakao_…@kakao.orbit.local)는 이메일 가입에 못 써요.
        // 인증 메일(V38)이 꺼진 DB 에서 먼저 가입해 두면 그 소셜 계정을 가로챌 수 있어서예요 (검수 L-4)
        if (isPlaceholderEmail(email)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "이 이메일로는 가입할 수 없어요");
        }
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
        }

        boolean verify = verification.enabled();
        if (verify) {
            verification.check(email, Purpose.SIGNUP, null, request.code());
        }

        User user = User.signUp(email, passwordEncoder.encode(request.password()), request.name().strip());
        try {
            // 같은 이메일로 동시에 가입하면 위 확인을 둘 다 통과할 수 있어요. 그때는 DB 의 중복 금지가 막아 줘요.
            tx.executeWithoutResult(status -> {
                userRepository.saveAndFlush(user);
                if (verify) {
                    verification.markVerified(user.getId());
                }
            });
        } catch (DataIntegrityViolationException e) {
            throw verify
                    ? new BusinessException(ErrorCode.EMAIL_DUPLICATED, "이미 가입된 이메일이에요. 다른 이메일로 가입하거나 로그인해 주세요")
                    : new BusinessException(ErrorCode.EMAIL_DUPLICATED);
        }
        return UserResponse.from(user);
    }

    /** 가입할 수 있는 이메일인지 (true = 아직 아무도 안 씀) */
    public boolean isEmailAvailable(String email) {
        return !userRepository.existsByEmail(normalizeEmail(email));
    }

    /** 내 정보 */
    public UserResponse me(Long userId) {
        return myResponse(findUser(userId));
    }

    /** 내 정보 수정: 이름·별명 */
    @Transactional
    public UserResponse updateProfile(Long userId, UpdateProfileRequest request) {
        activeUsers.lock(userId); // 방금 탈퇴했으면 지운 이름이 다시 적히지 않게
        User user = findUser(userId);
        user.changeProfile(request.name(), request.nickname());
        userRepository.flush(); // 수정 시각(updated_at)을 응답 전에 반영
        return myResponse(user);
    }

    /** 내 이메일로 인증 코드 보내기. 메일을 DB 연결 없이 보내야 해서 트랜잭션을 열지 않아요. 이미 열린 트랜잭션 안에서 부르지 마세요 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void sendMyEmailCode(Long userId) {
        verification.send(unverifiedEmail(userId), Purpose.VERIFY, userId);
    }

    /** 내 이메일 인증. 이미 열린 트랜잭션 안에서 부르지 마세요 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void verifyMyEmail(Long userId, String code) {
        verification.check(unverifiedEmail(userId), Purpose.VERIFY, userId, code);
    }

    private String unverifiedEmail(Long userId) {
        verification.requireEnabled();
        User user = findUser(userId);
        if (isPlaceholderEmail(user.getEmail())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "메일을 받을 수 있는 이메일이 아니라서 인증할 수 없어요");
        }
        if (verification.isVerified(userId)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "이미 인증한 이메일이에요");
        }
        return user.getEmail();
    }

    /** 내 정보 응답 (사진 올리기·지우기도 같은 모양으로 돌려줘요) */
    public UserResponse myResponse(User user) {
        Boolean verified = !verification.enabled() || isPlaceholderEmail(user.getEmail())
                ? null : verification.isVerified(user.getId());
        return UserResponse.from(user).forMe(verified, user.getPasswordHash() != null);
    }

    /** 출입증은 진짜인데 그사이 탈퇴한 회원이면 USER_NOT_FOUND */
    private User findUser(Long userId) {
        return userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }

    /** 소셜 로그인에서 이메일을 못 받았을 때 대신 넣은 주소 (메일을 받을 수 없어요) */
    public static boolean isPlaceholderEmail(String email) {
        String lower = email.toLowerCase(Locale.ROOT);
        return lower.endsWith("@users.noreply.github.com") || lower.endsWith("@kakao.orbit.local")
                || lower.endsWith(LEFT_DOMAIN);
    }

    /** 탈퇴한 회원의 이메일 칸에 대신 넣는 주소 (이메일은 비울 수 없고 겹칠 수도 없어요) */
    public static String leftEmail(long userId) {
        return "left_" + userId + LEFT_DOMAIN;
    }

    /** 대소문자·앞뒤 공백이 달라도 같은 이메일로 봐요 (Orbit@Example.com = orbit@example.com) */
    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}

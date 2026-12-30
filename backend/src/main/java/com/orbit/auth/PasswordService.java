package com.orbit.auth;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.OptionalInt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.auth.EmailVerificationService.Purpose;
import com.orbit.auth.dto.LoginResponse;
import com.orbit.auth.dto.PasswordChangeResponse;
import com.orbit.common.SlidingWindow;
import com.orbit.common.auth.JwtProvider;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.mail.OrbitMailer;
import com.orbit.github.GitHubAccountRepository;
import com.orbit.github.GitHubAccountService;
import com.orbit.phonepass.PhonePassService;
import com.orbit.user.User;
import com.orbit.user.UserRepository;
import com.orbit.user.UserService;
import com.orbit.user.dto.ChangePasswordRequest;
import com.orbit.user.dto.UserResponse;

/**
 * 비밀번호 바꾸기(내 정보)와 다시 설정하기(메일 코드). 바꾸면 그 회원의 다른 로그인을 모두 끊어요.
 *
 * <p>BCrypt 와 메일은 DB 연결을 잡지 않게 트랜잭션 밖에서 하고, 저장만 트랜잭션으로 묶어요.
 */
@Service
public class PasswordService {

    private static final Logger log = LoggerFactory.getLogger(PasswordService.class);
    static final int MAX_CHANGES = 5;
    static final int MAX_CHECKS = 10;

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final UserTokens tokens;
    private final EmailVerificationService verification;
    private final GitHubAccountRepository oauthAccounts;
    private final GitHubAccountService github;
    private final OrbitMailer mailer;
    private final TransactionTemplate tx;
    private final PhonePassService phones;
    private final SlidingWindow changes = new SlidingWindow(Duration.ofMinutes(10));
    private final SlidingWindow checks = new SlidingWindow(Duration.ofMinutes(10));

    public PasswordService(UserRepository users, PasswordEncoder passwordEncoder, UserTokens tokens,
                           EmailVerificationService verification, GitHubAccountRepository oauthAccounts,
                           GitHubAccountService github, OrbitMailer mailer, TransactionTemplate tx,
                           PhonePassService phones) {
        this.phones = phones;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.verification = verification;
        this.oauthAccounts = oauthAccounts;
        this.github = github;
        this.mailer = mailer;
        this.tx = tx;
    }

    /**
     * 내 정보에서 바꾸기 전에 지금 비밀번호만 확인해요 (화면이 맞을 때만 새 비밀번호 칸을 보여 줘요).
     * 비밀번호를 맞혀 보는 데 쓰이지 않게 바꾸기와 따로 10분에 {@value #MAX_CHECKS}번까지만 받아요
     */
    public void checkCurrent(long userId, String currentPassword) {
        if (!checks.tryAcquire(Long.toString(userId), MAX_CHECKS)) {
            throw new BusinessException(ErrorCode.PASSWORD_CHANGE_RATE_LIMITED);
        }
        User user = findUser(userId);
        if (user.getPasswordHash() == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.WRONG_PASSWORD);
        }
    }

    /**
     * 내 정보에서 바꾸기: 현재 비밀번호 확인 → 저장 → 지금 쓰는 사람에게 새 출입증.
     * phoneCookie 는 바꾸는 휴대폰의 등록 쿠키예요 (없으면 null). 그 휴대폰의 등록만 남겨요
     */
    public PasswordChangeResponse change(long userId, ChangePasswordRequest request, String phoneCookie) {
        if (!changes.tryAcquire(Long.toString(userId), MAX_CHANGES)) {
            throw new BusinessException(ErrorCode.PASSWORD_CHANGE_RATE_LIMITED);
        }
        // 비밀번호를 읽기 전에 버전을 읽어요. 확인하는 사이 재설정되면 저장하지 않아요
        int before = tokens.currentVersion(userId);
        User user = findUser(userId);
        if (user.getPasswordHash() == null
                || !passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.WRONG_PASSWORD);
        }
        if (request.newPassword().equals(request.currentPassword())) {
            throw new BusinessException(ErrorCode.SAME_PASSWORD);
        }
        String hash = passwordEncoder.encode(request.newPassword());

        Saved saved = tx.execute(status -> {
            if (tokens.lockVersion(userId) != before) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED);
            }
            User fresh = findUser(userId);
            fresh.changePassword(hash);
            users.flush();
            OptionalInt version = tokens.bumpVersion(userId);
            version.ifPresent(after -> phones.keep(userId, phoneCookie, before, after));
            return new Saved(fresh, version,
                    Boolean.TRUE.equals(request.unlinkSocial()) ? unlinkSocial(userId) : null);
        });

        afterChange(saved);
        boolean remember = Boolean.TRUE.equals(request.remember());
        JwtProvider.Token token = saved.version().isPresent()
                ? tokens.issue(userId, saved.version().getAsInt(), remember) : tokens.issue(userId, remember);
        return new PasswordChangeResponse(
                new LoginResponse(token.value(), "Bearer", token.expiresAt(), UserResponse.from(saved.user())),
                saved.version().isPresent());
    }

    /**
     * 재설정 코드 보내기. 없는 이메일·대체 이메일이면 아무것도 보내지 않고 똑같이 성공해요.
     * 60초 안에 다시 부르면 가입한 이메일만 429 가 나서 가입 여부가 드러나는데, 가입 화면의 중복 확인으로 이미 알 수 있어서 그대로 둬요.
     */
    public void sendResetCode(String rawEmail) {
        verification.requireEnabled();
        User user = users.findByEmail(UserService.normalizeEmail(rawEmail)).orElse(null);
        if (user != null && !UserService.isPlaceholderEmail(user.getEmail())) {
            verification.send(user.getEmail(), Purpose.RESET, user.getId());
        }
    }

    /**
     * 메일 코드로 다시 설정. 메일함을 가진 사람이니 이메일 인증도 해 줘요.
     * 인증 안 된 계정(남이 먼저 가입해 둔 계정일 수 있어요)이었으면 연결돼 있던 소셜 로그인도 모두 지워요.
     * 인증된 계정은 unlinkSocial 을 골랐을 때만 지워요.
     */
    public void reset(String rawEmail, String code, String newPassword, boolean unlinkSocial) {
        verification.requireEnabled();
        EmailVerificationService.requireCodeFormat(code);
        User user = users.findByEmail(UserService.normalizeEmail(rawEmail))
                .filter(u -> !UserService.isPlaceholderEmail(u.getEmail()))
                .orElseThrow(() -> new BusinessException(ErrorCode.EMAIL_CODE_EXPIRED));
        long userId = user.getId();
        verification.check(user.getEmail(), Purpose.RESET, userId, code);
        String hash = passwordEncoder.encode(newPassword);

        Saved saved = tx.execute(status -> {
            User fresh = findUser(userId);
            fresh.changePassword(hash);
            users.flush(); // 여기서 회원 행이 잠겨요 (소셜 연결 저장과 순서가 생겨요)
            OptionalInt version = tokens.bumpVersion(userId);
            boolean first = !verification.isVerified(userId);
            if (first) {
                verification.markVerified(userId);
            }
            return new Saved(fresh, version, first || unlinkSocial ? unlinkSocial(userId) : null);
        });
        afterChange(saved);
    }

    /** 연결된 카카오 · GitHub 를 모두 지우고, 저장한 뒤에 없앨 GitHub 권한(암호화된 값)을 돌려줘요. 트랜잭션 안에서만 */
    private String unlinkSocial(long userId) {
        String githubToken = oauthAccounts.find(userId).map(GitHubAccountRepository.Account::tokenEnc).orElse(null);
        oauthAccounts.deleteAllLinks(userId);
        return githubToken;
    }

    private record Saved(User user, OptionalInt version, String githubTokenEnc) {
    }

    /** 저장한 뒤: 예전 출입증 끊기 → 알림 메일과 GitHub 권한 지우기는 기다리지 않아요 */
    private void afterChange(Saved saved) {
        saved.version().ifPresent(version -> tokens.notifyRevoked(saved.user().getId(), version));
        String email = saved.user().getEmail();
        String when = ZonedDateTime.now(ZoneId.of("Asia/Seoul")).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        Thread.ofVirtual().name("password-notice").start(() -> {
            if (saved.githubTokenEnc() != null) {
                try {
                    github.revokeStored(saved.githubTokenEnc());
                } catch (RuntimeException e) {
                    log.warn("GitHub 권한을 지우지 못했어요: {}", e.getMessage()); // 알림 메일은 이어서 보내요
                }
            }
            if (!UserService.isPlaceholderEmail(email)) {
                mailer.sendNotice(email, "[Orbit] 비밀번호가 바뀌었어요",
                        when + " (KST) 에 Orbit 비밀번호가 바뀌었어요.\n\n"
                                + "본인이 바꾼 게 아니라면 바로 비밀번호 찾기로 다시 설정해 주세요.\n");
            }
        });
    }

    private User findUser(long userId) {
        return users.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }
}

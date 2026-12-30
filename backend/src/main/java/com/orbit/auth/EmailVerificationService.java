package com.orbit.auth;

import java.security.SecureRandom;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.mail.OrbitMailer;
import com.orbit.github.TokenCrypto;
import com.orbit.user.UserService;

/**
 * 메일로 보낸 6자리 인증 코드.
 *
 * <p>{@link #send} 와 {@link #check} 는 스스로 트랜잭션을 열어요. 트랜잭션 안에서 부르지 마세요:
 * 틀린 횟수는 실패 응답과 상관없이 저장돼야 하고, 메일은 DB 연결을 놓은 뒤에 보내야 해요.
 */
@Service
public class EmailVerificationService {

    public enum Purpose { SIGNUP, VERIFY, RESET }

    static final int MAX_ATTEMPTS = 5;
    static final int DAILY_PER_EMAIL = 10;
    static final int DAILY_TOTAL = 400; // Gmail 은 하루 500통까지
    /** 가입 메일은 여기까지만. 나머지는 이미 가입한 사람의 비밀번호 찾기 · 이메일 인증 몫으로 남겨요 (검수 H-26) */
    static final int DAILY_SIGNUP = 300;

    private enum Status { OK, EXPIRED, LOCKED, WRONG }

    private record Outcome(Status status, int remaining) {
    }

    private final EmailVerificationRepository repo;
    private final OrbitMailer mailer;
    private final TokenCrypto crypto;
    private final TransactionTemplate tx;
    private final SecureRandom random = new SecureRandom();

    public EmailVerificationService(EmailVerificationRepository repo, OrbitMailer mailer, TokenCrypto crypto,
                                    TransactionTemplate tx) {
        this.repo = repo;
        this.mailer = mailer;
        this.crypto = crypto;
        this.tx = tx;
    }

    public boolean enabled() {
        return repo.ready();
    }

    public void requireEnabled() {
        if (!enabled()) {
            throw new BusinessException(ErrorCode.EMAIL_VERIFICATION_NOT_READY);
        }
    }

    public boolean isVerified(long userId) {
        return repo.isVerified(userId);
    }

    public void markVerified(long userId) {
        repo.markVerified(userId);
    }

    /** 새 코드를 만들어 메일로 보내요. userId 는 내 이메일 인증(VERIFY)일 때만 */
    public void send(String rawEmail, Purpose purpose, Long userId) {
        requireNoTransaction();
        requireEnabled();
        String email = UserService.normalizeEmail(rawEmail);
        String code = String.format("%06d", random.nextInt(1_000_000));
        Long id = tx.execute(status -> {
            repo.lock("email-verify:" + purpose + ":" + email);
            repo.lock("email-verify:total"); // 하루 한도를 동시에 넘지 못하게. 늘 이메일 다음에 잠가요
            repo.deleteOld();
            repo.secondsUntilResend(email, purpose.name()).ifPresent(seconds -> {
                throw new BusinessException(ErrorCode.EMAIL_CODE_TOO_SOON,
                        "방금 코드를 보냈어요. " + seconds + "초 뒤에 다시 받을 수 있어요");
            });
            int total = repo.sentToday();
            if (repo.sentTodayTo(email) >= DAILY_PER_EMAIL || total >= DAILY_TOTAL
                    || purpose == Purpose.SIGNUP && total >= DAILY_SIGNUP) {
                throw new BusinessException(ErrorCode.EMAIL_CODE_LIMIT);
            }
            return repo.insert(email, purpose.name(), userId, crypto.sign(signed(purpose, email, code)));
        });
        String what = switch (purpose) {
            case SIGNUP -> "Orbit 회원가입 인증 코드예요";
            case VERIFY -> "Orbit 이메일 인증 코드예요";
            case RESET -> "Orbit 비밀번호 재설정 인증 코드예요";
        };
        String body = what + "\n\n" + code + "\n\n10분 안에 입력해 주세요.\n요청하지 않았다면 이 메일을 무시해 주세요.\n";
        try {
            mailer.sendCode(email, "[Orbit] 인증 코드 " + code, body, code);
        } catch (RuntimeException e) {
            // 못 보낸 코드만 못 쓰게 해요. 먼저 받은 코드는 살아 있고, 행은 남겨서 60초·하루 제한에는 그대로 세요
            tx.executeWithoutResult(status -> repo.consume(id));
            throw e;
        }
        // 새 코드가 간 뒤에야 먼저 보낸 코드를 못 쓰게 해요
        tx.executeWithoutResult(status -> repo.consumeOthers(email, purpose.name(), id));
    }

    /** 코드가 맞으면 써 버려요. 내 이메일 인증이면 같은 트랜잭션에서 회원에게 인증 표시를 해요 */
    public void check(String rawEmail, Purpose purpose, Long userId, String rawCode) {
        requireNoTransaction();
        requireEnabled();
        String email = UserService.normalizeEmail(rawEmail);
        String code = requireCodeFormat(rawCode);
        // 여기서 예외를 던지면 틀린 횟수가 되돌려져요. 결과만 돌려주고 commit 뒤에 던져요
        Outcome outcome = tx.execute(status -> {
            EmailVerificationRepository.Code row = repo.latestForUpdate(email, purpose.name(), userId).orElse(null);
            if (row == null || row.expired()) {
                return new Outcome(Status.EXPIRED, 0);
            }
            if (row.attempts() >= MAX_ATTEMPTS) {
                return new Outcome(Status.LOCKED, 0);
            }
            if (!crypto.verify(signed(purpose, email, code), row.codeHash())) {
                repo.addAttempt(row.id());
                int remaining = MAX_ATTEMPTS - row.attempts() - 1;
                return new Outcome(remaining > 0 ? Status.WRONG : Status.LOCKED, remaining);
            }
            repo.consume(row.id());
            if (purpose == Purpose.VERIFY && userId != null) {
                repo.markVerified(userId);
            }
            return new Outcome(Status.OK, 0);
        });
        switch (outcome.status()) {
            case EXPIRED -> throw new BusinessException(ErrorCode.EMAIL_CODE_EXPIRED);
            case LOCKED -> throw new BusinessException(ErrorCode.EMAIL_CODE_LOCKED);
            case WRONG -> throw new BusinessException(ErrorCode.EMAIL_CODE_WRONG,
                    "인증 코드가 맞지 않아요 (남은 " + outcome.remaining() + "번)");
            case OK -> { }
        }
    }

    /** 공백을 뺀 6자리 숫자가 아니면 EMAIL_CODE_FORMAT (틀린 횟수는 세지 않아요) */
    static String requireCodeFormat(String rawCode) {
        String code = rawCode == null ? "" : rawCode.replaceAll("\\s", "");
        if (!code.matches("\\d{6}")) {
            throw new BusinessException(ErrorCode.EMAIL_CODE_FORMAT);
        }
        return code;
    }

    /** 바깥 트랜잭션에 합쳐지면 틀린 횟수가 되돌려지고, 메일을 보내는 동안 DB 연결을 잡아요. 바로 실패시켜요 */
    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("인증 코드는 트랜잭션 밖에서 보내고 확인해야 해요");
        }
    }

    private static String signed(Purpose purpose, String email, String code) {
        return purpose + "|" + email + "|" + code;
    }
}

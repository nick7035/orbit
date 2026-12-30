package com.orbit.phonepass;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.InvalidKeyException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 등록한 휴대폰. 쿠키를 만들고 확인하는 곳은 여기 하나예요.
 *
 * <p>쿠키는 base64url(무작위 32바이트 + HMAC 앞 16바이트) 64자예요. 지어낸 쿠키는 DB 를 읽지 않고 걸러요.
 */
@Service
public class PhonePassService {

    public static final String COOKIE = "__Host-orbit-phone";
    /** 입구(Caddy)가 어디로 들어왔는지 알려 주는 표시 */
    public static final String GATE_HEADER = "X-Orbit-Gate";
    static final int MAX_PHONES = 3;
    static final int DAYS = 30;

    private static final Pattern SHAPE = Pattern.compile("[A-Za-z0-9_-]{64}");
    private static final int RANDOM = 32;
    private static final int SIGNATURE = 16;
    private static final String DEFAULT_NAME = "안드로이드 휴대폰";

    public record Current(String state, OffsetDateTime expiresAt) {
    }

    public record Phone(long id, String name, OffsetDateTime createdAt, OffsetDateTime lastSeenAt,
                        OffsetDateTime expiresAt, boolean current) {
    }

    public record Status(String gate, Current current, List<Phone> phones) {
    }

    public record Seen(String gate, Current current) {
    }

    private static final Current NONE = new Current("none", null);

    private final PhonePassRepository repo;
    private final UserTokens tokens;
    private final boolean enabled;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    PhonePassService(PhonePassRepository repo, UserTokens tokens,
                     @Value("${orbit.phone-pass.enabled:false}") boolean enabled,
                     @Value("${app.jwt.secret}") String secret) {
        this.repo = repo;
        this.tokens = tokens;
        this.enabled = enabled;
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** inside(허용된 와이파이) · pass(등록한 휴대폰) 말고는 없는 것으로 봐요 */
    public static String gate(String header) {
        return "inside".equals(header) || "pass".equals(header) ? header : null;
    }

    public static ResponseCookie cookie(String value) {
        return cookie(value, Duration.ofDays(DAYS));
    }

    public static ResponseCookie clearedCookie() {
        return cookie("", Duration.ZERO);
    }

    private static ResponseCookie cookie(String value, Duration age) {
        // __Host- 쿠키라서 늘 Secure 예요
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(true).sameSite("Lax").path("/")
                .maxAge(age).build();
    }

    String issue() {
        byte[] bytes = new byte[RANDOM + SIGNATURE];
        byte[] seed = new byte[RANDOM];
        random.nextBytes(seed);
        System.arraycopy(seed, 0, bytes, 0, RANDOM);
        System.arraycopy(sign(seed), 0, bytes, RANDOM, SIGNATURE);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private byte[] sign(byte[] seed) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update("orbit-phone-pass:".getBytes(StandardCharsets.UTF_8));
            return Arrays.copyOf(mac.doFinal(seed), SIGNATURE);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 우리가 만든 쿠키면 DB 에 적어 둔 모양(SHA-256)으로 바꿔요. 아니면 empty */
    public Optional<String> hash(String cookie) {
        if (cookie == null || !SHAPE.matcher(cookie).matches()) {
            return Optional.empty();
        }
        byte[] bytes = Base64.getUrlDecoder().decode(cookie);
        byte[] signature = Arrays.copyOfRange(bytes, RANDOM, bytes.length);
        if (!MessageDigest.isEqual(sign(Arrays.copyOf(bytes, RANDOM)), signature)) {
            return Optional.empty();
        }
        try {
            return Optional.of(HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(cookie.getBytes(StandardCharsets.US_ASCII))));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean available() {
        return enabled && repo.ready();
    }

    /** 입구가 물어봐요. 스위치와 서명을 DB 보다 먼저 봐요 */
    boolean check(String cookie) {
        if (!enabled) {
            return false;
        }
        Optional<String> hash = hash(cookie);
        return hash.isPresent() && repo.ready() && repo.find(hash.get()).isPresent();
    }

    Status status(long userId, String gate, String cookie) {
        if (!enabled) {
            return new Status(null, NONE, List.of());
        }
        // 켜 뒀는데 확인을 못 하면 0대로 보이지 않게 오류로 답해요
        if (!repo.ready()) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        String hash = hash(cookie).orElse(null);
        return new Status(gate, current(userId, hash), repo.list(userId, hash));
    }

    private Current current(long userId, String hash) {
        if (hash == null) {
            return NONE;
        }
        return repo.find(hash).map(pass -> pass.userId() == userId
                ? new Current("mine", pass.expiresAt()) : new Current("other", null)).orElse(NONE);
    }

    /** 이 휴대폰에서 앱을 열었어요. 와이파이에서만 기한이 늘어요. extended 면 쿠키를 다시 줘요 */
    record Touch(Seen seen, boolean extended) {
    }

    Touch seen(long userId, String gate, String cookie) {
        if (!available()) {
            return new Touch(new Seen(null, NONE), false);
        }
        String hash = hash(cookie).orElse(null);
        boolean inside = "inside".equals(gate);
        boolean mine = hash != null && repo.touch(userId, hash, inside);
        return new Touch(new Seen(gate, current(userId, hash)), mine && inside);
    }

    /** 등록하고 새 쿠키 값을 돌려줘요. 거절되면 지운 것까지 모두 되돌아가요 */
    @Transactional
    public String register(UserTokens.Session session, String gate, String userAgent, String cookie, String name) {
        if (!available()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "지금은 휴대폰을 등록할 수 없어요");
        }
        // 등록한 휴대폰으로 들어와서 또 등록하면, 주인이 끊어도 계속 들어올 수 있어요
        if (!"inside".equals(gate)) {
            throw new BusinessException(ErrorCode.PHONE_PASS_WIFI_ONLY);
        }
        if (userAgent == null || !userAgent.contains("Android")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "안드로이드 휴대폰에서 켜 주세요");
        }
        long userId = session.userId();
        // 잠금을 기다리는 사이 비밀번호가 바뀌었으면 이 로그인으로는 등록하지 않아요
        if (tokens.lockVersion(userId) != session.version()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        repo.clear(userId, session.version(), hash(cookie).orElse(null));
        if (repo.count(userId) >= MAX_PHONES) {
            throw new BusinessException(ErrorCode.PHONE_PASS_FULL);
        }
        String value = issue();
        repo.insert(userId, hash(value).orElseThrow(), name(name), session.version());
        return value;
    }

    private static String name(String raw) {
        String clean = raw == null ? "" : raw.replaceAll("[\\p{Cc}\\p{Cf}\\p{Cs}]", "").strip();
        if (clean.codePointCount(0, clean.length()) > 40) {
            clean = clean.substring(0, clean.offsetByCodePoints(0, 40)).strip();
        }
        return clean.isEmpty() ? DEFAULT_NAME : clean;
    }

    /** 내 휴대폰 하나 끊기. 남의 번호는 안 지워져요 */
    void remove(long userId, long id) {
        // 못 지웠는데 성공이라고 하면 잃어버린 휴대폰이 계속 열려요. 오류는 그대로 올려요
        repo.delete(userId, id);
    }

    /** 이 휴대폰의 등록 끊기. 다른 계정이 등록한 것이어도 돼요 */
    void removeCurrent(String cookie) {
        hash(cookie).ifPresent(repo::deleteByHash);
    }

    /** 비밀번호를 바꾸는 트랜잭션 안에서 불러요. 바꾼 그 휴대폰의 등록만 새 버전으로 고쳐요 */
    public void keep(long userId, String cookie, int before, int after) {
        hash(cookie).ifPresent(hash -> {
            if (repo.ready()) {
                repo.keep(userId, hash, before, after);
            }
        });
    }

    /** 열려 있는 실시간 연결 중 아직 살아 있는 것. 기능이 꺼졌으면 모두 풀린 것이에요 */
    public Set<String> live(Collection<String> hashes) {
        return enabled ? repo.live(hashes) : Set.of();
    }
}

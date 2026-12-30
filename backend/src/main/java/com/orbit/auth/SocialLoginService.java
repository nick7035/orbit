package com.orbit.auth;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.auth.dto.LoginResponse;
import com.orbit.common.auth.JwtProvider;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.github.GitHubAccountRepository;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.TokenCrypto;
import com.orbit.user.User;
import com.orbit.user.UserRepository;
import com.orbit.user.UserService;
import com.orbit.user.dto.UserResponse;

/**
 * 소셜 로그인 (GitHub · 카카오).
 *
 * <ol>
 *   <li>화면이 {@link #start} 로 로그인 주소를 받아 그리로 이동해요</li>
 *   <li>GitHub/카카오가 code 와 state 를 붙여 콜백 주소로 돌려보내요</li>
 *   <li>code 로 회원 정보를 받아 Orbit 회원을 찾거나(같은 제공자 계정 → 같은 확인된 이메일 순) 새로 만들고,
 *       60초짜리 암호화 교환권을 HttpOnly 쿠키에 담아 화면의 /login/oauth#redirect=...&amp;provider=... 로 돌려보내요.
 *       처음 보는 카카오는 바로 만들지 않고 /login/kakao 에서 "계정이 있어요 / 처음이에요"를 물어요
 *       (카카오는 이메일을 주지 않아 기존 계정을 찾을 수 없어요)</li>
 *   <li>화면이 {@link #exchange} 를 부르면 교환권 쿠키를 지우고 출입증(JWT)을 응답 본문으로 줘요.
 *       출입증은 주소·Location 헤더에 넣지 않아요</li>
 * </ol>
 *
 * GitHub 은 "내 정보 > GitHub 연결"과 같은 OAuth App · 같은 콜백 주소(/api/github/oauth/callback)를 써요.
 * 콜백에서 state 가 로그인용이면 {@link GitHubAccountController} 가 이 서비스로 넘겨요.
 * GitHub 으로 로그인하면 GitHub 계정 연결도 같이 돼요 (실시간 코딩 커밋에 바로 쓸 수 있어요).
 */
@Service
public class SocialLoginService {

    public enum Provider { GITHUB, KAKAO }

    public record Providers(boolean github, boolean kakao) {
    }

    /** 로그인 시작: 로그인 화면 주소와, 시작한 브라우저에 쿠키로 심을 값 */
    public record Start(String url, String nonce) {
    }

    /**
     * 콜백 결과: 화면으로 돌려보낼 주소와, 성공했을 때만 교환권 (실패면 null).
     * kakaoPending: 처음 보는 카카오일 때 쿠키로 심을 값 (아니면 null)
     */
    public record Callback(String location, String ticket, String kakaoPending) {
        public Callback(String location, String ticket) {
            this(location, ticket, null);
        }
    }

    /** 처음 보는 카카오 선택 화면에 보여 줄 것 */
    public record PendingInfo(String nickname, String avatarUrl) {
    }

    /** GitHub 계정 연결과 같은 콜백 주소 (OAuth App 에 등록된 주소 그대로). 로그인인지는 state 로 구분해요 */
    static final String GITHUB_CALLBACK = "/api/github/oauth/callback";
    static final String KAKAO_CALLBACK = "/api/auth/oauth/kakao/callback";
    private static final String GITHUB_SCOPE = "repo read:user user:email";
    static final long STATE_TTL_SECONDS = 600;
    static final long TICKET_TTL_SECONDS = 60;
    /** 처음 보는 카카오를 고를 때까지 기다리는 시간 */
    static final long PENDING_TTL_SECONDS = 600;
    private static final String TICKET_PREFIX = "oauth-exchange";
    private static final String PENDING_PREFIX = "kakao-pending";
    static final String PENDING_EXPIRED = "카카오 로그인 정보가 만료됐어요. 카카오로 다시 로그인해 주세요.";
    static final String KAKAO_TAKEN = "이 카카오 계정은 다른 Orbit 계정에 이미 연결돼 있어요.";
    static final String KAKAO_ALREADY = "이 계정에는 이미 다른 카카오 계정이 연결돼 있어요. "
            + "내 정보에서 끊은 뒤 다시 연결해 주세요.";
    static final String KAKAO_NOT_CONFIGURED =
            "카카오 로그인 설정이 아직 없어요. .env 에 KAKAO_CLIENT_ID(REST API 키)를 넣어 주세요.";
    static final Pattern ORIGIN = Pattern.compile("^https?://[A-Za-z0-9.\\-\\[\\]:]+$");
    private static final Logger log = LoggerFactory.getLogger(SocialLoginService.class);

    private final UserRepository users;
    private final GitHubAccountRepository githubAccounts;
    private final GitHubClient github;
    private final KakaoClient kakao;
    private final TokenCrypto crypto;
    private final UserTokens tokens;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;
    private final EmailVerificationRepository verification;
    private final TransactionTemplate tx;
    private final String githubId;
    private final String githubSecret;
    private final String kakaoId;
    private final String kakaoSecret;
    private final SecureRandom random = new SecureRandom();

    public SocialLoginService(UserRepository users, GitHubAccountRepository githubAccounts, GitHubClient github,
                              KakaoClient kakao, TokenCrypto crypto, UserTokens tokens, JdbcTemplate jdbc,
                              ApplicationEventPublisher events,
                              EmailVerificationRepository verification, TransactionTemplate tx,
                              @Value("${orbit.github.client-id:}") String githubId,
                              @Value("${orbit.github.client-secret:}") String githubSecret,
                              @Value("${orbit.kakao.client-id:}") String kakaoId,
                              @Value("${orbit.kakao.client-secret:}") String kakaoSecret) {
        this.users = users;
        this.githubAccounts = githubAccounts;
        this.github = github;
        this.kakao = kakao;
        this.crypto = crypto;
        this.tokens = tokens;
        this.jdbc = jdbc;
        this.events = events;
        this.verification = verification;
        this.tx = tx;
        this.githubId = trim(githubId);
        this.githubSecret = trim(githubSecret);
        this.kakaoId = trim(kakaoId);
        this.kakaoSecret = trim(kakaoSecret);
    }

    public Providers providers() {
        return new Providers(!githubId.isEmpty() && !githubSecret.isEmpty(), !kakaoId.isEmpty());
    }

    public static Provider parse(String name) {
        try {
            return Provider.valueOf(name == null ? "" : name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "지원하지 않는 로그인 방식이에요.");
        }
    }

    /**
     * 로그인 주소.
     *
     * @param origin   화면 주소 (예: http://localhost:5173)
     * @param redirect 로그인 뒤 돌아갈 화면 (예: /teams/1/board)
     */
    public Start start(Provider provider, String origin, String redirect) {
        Providers p = providers();
        if (provider == Provider.GITHUB && !p.github()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    "GitHub 로그인 설정이 아직 없어요. .env 에 GITHUB_CLIENT_ID, GITHUB_CLIENT_SECRET 을 넣어 주세요.");
        }
        if (provider == Provider.KAKAO && !p.kakao()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, KAKAO_NOT_CONFIGURED);
        }
        if (origin == null || !ORIGIN.matcher(origin).matches()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "화면 주소(origin)가 올바르지 않아요.");
        }
        byte[] nonce = new byte[9];
        random.nextBytes(nonce);
        String nonceHex = HexFormat.of().formatHex(nonce);
        String payload = "login|" + provider + "|" + (Instant.now().getEpochSecond() + STATE_TTL_SECONDS) + "|"
                + origin + "|" + safeRedirect(redirect) + "|" + nonceHex;
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String state = body + "." + crypto.sign(body);

        if (provider == Provider.GITHUB) {
            return new Start(github.authorizeUrl(githubId, origin + GITHUB_CALLBACK, state, GITHUB_SCOPE), nonceHex);
        }
        return new Start(kakao.authorizeUrl(kakaoId, origin + KAKAO_CALLBACK, state), nonceHex);
    }

    /** 제공자에서 돌아왔을 때. 화면으로 돌려보낼 주소를 돌려줘요 (실패해도 예외 대신 /login?oauthError=...) */
    public Callback callback(Provider provider, String code, String state, String error, String cookieNonce) {
        State s = parseState(state, provider);
        if (s == null) {
            return fail("로그인 요청이 만료됐거나 올바르지 않아요. 다시 시도해 주세요.");
        }
        // state 만으로는 남이 만든 로그인 콜백 주소를 열어도 그 사람 계정으로 로그인돼요. 시작한 브라우저의 쿠키와 같아야 해요
        if (cookieNonce == null || !MessageDigest.isEqual(
                s.nonce.getBytes(StandardCharsets.UTF_8), cookieNonce.getBytes(StandardCharsets.UTF_8))) {
            return fail("로그인을 시작한 브라우저가 아니에요. 다시 시도해 주세요.");
        }
        if (error != null && !error.isBlank()) {
            return new Callback("/login?redirect=" + enc(s.redirect) + "&oauthError=" + enc("로그인을 취소했어요."), null);
        }
        if (code == null || code.isBlank()) {
            return fail("로그인에 실패했어요. 다시 시도해 주세요.");
        }
        try {
            Outcome outcome = provider == Provider.GITHUB
                    ? new Outcome(githubLogin(code, s.origin), null) : kakaoLogin(code, s.origin);
            if (outcome.linked() == null) {
                // 처음 보는 카카오: 만들지 않고 선택 화면으로
                return new Callback("/login/kakao#redirect=" + enc(s.redirect), null, outcome.pending());
            }
            Linked linked = outcome.linked();
            String ticket = crypto.encrypt(TICKET_PREFIX + "|" + linked.user().getId() + "|"
                    + (Instant.now().getEpochSecond() + TICKET_TTL_SECONDS) + "|" + linked.version());
            return new Callback("/login/oauth#redirect=" + enc(s.redirect)
                    + "&provider=" + provider.name().toLowerCase(Locale.ROOT), ticket);
        } catch (RuntimeException e) {
            log.warn("{} 로그인 실패: {}", provider, e.getMessage());
            return fail(e instanceof BusinessException ? e.getMessage() : "로그인에 실패했어요. 잠시 후 다시 시도해 주세요.");
        }
    }

    /**
     * 이미 쓴 교환권 (교환권 해시 → 만료 시각). 교환권은 한 번만 쓸 수 있어요 (검수 L-1).
     * 60초면 만료되니 만료된 것은 다음 교환 때 지워요. 서버마다 따로 기억하지만, 교환권은 콜백을 받은 서버로 바로 돌아와요
     */
    private final Map<String, Long> usedTickets = new ConcurrentHashMap<>();

    /** 교환권을 출입증으로 바꿔요. 401 은 화면이 "로그아웃됨"으로 받아들여서 실패는 모두 400 이에요 */
    public LoginResponse exchange(String ticket) {
        return exchange(ticket, false);
    }

    /** remember 가 true 면 "로그인 상태 유지" 기간의 출입증을 줘요 */
    public LoginResponse exchange(String ticket, boolean remember) {
        String plain = ticket == null || ticket.isBlank() ? null : crypto.decrypt(ticket);
        String[] p = plain == null ? new String[0] : plain.split("\\|", -1);
        if (p.length != 4 || !TICKET_PREFIX.equals(p[0])) {
            throw expired();
        }
        long userId;
        long expiresAt;
        int version;
        try {
            userId = Long.parseLong(p[1]);
            expiresAt = Long.parseLong(p[2]);
            version = Integer.parseInt(p[3]);
        } catch (NumberFormatException e) {
            throw expired();
        }
        if (expiresAt < Instant.now().getEpochSecond()) {
            throw expired();
        }
        User user = users.findById(userId).orElseThrow(SocialLoginService::expired);
        // 교환권을 만든 뒤 비밀번호가 바뀌었으면 쓸 수 없어요
        if (tokens.currentVersion(userId) != version) {
            throw expired();
        }
        long now = Instant.now().getEpochSecond();
        usedTickets.values().removeIf(until -> until < now);
        if (usedTickets.putIfAbsent(sha256Hex(ticket), expiresAt) != null) {
            throw expired();
        }
        JwtProvider.Token token = tokens.issue(userId, version, remember);
        return new LoginResponse(token.value(), "Bearer", token.expiresAt(), UserResponse.from(user));
    }

    private static BusinessException expired() {
        return new BusinessException(ErrorCode.INVALID_INPUT, "로그인 정보가 만료됐어요. 다시 로그인해 주세요.");
    }

    // ── GitHub ────────────────────────────────────────────────

    /** 로그인한 회원과, 계정 연결을 저장할 때의 출입증 버전 */
    private record Linked(User user, int version) {
    }

    /** 로그인 결과. linked 가 null 이면 처음 보는 카카오라 pending 만 있어요 */
    private record Outcome(Linked linked, String pending) {
    }

    /**
     * 회원 행을 잠그고 계정 연결을 저장해요. 비밀번호 재설정은 같은 행을 잠그고 연결을 지우기 때문에,
     * 지워진 연결이 되살아나지 않아요. 이미 연결돼 있어서 찾은 회원이면 잠근 뒤에도 연결이 있어야 해요.
     */
    private int link(long userId, java.util.function.BooleanSupplier stillLinked, Runnable save) {
        Integer version = tx.execute(status -> {
            int current = tokens.lockVersion(userId);
            if (stillLinked != null && !stillLinked.getAsBoolean()) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "계정 연결이 바뀌었어요. 다시 로그인해 주세요.");
            }
            save.run();
            return current;
        });
        return version == null ? 0 : version;
    }

    private Linked githubLogin(String code, String origin) {
        String[] token = github.exchangeCode(githubId, githubSecret, code, origin + GITHUB_CALLBACK);
        GitHubClient.GitHubProfile me = github.profile(token[0]);
        if (me.id() <= 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "GitHub 회원 정보를 받지 못했어요.");
        }
        User owner = githubAccounts.ownerOfGithubId(me.id()).flatMap(users::findById).orElse(null);
        User user = owner != null ? owner : findOrCreate(me.email(),
                "github_" + me.id() + "@users.noreply.github.com",
                me.name().isBlank() ? me.login() : me.name(), me.avatarUrl());
        // GitHub 계정 연결도 같이 (실시간 코딩 커밋에 써요)
        int version = link(user.getId(),
                owner == null ? null
                        : () -> githubAccounts.ownerOfGithubId(me.id()).filter(id -> id.equals(user.getId())).isPresent(),
                () -> githubAccounts.upsert(user.getId(), me.id(), me.login(), me.avatarUrl(),
                        crypto.encrypt(token[0]), token[1]));
        events.publishEvent(new GitHubAccountService.Connected(user.getId(), me.login()));
        return new Linked(user, version);
    }

    // ── 카카오 ────────────────────────────────────────────────

    private Long kakaoOwner(String kakaoUserId) {
        return jdbc.query(
                "select user_id from user_oauth_accounts where provider = 'KAKAO' and provider_user_id = ?",
                (rs, i) -> rs.getLong(1), kakaoUserId).stream().findFirst().orElse(null);
    }

    /**
     * 연결된 카카오면 로그인하고, 카카오가 확인한 이메일의 회원이 있으면 연결해서 로그인해요.
     * 그 밖에는 회원을 만들지 않고, 선택 화면에 넘길 값을 돌려줘요
     */
    private Outcome kakaoLogin(String code, String origin) {
        KakaoClient.KakaoProfile me = kakao.fetch(kakaoId, kakaoSecret, code, origin + KAKAO_CALLBACK);
        Long ownerId = kakaoOwner(me.id());
        User owner = ownerId == null ? null : users.findById(ownerId).orElse(null);
        if (owner != null) {
            // 이미 연결돼 있으면 닉네임·사진만 새로 저장해요
            int version = link(owner.getId(), () -> owner.getId().equals(kakaoOwner(me.id())),
                    () -> jdbc.update("""
                            update user_oauth_accounts set login = ?, avatar_url = ?, updated_at = now()
                             where user_id = ? and provider = 'KAKAO'
                            """, cut(me.nickname(), 100), avatarColumn(me.avatarUrl()), owner.getId()));
            return new Outcome(new Linked(owner, version), null);
        }
        String email = me.verifiedEmail();
        if (!email.isBlank() && users.findByEmail(UserService.normalizeEmail(email)).isPresent()) {
            User user = findOrCreate(email, placeholderEmail(me.id()), me.nickname(), me.avatarUrl());
            int version = linkKakao(user.getId(), me.id(), me.nickname(), me.avatarUrl(), v -> { });
            return new Outcome(new Linked(user, version), null);
        }
        return new Outcome(null, pendingValue(me));
    }

    /**
     * 회원에게 카카오를 새로 붙여요. 새로 붙이는 길은 모두 여기를 지나요 (다른 카카오를 덮어쓰지 않아요).
     * 같은 카카오가 이미 붙어 있으면 아무것도 안 해요.
     *
     * @param checkVersion 회원 행을 잠그고 읽은 출입증 버전을 확인해요. 안 맞으면 예외를 던져요
     * @return 잠그고 읽은 출입증 버전
     */
    int linkKakao(long userId, String kakaoUserId, String nickname, String avatar, IntConsumer checkVersion) {
        try {
            Integer version = tx.execute(status -> {
                // 카카오 잠금이 회원 행 잠금보다 항상 먼저예요 (서로 기다리다 멈추지 않게)
                lockKakao(kakaoUserId);
                int current = tokens.lockVersion(userId);
                if (!users.existsById(userId)) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT, "회원을 찾을 수 없어요.");
                }
                checkVersion.accept(current);
                Long ownerId = kakaoOwner(kakaoUserId);
                if (ownerId != null) {
                    if (ownerId != userId) {
                        throw new BusinessException(ErrorCode.INVALID_INPUT, KAKAO_TAKEN);
                    }
                    return current;
                }
                Integer mine = jdbc.queryForObject(
                        "select count(*) from user_oauth_accounts where provider = 'KAKAO' and user_id = ?",
                        Integer.class, userId);
                if (mine != null && mine > 0) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT, KAKAO_ALREADY);
                }
                jdbc.update("""
                        insert into user_oauth_accounts (user_id, provider, provider_user_id, login, avatar_url)
                        values (?, 'KAKAO', ?, ?, ?)
                        """, userId, kakaoUserId, cut(nickname, 100), avatarColumn(avatar));
                return current;
            });
            return version == null ? 0 : version;
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, KAKAO_TAKEN);
        }
    }

    /** 같은 카카오를 붙이는 일은 한 번에 하나씩 (트랜잭션이 끝나면 풀려요) */
    private void lockKakao(String kakaoUserId) {
        jdbc.query("select pg_advisory_xact_lock(hashtext('kakao-link:' || ?))", (RowCallbackHandler) rs -> { },
                kakaoUserId);
    }

    private static String avatarColumn(String avatar) {
        return avatar == null || avatar.isEmpty() ? null : cut(avatar, 500);
    }

    private static String placeholderEmail(String kakaoUserId) {
        return "kakao_" + kakaoUserId + "@kakao.orbit.local";
    }

    // ── 처음 보는 카카오 ──────────────────────────────────────

    private record Pending(String kakaoUserId, long expiresAt, String nickname, String avatarUrl,
                           String verifiedEmail) {
    }

    /** 이미 쓴 선택 화면 값 (해시 → 만료 시각). 가입·연결에 한 번만 쓸 수 있어요 */
    private final Map<String, Long> usedPending = new ConcurrentHashMap<>();

    private String pendingValue(KakaoClient.KakaoProfile me) {
        return crypto.encrypt(PENDING_PREFIX + "|" + me.id() + "|"
                + (Instant.now().getEpochSecond() + PENDING_TTL_SECONDS) + "|" + b64(cut(me.nickname(), 100)) + "|"
                + b64(cut(me.avatarUrl(), 500)) + "|" + b64(cut(me.verifiedEmail(), 254)));
    }

    private Pending readPending(String cookie) {
        String plain = cookie == null || cookie.isBlank() ? null : crypto.decrypt(cookie);
        String[] p = plain == null ? new String[0] : plain.split("\\|", -1);
        if (p.length != 6 || !PENDING_PREFIX.equals(p[0]) || p[1].isBlank()) {
            throw pendingExpired();
        }
        Pending pending;
        try {
            pending = new Pending(p[1], Long.parseLong(p[2]), unb64(p[3]), unb64(p[4]), unb64(p[5]));
        } catch (IllegalArgumentException e) {
            throw pendingExpired();
        }
        long now = Instant.now().getEpochSecond();
        usedPending.values().removeIf(until -> until < now);
        if (pending.expiresAt() < now || usedPending.containsKey(sha256Hex(cookie))) {
            throw pendingExpired();
        }
        return pending;
    }

    private static BusinessException pendingExpired() {
        return new BusinessException(ErrorCode.INVALID_INPUT, PENDING_EXPIRED);
    }

    /** 선택 화면에 보여 줄 카카오 닉네임·사진 */
    public PendingInfo pendingInfo(String cookie) {
        Pending p = readPending(cookie);
        return new PendingInfo(p.nickname(), p.avatarUrl());
    }

    /** "처음이에요": 새 회원을 만들고 카카오를 붙여요. 중간에 실패하면 회원도 남지 않아요 */
    public LoginResponse pendingSignup(String cookie, boolean remember) {
        Pending p = readPending(cookie);
        record Signed(User user, int version) {
        }
        Signed signed = tx.execute(status -> {
            lockKakao(p.kakaoUserId());
            if (kakaoOwner(p.kakaoUserId()) != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT,
                        "이미 Orbit 계정에 연결된 카카오예요. 카카오로 다시 로그인해 주세요.");
            }
            User user = findOrCreate(p.verifiedEmail(), placeholderEmail(p.kakaoUserId()), p.nickname(),
                    p.avatarUrl());
            int version = linkKakao(user.getId(), p.kakaoUserId(), p.nickname(), p.avatarUrl(), v -> { });
            return new Signed(user, version);
        });
        usedPending.put(sha256Hex(cookie), p.expiresAt());
        JwtProvider.Token token = tokens.issue(signed.user().getId(), signed.version(), remember);
        return new LoginResponse(token.value(), "Bearer", token.expiresAt(), UserResponse.from(signed.user()));
    }

    /** "계정이 있어요": 로그인한 회원에게 카카오를 붙여요. sessionVersion 은 그 로그인의 출입증 버전 */
    public void pendingLink(long userId, int sessionVersion, String cookie) {
        Pending p = readPending(cookie);
        linkKakao(userId, p.kakaoUserId(), p.nickname(), p.avatarUrl(), current -> {
            if (current != sessionVersion) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED);
            }
        });
        usedPending.put(sha256Hex(cookie), p.expiresAt());
    }

    // ── 공통 ─────────────────────────────────────────────────

    /**
     * 확인된 이메일이 있으면 그 이메일의 회원과 연결하고, 없으면 새 회원을 만들어요.
     * 비밀번호로 가입했는데 이메일을 인증하지 않은 회원에는 연결하지 않아요 (남이 내 이메일로 먼저 가입해 뒀을 수 있어요)
     */
    private User findOrCreate(String verifiedEmail, String placeholderEmail, String name, String avatarUrl) {
        String email = verifiedEmail == null || verifiedEmail.isBlank()
                ? placeholderEmail : UserService.normalizeEmail(verifiedEmail);
        boolean verify = verification.ready();
        User found = users.findByEmail(email).orElse(null);
        if (found != null) {
            if (verify && found.getPasswordHash() != null && !verification.isVerified(found.getId())) {
                throw new BusinessException(ErrorCode.INVALID_INPUT,
                        "이 이메일로 가입된 계정이 있어요. 이메일로 로그인한 뒤 내 정보에서 이메일을 인증하면 소셜 로그인을 쓸 수 있어요. "
                                + "비밀번호 찾기로 계정을 되찾을 수 있어요.");
            }
            return found;
        }
        User created = User.social(email, cut(name == null || name.isBlank() ? "Orbit 사용자" : name.strip(), 100),
                avatarUrl);
        return tx.execute(status -> {
            User saved = users.saveAndFlush(created);
            if (verify && !UserService.isPlaceholderEmail(email)) {
                verification.markVerified(saved.getId());
            }
            return saved;
        });
    }

    private record State(Provider provider, String origin, String redirect, String nonce) {
    }

    /** 서명이 맞으면 state 안의 칸들, 아니면 null */
    String[] signedFields(String state) {
        if (state == null) {
            return null;
        }
        int dot = state.indexOf('.');
        if (dot <= 0 || !crypto.verify(state.substring(0, dot), state.substring(dot + 1))) {
            return null;
        }
        try {
            return new String(Base64.getUrlDecoder().decode(state.substring(0, dot)), StandardCharsets.UTF_8)
                    .split("\\|", -1);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private State parseState(String state, Provider expected) {
        String[] p = signedFields(state);
        if (p == null) {
            return null;
        }
        try {
            if (p.length != 6 || !"login".equals(p[0]) || !expected.name().equals(p[1])
                    || Long.parseLong(p[2]) < Instant.now().getEpochSecond()) {
                return null;
            }
            return new State(expected, p[3], safeRedirect(p[4]), p[5]);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** GitHub 콜백으로 온 state 가 로그인용인지 (아니면 계정 연결용이에요). 만료된 로그인 state 도 로그인용이에요 */
    public boolean isLoginState(String state) {
        String[] p = signedFields(state);
        return p != null && "login".equals(p[0]);
    }

    /** 같은 사이트 안의 경로만 */
    static String safeRedirect(String r) {
        if (r == null || !r.startsWith("/") || r.startsWith("//") || r.contains("\\") || r.contains("|")
                || !r.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            return "/";
        }
        return r;
    }

    private static Callback fail(String message) {
        return new Callback("/login?oauthError=" + enc(message), null);
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String unb64(String s) {
        return new String(Base64.getUrlDecoder().decode(s), StandardCharsets.UTF_8);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

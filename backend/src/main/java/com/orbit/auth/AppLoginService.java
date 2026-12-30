package com.orbit.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.orbit.auth.dto.LoginResponse;
import com.orbit.common.SlidingWindow;
import com.orbit.common.auth.JwtProvider;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.User;
import com.orbit.user.UserRepository;
import com.orbit.user.dto.UserResponse;

/**
 * 웹에 로그인한 사람이 데스크톱 앱을 열면 앱도 같은 계정으로 로그인되게 해요.
 *
 * <ol>
 *   <li>웹이 {@link #create} 로 코드를 받아 orbit://open?code=… 로 앱을 열어요. 출입증은 주소에 넣지 않아요</li>
 *   <li>앱이 {@link #exchange} 로 코드를 출입증으로 바꿔요</li>
 * </ol>
 * 코드는 1분 안에 한 번만 쓸 수 있고, 그 사이 비밀번호가 바뀌면 못 써요. DB 에는 해시만 남겨요.
 */
@Service
public class AppLoginService {

    static final Duration CODE_TTL = Duration.ofMinutes(1);
    private static final int MAX_PER_MINUTE = 10;
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final JdbcTemplate jdbc;
    private final UserTokens tokens;
    private final UserRepository users;
    private final SecureRandom random = new SecureRandom();
    private final SlidingWindow created = new SlidingWindow(Duration.ofMinutes(1), 10_000);

    public AppLoginService(JdbcTemplate jdbc, UserTokens tokens, UserRepository users) {
        this.jdbc = jdbc;
        this.tokens = tokens;
        this.users = users;
    }

    private record Saved(long userId, int version, Instant loginUntil) {
    }

    /** 지금 로그인을 앱에 넘길 코드 */
    public String create(UserTokens.Session session) {
        if (!created.tryAcquire(Long.toString(session.userId()), MAX_PER_MINUTE)) {
            throw new BusinessException(ErrorCode.APP_LOGIN_RATE_LIMITED);
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("delete from app_login_codes where expires_at < now()");
        jdbc.update("""
                insert into app_login_codes (code_hash, user_id, token_version, login_until, expires_at)
                values (?, ?, ?, ?, now() + make_interval(secs => ?))
                """, hash(code), session.userId(), session.version(),
                OffsetDateTime.ofInstant(session.expiresAt(), ZoneOffset.UTC), (double) CODE_TTL.toSeconds());
        return code;
    }

    /** 코드를 출입증으로. 지우면서 읽어서 동시에 두 번 불러도 한 번만 성공해요 */
    public LoginResponse exchange(String code) {
        if (code == null || !CODE.matcher(code).matches()) {
            throw expired();
        }
        Saved saved = jdbc.query("""
                delete from app_login_codes where code_hash = ? and expires_at > now()
                returning user_id, token_version, login_until
                """, (rs, i) -> new Saved(rs.getLong("user_id"), rs.getInt("token_version"),
                rs.getObject("login_until", OffsetDateTime.class).toInstant()), hash(code))
                .stream().findFirst().orElseThrow(AppLoginService::expired);
        if (!saved.loginUntil().isAfter(Instant.now()) || tokens.currentVersion(saved.userId()) != saved.version()) {
            throw expired();
        }
        User user = users.findById(saved.userId()).orElseThrow(AppLoginService::expired);
        JwtProvider.Token token = tokens.issueUntil(saved.userId(), saved.version(), saved.loginUntil());
        return new LoginResponse(token.value(), "Bearer", token.expiresAt(), UserResponse.from(user));
    }

    private static BusinessException expired() {
        return new BusinessException(ErrorCode.APP_LOGIN_EXPIRED);
    }

    static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

package com.orbit.auth;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.web.ReturnTo;
import com.orbit.github.TokenCrypto;

/**
 * 내 정보의 카카오 계정 연결·해제. GitHub 계정 연결과 같은 방식이에요.
 * 콜백 주소는 카카오 로그인과 같아요 (카카오 콘솔에 새 주소를 등록하지 않으려고). 어느 쪽인지는 state 로 구분해요.
 */
@Service
public class KakaoAccountService {

    public record Status(boolean configured, boolean connected, String nickname, String avatarUrl,
                         OffsetDateTime connectedAt) {
    }

    public record Start(String url, String nonce) {
    }

    static final long STATE_TTL_SECONDS = 600;
    private static final String STATE_PREFIX = "kakao-link";
    private static final Logger log = LoggerFactory.getLogger(KakaoAccountService.class);

    private final SocialLoginService social;
    private final KakaoClient kakao;
    private final TokenCrypto crypto;
    private final UserTokens tokens;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final LoginMethods loginMethods;
    private final String clientId;
    private final String clientSecret;
    private final SecureRandom random = new SecureRandom();

    public KakaoAccountService(SocialLoginService social, KakaoClient kakao, TokenCrypto crypto, UserTokens tokens,
                               JdbcTemplate jdbc, TransactionTemplate tx, LoginMethods loginMethods,
                               @Value("${orbit.kakao.client-id:}") String clientId,
                               @Value("${orbit.kakao.client-secret:}") String clientSecret) {
        this.social = social;
        this.kakao = kakao;
        this.crypto = crypto;
        this.tokens = tokens;
        this.jdbc = jdbc;
        this.tx = tx;
        this.loginMethods = loginMethods;
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret.trim();
    }

    private boolean configured() {
        return !clientId.isEmpty();
    }

    public Status status(long userId) {
        return jdbc.query("""
                select login, avatar_url, created_at from user_oauth_accounts
                 where provider = 'KAKAO' and user_id = ?
                """, (rs, i) -> new Status(configured(), true, rs.getString("login"), rs.getString("avatar_url"),
                        rs.getObject("created_at", OffsetDateTime.class)), userId)
                .stream().findFirst()
                .orElseGet(() -> new Status(configured(), false, null, null, null));
    }

    /**
     * 연결 주소.
     *
     * @param origin   화면 주소 (예: http://localhost:5173)
     * @param returnTo 끝나고 돌아갈 화면
     */
    public Start start(long userId, String origin, String returnTo) {
        if (!configured()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, SocialLoginService.KAKAO_NOT_CONFIGURED);
        }
        if (origin == null || !SocialLoginService.ORIGIN.matcher(origin).matches()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "화면 주소(origin)가 올바르지 않아요.");
        }
        byte[] nonce = new byte[9];
        random.nextBytes(nonce);
        String nonceHex = HexFormat.of().formatHex(nonce);
        String payload = STATE_PREFIX + "|" + userId + "|" + (Instant.now().getEpochSecond() + STATE_TTL_SECONDS) + "|"
                + origin + "|" + ReturnTo.safe(returnTo) + "|" + nonceHex + "|" + tokens.currentVersion(userId);
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String state = body + "." + crypto.sign(body);
        return new Start(kakao.authorizeUrl(clientId, origin + SocialLoginService.KAKAO_CALLBACK, state), nonceHex);
    }

    /** 카카오 콜백으로 온 state 가 계정 연결용인지. 만료된 것도 연결용이에요 */
    public boolean isLinkState(String state) {
        String[] p = social.signedFields(state);
        return p != null && STATE_PREFIX.equals(p[0]);
    }

    private record State(long userId, String origin, String returnTo, String nonce, int version) {
    }

    private State parseState(String state) {
        String[] p = social.signedFields(state);
        if (p == null || p.length != 7 || !STATE_PREFIX.equals(p[0])) {
            return null;
        }
        try {
            if (Long.parseLong(p[2]) < Instant.now().getEpochSecond()) {
                return null;
            }
            return new State(Long.parseLong(p[1]), p[3], ReturnTo.safe(p[4]), p[5], Integer.parseInt(p[6]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 카카오에서 돌아왔을 때. 화면으로 돌려보낼 주소를 돌려줘요 (실패해도 예외 대신 ?kakao=error&reason=...) */
    public String callback(String code, String state, String error, String cookieNonce) {
        State s = parseState(state);
        if (s == null) {
            return fail("연결 요청이 만료됐거나 올바르지 않아요. 다시 시도해 주세요.");
        }
        // 남이 만든 연결 콜백 주소를 열어도 그 사람 계정에 내 카카오가 붙지 않게, 시작한 브라우저인지 확인해요
        if (cookieNonce == null || !MessageDigest.isEqual(
                s.nonce().getBytes(StandardCharsets.UTF_8), cookieNonce.getBytes(StandardCharsets.UTF_8))) {
            return fail("연결 요청을 시작한 브라우저가 아니에요. 다시 시도해 주세요.");
        }
        if (error != null && !error.isBlank()) {
            return ReturnTo.withQuery(s.returnTo(), "kakao=cancelled");
        }
        if (code == null || code.isBlank()) {
            return fail("카카오 연결에 실패했어요. 다시 시도해 주세요.");
        }
        try {
            KakaoClient.KakaoProfile me = kakao.fetch(clientId, clientSecret, code,
                    s.origin() + SocialLoginService.KAKAO_CALLBACK);
            social.linkKakao(s.userId(), me.id(), me.nickname(), me.avatarUrl(), current -> {
                if (current != s.version()) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT,
                            "연결 요청이 만료됐어요. 다시 로그인한 뒤 시도해 주세요.");
                }
            });
            return ReturnTo.withQuery(s.returnTo(), "kakao=connected");
        } catch (BusinessException e) {
            return fail(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("카카오 연결 실패: {}", e.getMessage());
            return fail("카카오 연결에 실패했어요. 잠시 후 다시 시도해 주세요.");
        }
    }

    /** 다른 로그인 방법이 남지 않으면 끊지 않아요. 연결이 없으면 그냥 성공이에요 */
    public void disconnect(long userId) {
        tx.executeWithoutResult(status -> {
            // 회원 행을 잠가서 GitHub 끊기와 동시에 일어나도 둘 다 끊기지 않아요
            tokens.lockVersion(userId);
            Integer mine = jdbc.queryForObject(
                    "select count(*) from user_oauth_accounts where provider = 'KAKAO' and user_id = ?",
                    Integer.class, userId);
            if (mine == null || mine == 0) {
                return;
            }
            loginMethods.requireAnother(userId, "KAKAO");
            jdbc.update("delete from user_oauth_accounts where provider = 'KAKAO' and user_id = ?", userId);
        });
    }

    private static String fail(String reason) {
        return ReturnTo.DEFAULT + "?kakao=error&reason=" + URLEncoder.encode(reason, StandardCharsets.UTF_8);
    }
}

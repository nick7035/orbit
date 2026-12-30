package com.orbit.github;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import com.orbit.auth.LoginMethods;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.AfterCommit;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.web.ReturnTo;

/**
 * 팀원마다 자기 GitHub 계정 연결 (OAuth App).
 *
 * <ol>
 *   <li>화면이 {@link #start} 로 GitHub 로그인 주소를 받아 그리로 이동해요</li>
 *   <li>GitHub 이 /api/github/oauth/callback?code=..&amp;state=.. 로 돌려보내요.
 *       이 요청에는 출입증(JWT)이 없어서, 누가 연결하는지는 서명한 state 에 넣어 둬요</li>
 *   <li>code 를 토큰으로 바꿔 암호화해서 저장하고, 원래 보던 화면으로 돌려보내요</li>
 * </ol>
 */
@Service
public class GitHubAccountService {

    /** 연결 상태 (화면 표시용) */
    public record Status(boolean configured, boolean connected, String login, String avatarUrl,
                         String scopes, OffsetDateTime connectedAt) {
    }

    /** 다른 기능(협업자 초대 등)이 "방금 연결됐어요"를 알 수 있게 보내는 이벤트 */
    public record Connected(long userId, String login) {
    }

    /** 연결 시작: GitHub 로그인 주소와, 시작한 브라우저에 쿠키로 심을 값 */
    public record Start(String url, String nonce) {
    }

    private static final Logger log = LoggerFactory.getLogger(GitHubAccountService.class);
    static final long STATE_TTL_SECONDS = 600;
    private static final Pattern ORIGIN = Pattern.compile("^https?://[A-Za-z0-9.\\-\\[\\]:]+$");
    static final String CALLBACK_PATH = "/api/github/oauth/callback";

    private final GitHubAccountRepository accounts;
    private final GitHubClient github;
    private final TokenCrypto crypto;
    private final ApplicationEventPublisher events;
    private final UserTokens tokens;
    private final LoginMethods loginMethods;
    private final String clientId;
    private final String clientSecret;
    private final SecureRandom random = new SecureRandom();

    public GitHubAccountService(GitHubAccountRepository accounts, GitHubClient github, TokenCrypto crypto,
                                ApplicationEventPublisher events, UserTokens tokens, LoginMethods loginMethods,
                                @Value("${orbit.github.client-id:}") String clientId,
                                @Value("${orbit.github.client-secret:}") String clientSecret) {
        this.accounts = accounts;
        this.github = github;
        this.crypto = crypto;
        this.events = events;
        this.tokens = tokens;
        this.loginMethods = loginMethods;
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret.trim();
    }

    public boolean configured() {
        return !clientId.isEmpty() && !clientSecret.isEmpty();
    }

    @Transactional(readOnly = true)
    public Status status(long userId) {
        return accounts.find(userId)
                .map(a -> new Status(configured(), true, a.login(), a.avatarUrl(), a.scopes(), a.connectedAt()))
                .orElseGet(() -> new Status(configured(), false, null, null, null, null));
    }

    /**
     * GitHub 로그인 화면 주소.
     *
     * @param origin   화면 주소 (예: http://localhost:5173). GitHub 이 여기로 돌려보내요 (OAuth App 에 등록돼 있어야 해요)
     * @param returnTo 연결이 끝나면 돌아갈 화면 (예: /me)
     */
    public Start start(long userId, String origin, String returnTo) {
        if (!configured()) {
            throw new BusinessException(ErrorCode.GITHUB_NOT_CONFIGURED);
        }
        if (origin == null || !ORIGIN.matcher(origin).matches()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "화면 주소(origin)가 올바르지 않아요.");
        }
        String back = safeReturnTo(returnTo);
        byte[] nonce = new byte[9];
        random.nextBytes(nonce);
        String nonceHex = HexFormat.of().formatHex(nonce);
        String payload = userId + "|" + (Instant.now().getEpochSecond() + STATE_TTL_SECONDS) + "|" + origin + "|" + back
                + "|" + nonceHex + "|" + tokens.currentVersion(userId);
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String state = body + "." + crypto.sign(body);
        return new Start(github.authorizeUrl(clientId, origin + CALLBACK_PATH, state), nonceHex);
    }

    /**
     * GitHub 에서 돌아왔을 때. 돌아갈 화면 주소(같은 사이트 안의 경로)를 돌려줘요.
     * 실패해도 예외 대신 ?github=error&amp;reason=... 를 붙여서 화면이 이유를 보여 줄 수 있게 해요.
     */
    @Transactional
    public String callback(String code, String state, String error, String cookieNonce) {
        ParsedState s = parse(state);
        if (s == null) {
            return "/me?github=error&reason=" + enc("연결 요청이 만료됐거나 올바르지 않아요. 다시 시도해 주세요.");
        }
        // state 만으로는 남이 만든 연결 주소를 눌러도 통과해요. 시작한 브라우저의 쿠키와 같아야 해요
        if (cookieNonce == null || !MessageDigest.isEqual(
                s.nonce.getBytes(StandardCharsets.UTF_8), cookieNonce.getBytes(StandardCharsets.UTF_8))) {
            return "/me?github=error&reason=" + enc("연결 요청을 시작한 브라우저가 아니에요. 다시 시도해 주세요.");
        }
        if (error != null && !error.isBlank()) {
            return withQuery(s.returnTo, "github=cancelled");
        }
        if (code == null || code.isBlank()) {
            return withQuery(s.returnTo, "github=error&reason=" + enc(ErrorCode.GITHUB_OAUTH_FAILED.message()));
        }
        try {
            String[] token = github.exchangeCode(clientId, clientSecret, code, s.origin + CALLBACK_PATH);
            GitHubClient.GitHubUser me = github.user(token[0]);
            Long other = accounts.ownerOfGithubId(me.id()).orElse(null);
            if (other != null && other != s.userId) {
                return withQuery(s.returnTo, "github=error&reason="
                        + enc("@" + me.login() + " 계정은 다른 Orbit 회원이 이미 연결했어요."));
            }
            // 시작한 뒤 비밀번호가 바뀌었으면 연결하지 않아요 (행 잠금으로 재설정과 순서가 생겨요)
            if (tokens.lockVersion(s.userId) != s.version) {
                return "/me?github=error&reason=" + enc("연결 요청이 만료됐거나 올바르지 않아요. 다시 시도해 주세요.");
            }
            accounts.upsert(s.userId, me.id(), me.login(), me.avatarUrl(), crypto.encrypt(token[0]), token[1]);
            events.publishEvent(new Connected(s.userId, me.login()));
            return withQuery(s.returnTo, "github=connected");
        } catch (DataIntegrityViolationException e) {
            // 같은 GitHub 계정을 두 사람이 동시에 연결했어요. 나중 사람에게 알려요 (저장은 되돌려요)
            TransactionInterceptor.currentTransactionStatus().setRollbackOnly();
            return withQuery(s.returnTo, "github=error&reason="
                    + enc("이 GitHub 계정은 다른 Orbit 회원이 이미 연결했어요."));
        } catch (BusinessException e) {
            log.warn("GitHub 연결 실패 (user {}): {}", s.userId, e.getMessage());
            return withQuery(s.returnTo, "github=error&reason=" + enc(e.getMessage()));
        }
    }

    /** 지운 연결의 GitHub 권한도 지워 봐요 (비밀번호 재설정). 실패해도 괜찮아요 */
    public void revokeStored(String tokenEnc) {
        String token = tokenEnc == null ? null : crypto.decrypt(tokenEnc);
        if (token != null && configured()) {
            github.revoke(clientId, clientSecret, token);
        }
    }

    /** 다른 로그인 방법(비밀번호·카카오 등)이 남지 않으면 끊지 않아요 */
    @Transactional
    public void disconnect(long userId) {
        // 회원 행을 잠가서 카카오 끊기와 동시에 일어나도 둘 다 끊기지 않아요
        tokens.lockVersion(userId);
        accounts.find(userId).ifPresent(a -> {
            loginMethods.requireAnother(userId, "GITHUB");
            String token = crypto.decrypt(a.tokenEnc());
            accounts.delete(userId);
            if (token != null && configured()) {
                // 회원 행을 잠근 채 GitHub 응답을 기다리지 않아요. 실패해도 GitHub 설정에서 직접 지울 수 있어요
                AfterCommit.run(() -> Thread.ofVirtual().name("github-revoke")
                        .start(() -> github.revoke(clientId, clientSecret, token)));
            }
        });
    }

    /** 이 사람의 GitHub 토큰. 연결 안 했으면 400, 못 읽으면(키가 바뀜) 다시 연결하라고 해요 */
    public String token(long userId) {
        GitHubAccountRepository.Account a = accounts.find(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.GITHUB_NOT_CONNECTED));
        String token = crypto.decrypt(a.tokenEnc());
        if (token == null) {
            throw new BusinessException(ErrorCode.GITHUB_TOKEN_INVALID);
        }
        return token;
    }

    /** 토큰. 연결 안 했거나 못 읽으면 null */
    public String tokenOrNull(long userId) {
        return accounts.find(userId).map(a -> crypto.decrypt(a.tokenEnc())).orElse(null);
    }

    // ── state ─────────────────────────────────────────────────

    private record ParsedState(long userId, String origin, String returnTo, String nonce, int version) {
    }

    private ParsedState parse(String state) {
        if (state == null) {
            return null;
        }
        int dot = state.indexOf('.');
        if (dot <= 0 || !crypto.verify(state.substring(0, dot), state.substring(dot + 1))) {
            return null;
        }
        try {
            String[] p = new String(Base64.getUrlDecoder().decode(state.substring(0, dot)), StandardCharsets.UTF_8)
                    .split("\\|", -1);
            if (p.length != 6 || Long.parseLong(p[1]) < Instant.now().getEpochSecond()) {
                return null;
            }
            return new ParsedState(Long.parseLong(p[0]), p[2], safeReturnTo(p[3]), p[4], Integer.parseInt(p[5]));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 같은 사이트 안의 경로만 (다른 사이트로 보내는 데 쓰이지 않게) */
    static String safeReturnTo(String returnTo) {
        return ReturnTo.safe(returnTo);
    }

    /** ?query 는 #조각 앞에 붙여야 서버·화면이 읽어요 */
    static String withQuery(String path, String query) {
        return ReturnTo.withQuery(path, query);
    }

    private static String enc(String s) {
        return java.net.URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}

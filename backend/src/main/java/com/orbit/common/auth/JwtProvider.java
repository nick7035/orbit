package com.orbit.common.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

import javax.crypto.SecretKey;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * 로그인 출입증(JWT)을 만들고 확인해요.
 *
 * 만들고 확인하는 것은 {@link UserTokens} 로만 해요 (여기는 서명 도구예요).
 * 출입증 안에는 회원 id(sub), 만료 시각(exp), 출입증 버전(ver)만 들어가요. 비밀키로 서명해서
 * 누가 내용을 바꾸면 서명이 안 맞아 거절돼요. (내용은 누구나 읽을 수 있으니 비밀 정보는 넣지 않아요)
 *
 * 비밀키: .env 의 JWT_SECRET (팀원 모두 같은 값). 32자 이상이어야 해요.
 * 유효기간은 두 가지예요. 보통 로그인(validity)과 "로그인 상태 유지"를 켠 로그인(rememberValidity).
 */
@Component
public class JwtProvider {

    private static final Duration DEFAULT_REMEMBER_VALIDITY = Duration.ofDays(30);

    private final SecretKey key;
    private final Duration validity;
    private final Duration rememberValidity;
    private final Clock clock;
    private final JwtParser parser;

    @Autowired
    public JwtProvider(@Value("${app.jwt.secret}") String secret,
                       @Value("${app.jwt.validity}") Duration validity,
                       @Value("${app.jwt.remember-validity}") Duration rememberValidity) {
        this(secret, validity, rememberValidity, Clock.systemUTC());
        if (secret.contains("change-me")) {
            LoggerFactory.getLogger(JwtProvider.class).warn("JWT_SECRET 이 개발용 기본값이에요. 배포할 때는 .env 에 바꿔 넣어 주세요");
        }
    }

    /** 테스트용. 로그인 상태 유지는 30일 (validity 가 더 길면 validity) */
    public JwtProvider(String secret, Duration validity) {
        this(secret, validity, defaultRememberValidity(validity));
    }

    JwtProvider(String secret, Duration validity, Clock clock) {
        this(secret, validity, defaultRememberValidity(validity), clock);
    }

    JwtProvider(String secret, Duration validity, Duration rememberValidity, Clock clock) {
        if (secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET 이 비어 있어요. .env 에 32자 이상 무작위 값을 넣어 주세요");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET 은 32자 이상이어야 해요 (지금 " + bytes.length + "자)");
        }
        if (rememberValidity.compareTo(validity) < 0) {
            throw new IllegalStateException("JWT_REMEMBER_VALIDITY 는 JWT_VALIDITY 보다 짧으면 안 돼요");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.validity = validity;
        this.rememberValidity = rememberValidity;
        this.clock = clock;
        this.parser = Jwts.parser()
                .verifyWith(key)
                .clock(() -> Date.from(clock.instant()))
                .build();
    }

    private static Duration defaultRememberValidity(Duration validity) {
        return validity.compareTo(DEFAULT_REMEMBER_VALIDITY) > 0 ? validity : DEFAULT_REMEMBER_VALIDITY;
    }

    /** 회원 id 로 출입증 만들기. version 이 null 이면 ver 를 넣지 않아요 (V41 전) */
    Token issue(long userId, Integer version) {
        return issue(userId, version, false);
    }

    /** remember 가 true 면 "로그인 상태 유지" 기간으로 만들어요. 안에 담는 내용은 같아요 */
    Token issue(long userId, Integer version, boolean remember) {
        return issueUntil(userId, version, clock.instant().plus(remember ? rememberValidity : validity));
    }

    /** 끝나는 시각을 정해서 만들어요 (다른 로그인을 이어받을 때) */
    Token issueUntil(long userId, Integer version, Instant expiresAt) {
        Instant now = clock.instant();
        var builder = Jwts.builder();
        if (version != null) {
            builder.claim("ver", version);
        }
        String value = builder
                .subject(Long.toString(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key)
                .compact();
        return new Token(value, expiresAt);
    }

    record Verified(long userId, int version, Instant expiresAt) {
    }

    /** 출입증의 만료를 볼 때 쓰는 지금 시각 (발급·확인과 같은 시계) */
    Instant now() {
        return clock.instant();
    }

    /** 출입증이 진짜이고 아직 안 끝났으면 회원 id 와 버전(ver 가 없으면 0). 위조·만료·형식 오류면 비어 있어요 */
    Optional<Verified> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            var claims = parser.parseSignedClaims(token).getPayload();
            long userId = Long.parseLong(claims.getSubject());
            Object raw = claims.get("ver");
            int version = 0;
            if (raw != null) {
                if (!(raw instanceof Integer v) || v < 0) {
                    return Optional.empty();
                }
                version = v;
            }
            Date expiration = claims.getExpiration();
            if (expiration == null) {
                return Optional.empty(); // 끝나지 않는 출입증은 받지 않아요
            }
            return userId > 0 ? Optional.of(new Verified(userId, version, expiration.toInstant())) : Optional.empty();
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public record Token(String value, Instant expiresAt) {
    }
}

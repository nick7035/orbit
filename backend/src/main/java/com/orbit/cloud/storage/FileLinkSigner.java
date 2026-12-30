package com.orbit.cloud.storage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.orbit.common.ApiException;

/**
 * 다운로드·미리보기 링크에 붙이는 짧은 유효기간의 서명 토큰.
 *
 * <p>&lt;img src&gt;, &lt;a download&gt;, &lt;video&gt; 는 로그인 헤더를 보낼 수 없어서,
 * 서버가 "이 사람이 이 파일 버전을 10분 동안 볼 수 있다"고 서명한 주소를 대신 써요. (S3 의 presigned URL 과 같은 방식)
 */
@Component
public class FileLinkSigner {

    /** converted: 원본 대신 PDF 로 바꾼 미리보기를 보여 줘요 (inline 도 true) */
    public record Claims(long fileId, long versionId, long userId, boolean inline, boolean converted,
                         long expiresAt) {
    }

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    private final byte[] secret;
    private final long ttlSeconds;

    /** required: 배포(docker compose)에서는 서명 키가 비어 있으면 시작하지 않아요 */
    @Autowired
    public FileLinkSigner(@Value("${orbit.storage.link-secret:}") String secret,
                          @Value("${orbit.storage.link-ttl-seconds:600}") long ttlSeconds,
                          @Value("${orbit.storage.require-link-secret:false}") boolean required) {
        this(secret, ttlSeconds);
        if (required && (secret == null || secret.isBlank())) {
            throw new IllegalStateException("STORAGE_LINK_SECRET 이 비어 있어요. .env 에 32자 이상 무작위 값을 넣어 주세요");
        }
        if (secret != null && !secret.isBlank() && secret.length() < 32) {
            // 이미 배포된 서버가 안 켜지면 안 돼서 알리기만 해요
            LoggerFactory.getLogger(FileLinkSigner.class)
                    .warn("STORAGE_LINK_SECRET 이 32자보다 짧아요. 32자 이상 무작위 값으로 바꿔 주세요");
        }
    }

    public FileLinkSigner(String secret, long ttlSeconds) {
        if (secret == null || secret.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.secret = random;
        } else {
            this.secret = secret.getBytes(StandardCharsets.UTF_8);
        }
        this.ttlSeconds = ttlSeconds;
    }

    public long ttlSeconds() {
        return ttlSeconds;
    }

    public String sign(long fileId, long versionId, long userId, boolean inline) {
        return sign(fileId, versionId, userId, inline ? 1 : 0);
    }

    /** 문서 미리보기용: 원본 대신 PDF 로 바꾼 결과를 보여 주는 링크 */
    public String signConverted(long fileId, long versionId, long userId) {
        return sign(fileId, versionId, userId, 2);
    }

    /** mode: 0 내려받기, 1 미리보기(원본), 2 미리보기(PDF 로 바꾼 것) */
    private String sign(long fileId, long versionId, long userId, int mode) {
        long exp = Instant.now().getEpochSecond() + ttlSeconds;
        String payload = fileId + "." + versionId + "." + userId + "." + mode + "." + exp;
        return seal(payload);
    }

    public record FolderClaims(long folderId, long userId, long expiresAt) {
    }

    public String signFolder(long folderId, long userId) {
        long exp = Instant.now().getEpochSecond() + ttlSeconds;
        return seal("zip." + folderId + "." + userId + "." + exp);
    }

    private String seal(String payload) {
        String p = B64.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return p + "." + B64.encodeToString(hmac(p));
    }

    public FolderClaims verifyFolder(String token) {
        String p = verifiedPayload(token);
        try {
            String[] fields = new String(B64D.decode(p), StandardCharsets.UTF_8).split("\\.", -1);
            if (fields.length == 4 && fields[0].equals("zip")) {
                FolderClaims claims = new FolderClaims(Long.parseLong(fields[1]), Long.parseLong(fields[2]),
                        Long.parseLong(fields[3]));
                checkExpiry(claims.expiresAt());
                return claims;
            }
        } catch (IllegalArgumentException ignored) {
            // 숫자나 주소 형식이 맞지 않아요.
        }
        throw ApiException.forbidden("링크가 올바르지 않아요.");
    }

    public Claims verify(String token) {
        Claims claims = parse(verifiedPayload(token));
        checkExpiry(claims.expiresAt());
        return claims;
    }

    private String verifiedPayload(String token) {
        if (token == null) {
            throw ApiException.forbidden("링크가 올바르지 않아요.");
        }
        int dot = token.lastIndexOf('.');
        if (dot < 0) {
            throw ApiException.forbidden("링크가 올바르지 않아요.");
        }
        String p = token.substring(0, dot);
        byte[] sig;
        try {
            sig = B64D.decode(token.substring(dot + 1));
        } catch (IllegalArgumentException e) {
            throw ApiException.forbidden("링크가 올바르지 않아요.");
        }
        if (!MessageDigest.isEqual(sig, hmac(p))) {
            throw ApiException.forbidden("링크가 올바르지 않아요.");
        }
        return p;
    }

    private static void checkExpiry(long expiresAt) {
        if (expiresAt < Instant.now().getEpochSecond()) {
            throw ApiException.forbidden("링크 유효 시간이 지났어요. 다시 열어 주세요.");
        }
    }

    /** 서명이 맞아도 모양이 다르면 거절해요 (같은 키로 서명하는 다른 종류의 링크) */
    private static Claims parse(String p) {
        try {
            String[] f = new String(B64D.decode(p), StandardCharsets.UTF_8).split("\\.", -1);
            if (f.length == 5 && f[3].matches("[012]")) {
                return new Claims(Long.parseLong(f[0]), Long.parseLong(f[1]), Long.parseLong(f[2]),
                        !"0".equals(f[3]), "2".equals(f[3]), Long.parseLong(f[4]));
            }
        } catch (IllegalArgumentException ignored) {
            // base64 나 숫자가 아니에요
        }
        throw ApiException.forbidden("링크가 올바르지 않아요.");
    }

    private byte[] hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

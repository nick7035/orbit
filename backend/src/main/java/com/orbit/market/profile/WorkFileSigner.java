package com.orbit.market.profile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 작업물 파일 보기 주소에 붙이는 짧은 서명 (팀 클라우드 FileLinkSigner 와 같은 방식).
 * &lt;img src&gt; 는 로그인 헤더를 못 보내서, 서버가 "이 파일을 10분 동안 볼 수 있다"고 서명한 주소를 줘요.
 * 클라우드 파일과 섞이지 않게 서명 앞에 "work" 를 붙여요.
 */
@Component
public class WorkFileSigner {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    private final byte[] secret;
    private final long ttlSeconds;

    public WorkFileSigner(@Value("${orbit.storage.link-secret:}") String secret,
                          @Value("${orbit.storage.link-ttl-seconds:600}") long ttlSeconds) {
        if (secret == null || secret.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.secret = random;
        } else {
            this.secret = secret.getBytes(StandardCharsets.UTF_8);
        }
        this.ttlSeconds = ttlSeconds;
    }

    /** 서명이 맞을 때: 파일 id 와 받은 사람 (누구나 보는 공개 화면에서 준 주소면 null) */
    public record Link(long fileId, Long userId) {
    }

    /** 공개 화면용 주소: 열 때 작업물·프로필이 아직 공개인지 봐요 */
    public String sign(long fileId) {
        return sign(fileId, 0);
    }

    /** 고칠 수 있는 사람에게 주는 주소: 비공개여도 그 사람이 아직 고칠 수 있으면 열려요 */
    public String sign(long fileId, long userId) {
        long exp = Instant.now().getEpochSecond() + ttlSeconds;
        String p = B64.encodeToString(("work." + fileId + "." + userId + "." + exp).getBytes(StandardCharsets.UTF_8));
        return p + "." + B64.encodeToString(hmac(p));
    }

    /** 맞으면 파일 id 와 받은 사람, 틀렸거나 지났으면 null */
    public Link verify(String token) {
        if (token == null) {
            return null;
        }
        int dot = token.lastIndexOf('.');
        if (dot < 0) {
            return null;
        }
        String p = token.substring(0, dot);
        try {
            byte[] sig = B64D.decode(token.substring(dot + 1));
            if (!MessageDigest.isEqual(sig, hmac(p))) {
                return null;
            }
            String[] parts = new String(B64D.decode(p), StandardCharsets.UTF_8).split("\\.");
            if (parts.length != 4 || !"work".equals(parts[0])) {
                return null;
            }
            if (Long.parseLong(parts[3]) < Instant.now().getEpochSecond()) {
                return null;
            }
            long user = Long.parseLong(parts[2]);
            return new Link(Long.parseLong(parts[1]), user == 0 ? null : user);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private byte[] hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}

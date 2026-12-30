package com.orbit.dm;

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
 * 1:1 대화의 사진·파일 주소에 붙이는 서명 (마켓 MessageFileSigner 와 같은 방식).
 * &lt;img&gt; 와 내려받기 링크는 로그인 헤더를 못 보내서, 당사자에게만 서명한 주소를 줘요.
 * 주소에는 항상 받는 사람을 넣어요 (누구나 열 수 있는 공용 주소는 없어요). 기본 6시간 열리고,
 * 열 때마다 그 사람이 대화의 당사자인지 다시 봐요. 다른 서명과 섞이지 않게 앞에 "dmfile" 을 붙여요.
 */
@Component
public class DmFileSigner {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    private static final String KIND = "dmfile";

    /** 서명이 맞을 때: 메시지 id 와 받은 사람 */
    public record Link(long messageId, long userId) {
    }

    private final byte[] secret;
    private final long ttlSeconds;

    public DmFileSigner(@Value("${orbit.storage.link-secret:}") String secret,
                        @Value("${orbit.dm.file-ttl-seconds:21600}") long ttlSeconds) {
        if (secret == null || secret.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.secret = random;
        } else {
            this.secret = secret.getBytes(StandardCharsets.UTF_8);
        }
        this.ttlSeconds = ttlSeconds;
    }

    /** 이 사람에게 주는 주소의 서명 */
    public String sign(long messageId, long userId) {
        if (userId <= 0) {
            throw new IllegalArgumentException("받는 사람이 없는 파일 주소는 만들지 않아요");
        }
        long exp = Instant.now().getEpochSecond() + ttlSeconds;
        String p = B64.encodeToString((KIND + "." + messageId + "." + userId + "." + exp).getBytes(StandardCharsets.UTF_8));
        return p + "." + B64.encodeToString(hmac(p));
    }

    /** 맞으면 메시지 id 와 받은 사람, 틀렸거나 지났으면 null */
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
            if (parts.length != 4 || !KIND.equals(parts[0])) {
                return null;
            }
            if (Long.parseLong(parts[3]) < Instant.now().getEpochSecond()) {
                return null;
            }
            long userId = Long.parseLong(parts[2]);
            return userId <= 0 ? null : new Link(Long.parseLong(parts[1]), userId);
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

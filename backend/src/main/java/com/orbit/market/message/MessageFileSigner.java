package com.orbit.market.message;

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
 * 대화방 사진·영상 보기 주소에 붙이는 서명 (작업물 WorkFileSigner 와 같은 방식).
 * &lt;img&gt;·&lt;video&gt; 는 로그인 헤더를 못 보내서, 메시지 목록을 받은 참여자에게만 서명한 주소를 줘요.
 * 목록으로 받은 주소에는 받은 사람을 넣어 두고 기본 6시간 열려요. 열 때마다 그 사람이 아직 참여자인지 다시 봐요
 * (팀에서 나가거나 강퇴되면 바로 못 열어요). 실시간으로 다 같이 받는 주소는 사람을 못 넣어서 10분만 열려요.
 * 다른 서명과 섞이지 않게 앞에 "mfile" 을 붙여요.
 */
@Component
public class MessageFileSigner {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    private static final String KIND = "mfile";
    /** 받는 사람이 정해지지 않은 주소(실시간 방송)의 유효 시간 */
    private static final long SHARED_TTL_SECONDS = 600;

    /** 서명이 맞을 때: 메시지 id 와 받은 사람 (실시간 방송 주소면 null) */
    public record Link(long messageId, Long userId) {
    }

    private final byte[] secret;
    private final long ttlSeconds;

    public MessageFileSigner(@Value("${orbit.storage.link-secret:}") String secret,
                             @Value("${orbit.market.message-file-ttl-seconds:21600}") long ttlSeconds) {
        if (secret == null || secret.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.secret = random;
        } else {
            this.secret = secret.getBytes(StandardCharsets.UTF_8);
        }
        this.ttlSeconds = ttlSeconds;
    }

    /** 실시간으로 참여자 모두에게 보내는 주소 (10분) */
    public String sign(long messageId) {
        return sign(messageId, 0, SHARED_TTL_SECONDS);
    }

    /** 이 사람에게 주는 주소 (기본 6시간, 열 때 참여자인지 다시 봐요) */
    public String sign(long messageId, long userId) {
        return sign(messageId, userId, ttlSeconds);
    }

    private String sign(long messageId, long userId, long ttl) {
        long exp = Instant.now().getEpochSecond() + ttl;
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

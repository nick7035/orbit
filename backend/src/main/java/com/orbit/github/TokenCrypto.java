package com.orbit.github;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * GitHub 토큰을 DB 에 넣기 전에 암호화하고(AES-256-GCM), GitHub 로그인 왕복(state)에 서명해요(HMAC).
 *
 * <p>키: .env 의 GITHUB_TOKEN_KEY. 비워 두면 JWT_SECRET 에서 만들어요.
 * 팀원마다 자기 PC 에서 서버를 켜도 JWT_SECRET 은 모두 같아야 하니까, 어느 서버든 같은 토큰을 읽을 수 있어요.
 * 키가 바뀌면 저장된 토큰을 못 읽어서 GitHub 을 다시 연결해야 해요.
 */
@Component
public class TokenCrypto {

    private static final String PREFIX = "v1:";
    private static final int IV_BYTES = 12;

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec aesKey;
    private final SecretKeySpec macKey;

    public TokenCrypto(@Value("${orbit.github.token-key:}") String tokenKey,
                       @Value("${app.jwt.secret}") String jwtSecret) {
        String material = tokenKey == null || tokenKey.isBlank() ? "orbit-github:" + jwtSecret : tokenKey.trim();
        this.aesKey = new SecretKeySpec(sha256("aes:" + material), "AES");
        this.macKey = new SecretKeySpec(sha256("mac:" + material), "HmacSHA256");
    }

    public String encrypt(String plain) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(128, iv));
            byte[] enc = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + enc.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(enc, 0, out, iv.length, enc.length);
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("토큰을 암호화하지 못했어요.", e);
        }
    }

    /** 못 읽으면(키가 바뀜 등) null */
    public String decrypt(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) {
            return null;
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(128, all, 0, IV_BYTES));
            return new String(c.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return null;
        }
    }

    /** 서명 (URL 에 넣을 수 있는 base64) */
    public String sign(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(macKey);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("서명하지 못했어요.", e);
        }
    }

    /** 서명이 맞는지 (시간 차이로 알아내지 못하게 비교해요) */
    public boolean verify(String text, String signature) {
        if (signature == null) {
            return false;
        }
        return MessageDigest.isEqual(sign(text).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}

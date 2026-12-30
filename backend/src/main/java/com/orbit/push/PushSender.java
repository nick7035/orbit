package com.orbit.push;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

import javax.crypto.*;
import javax.crypto.spec.*;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.Jwts;
import jakarta.annotation.PreDestroy;

@Component
class PushSender {
    private static final String HOST = "fcm.googleapis.com";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final String subject;
    private PrivateKey signing;
    private String key;

    PushSender(@Value("${orbit.push.public-key:}") String pub, @Value("${orbit.push.private-key:}") String priv,
               @Value("${orbit.push.subject:}") String subject, @Value("${orbit.public-url:}") String url) {
        this.subject = subject.isBlank() ? url : subject;
        if (pub.isBlank() && priv.isBlank()) return;
        try {
            URI uri = URI.create(this.subject);
            if (!(("https".equals(uri.getScheme()) && uri.getHost() != null)
                    || ("mailto".equals(uri.getScheme()) && uri.getSchemeSpecificPart().contains("@")))) {
                throw new IllegalArgumentException();
            }
            KeyPair pair = pair(pub, priv);
            Signature proof = Signature.getInstance("SHA256withECDSA");
            proof.initSign(pair.getPrivate());
            byte[] signature = proof.sign();
            proof.initVerify(pair.getPublic());
            if (!proof.verify(signature)) throw new InvalidKeyException();
            signing = pair.getPrivate();
            key = pub;
        } catch (Exception e) {
            LoggerFactory.getLogger(PushSender.class).warn("VAPID 열쇠나 발신자 설정이 맞지 않아 푸시를 꺼요");
        }
    }

    String key() {
        return key;
    }

    @PreDestroy
    void stop() {
        http.shutdownNow();
    }

    static URI endpoint(String value) {
        URI uri = URI.create(value);
        if (value.length() > 1000 || !"https".equals(uri.getScheme()) || !HOST.equals(uri.getRawAuthority())
                || !HOST.equals(uri.getHost()) || uri.getFragment() != null) throw new IllegalArgumentException();
        return uri;
    }

    static byte[] decode(String text, int length) {
        byte[] raw = Base64.getUrlDecoder().decode(text);
        if (raw.length != length) throw new IllegalArgumentException();
        return raw;
    }

    static ECPublicKey point(String encoded) throws GeneralSecurityException {
        byte[] bytes = decode(encoded, 65);
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = parameters.getParameterSpec(ECParameterSpec.class);
        EllipticCurve curve = spec.getCurve();
        BigInteger p = ((ECFieldFp) curve.getField()).getP();
        BigInteger x = new BigInteger(1, bytes, 1, 32);
        BigInteger y = new BigInteger(1, bytes, 33, 32);
        if (bytes[0] != 4 || x.compareTo(p) >= 0 || y.compareTo(p) >= 0
                || !y.pow(2).mod(p).equals(x.pow(3).add(curve.getA().multiply(x)).add(curve.getB()).mod(p))) {
            throw new InvalidKeyException();
        }
        return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec));
    }

    static KeyPair pair(String pub, String priv) throws GeneralSecurityException {
        ECPublicKey pk = point(pub);
        BigInteger scalar = new BigInteger(1, decode(priv, 32));
        if (scalar.signum() == 0 || scalar.compareTo(pk.getParams().getOrder()) >= 0) throw new InvalidKeyException();
        return new KeyPair(pk, KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(scalar, pk.getParams())));
    }

    private static byte[] hkdf(byte[] input, byte[] salt, byte[] info, int length) throws GeneralSecurityException {
        return KDF.getInstance("HKDF-SHA256").deriveData(
                HKDFParameterSpec.ofExtract().addIKM(input).addSalt(salt).thenExpand(info, length));
    }

    // RFC 8291. 매번 새 임시 열쇠로 한 레코드만 보내요.
    static byte[] encrypt(String p256dh, String auth, byte[] plain, KeyPair ephemeral, byte[] salt)
            throws GeneralSecurityException {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(ephemeral.getPrivate());
        agreement.doPhase(point(p256dh), true);
        ECPoint w = ((ECPublicKey) ephemeral.getPublic()).getW();
        byte[] server = HexFormat.of().parseHex("04%064x%064x".formatted(w.getAffineX(), w.getAffineY()));
        byte[] info = ByteBuffer.allocate(144).put("WebPush: info\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                .put(decode(p256dh, 65)).put(server).array();
        byte[] ikm = hkdf(agreement.generateSecret(), decode(auth, 16), info, 32);
        byte[] cek = hkdf(ikm, salt, "Content-Encoding: aes128gcm\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 16);
        byte[] nonce = hkdf(ikm, salt, "Content-Encoding: nonce\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 12);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
        byte[] record = Arrays.copyOf(plain, plain.length + 1);
        record[plain.length] = 2;
        byte[] encrypted = cipher.doFinal(record);
        if (encrypted.length > 4096) throw new IllegalArgumentException();
        return ByteBuffer.allocate(86 + encrypted.length).put(salt).putInt(4096).put((byte) 65)
                .put(server).put(encrypted).array();
    }

    record Reply(int status, long delay) {
        boolean retry() {
            return status == 0 || status == 429 || status >= 500;
        }
    }

    Reply send(PushSubscriptionRepository.Device d, byte[] body, String tag, boolean high, boolean meeting) {
        try {
            URI uri = endpoint(d.endpoint());
            String jwt = Jwts.builder().claim("aud", "https://" + HOST).subject(subject)
                    .expiration(Date.from(Instant.now().plusSeconds(3600))).signWith(signing, Jwts.SIG.ES256).compact();
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            byte[] data = encrypt(d.p256dh(), d.auth(), body, generator.generateKeyPair(), salt);
            return post(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                    .header("Authorization", "vapid t=" + jwt + ", k=" + key)
                    .header("Content-Encoding", "aes128gcm").header("Content-Type", "application/octet-stream")
                    .header("TTL", meeting ? "600" : "86400").header("Urgency", high ? "high" : "normal")
                    .header("Topic", tag).POST(HttpRequest.BodyPublishers.ofByteArray(data)).build());
        } catch (java.io.IOException e) {
            return new Reply(0, 5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Reply(-1, 0);
        } catch (Exception e) {
            return new Reply(-1, 0);
        }
    }

    Reply post(HttpRequest request) throws java.io.IOException, InterruptedException {
        var response = http.send(request, HttpResponse.BodyHandlers.discarding());
        String retry = response.headers().firstValue("Retry-After").orElse("5");
        long seconds = 5;
        try {
            seconds = retry.matches("[0-9]+") ? Long.parseLong(retry)
                    : Duration.between(Instant.now(), ZonedDateTime.parse(retry, DateTimeFormatter.RFC_1123_DATE_TIME)).toSeconds();
        } catch (RuntimeException ignored) {
            // 잘못된 값이면 5초 뒤에 다시 해요.
        }
        return new Reply(response.statusCode(), Math.clamp(seconds, 0, 60));
    }
}

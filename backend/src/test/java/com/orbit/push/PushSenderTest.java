package com.orbit.push;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.*;
import java.net.http.*;
import java.security.*;
import java.security.interfaces.*;
import java.security.spec.ECGenParameterSpec;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;
import com.orbit.push.PushSubscriptionRepository.Device;

class PushSenderTest {
    static final String UA = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

    static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String[] keys() throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var pair = generator.generateKeyPair();
        var w = ((ECPublicKey) pair.getPublic()).getW();
        var priv = ((ECPrivateKey) pair.getPrivate()).getS();
        return new String[]{encode(HexFormat.of().parseHex("04%064x%064x".formatted(w.getAffineX(), w.getAffineY()))),
                encode(HexFormat.of().parseHex("%064x".formatted(priv)))};
    }

    @Test
    void rfc8291AppendixA() throws Exception {
        var pair = PushSender.pair("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8",
                "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw");
        var encrypted = PushSender.encrypt(UA, AUTH, Base64.getUrlDecoder().decode(
                "V2hlbiBJIGdyb3cgdXAsIEkgd2FudCB0byBiZSBhIHdhdGVybWVsb24"), pair,
                PushSender.decode("DGv6ra1nlYgDCS1FRnbzlw", 16));
        assertThat(encode(Arrays.copyOf(encrypted, 86))).isEqualTo(
                "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8");
        assertThat(encode(Arrays.copyOfRange(encrypted, 86, encrypted.length))).isEqualTo(
                "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ");
    }

    @Test
    void invalidKeys() throws Exception {
        var raw = new byte[65];
        raw[0] = 4;
        assertThatThrownBy(() -> PushSender.point(encode(raw))).isInstanceOf(InvalidKeyException.class);
        assertThatThrownBy(() -> PushSender.point(AUTH)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PushSender.decode(UA, 16)).isInstanceOf(IllegalArgumentException.class);
        String[] a = keys();
        for (var sender : List.of(new PushSender("", "", "", ""), new PushSender(a[0], "", "", "https://example.org"),
                new PushSender(a[0], keys()[1], "", "https://example.org"), new PushSender(a[0], a[1], "", ""),
                new PushSender(a[0], a[1], "http://example.org", ""))) {
            assertThat(sender.key()).isNull();
            sender.stop();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://fcm.googleapis.com", "https://fcm.googleapis.com.evil.com",
            "https://user@fcm.googleapis.com", "https://fcm.googleapis.com:443", "https://127.0.0.1"})
    void invalidAddress(String url) {
        assertThatThrownBy(() -> PushSender.endpoint(url)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void localHttpOnly() throws Exception {
        String[] keys = keys();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var count = new AtomicInteger();
        server.createContext("/", exchange -> {
            count.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", "/201");
            exchange.getResponseHeaders().add("Retry-After", "120");
            exchange.sendResponseHeaders(Integer.parseInt(exchange.getRequestURI().getPath().substring(1)), -1);
            exchange.close();
        });
        server.start();
        var status = new AtomicInteger();
        var sender = new PushSender(keys[0], keys[1], "", "https://example.org") {
            @Override
            Reply post(HttpRequest request) throws java.io.IOException, InterruptedException {
                assertThat(request.headers().firstValue("Urgency")).contains("high");
                assertThat(request.headers().firstValue("TTL")).contains("600");
                assertThat(request.timeout()).contains(Duration.ofSeconds(10));
                return super.post(HttpRequest.newBuilder(request, (k, v) -> true)
                        .uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/" + status.get())).build());
            }
        };
        try {
            int[] codes = {200, 201, 307, 404, 410, 429, 500, 403, 400, 401, 413};
            for (int code : codes) {
                status.set(code);
                var reply = sender.send(new Device(1, "https://fcm.googleapis.com/test", UA, AUTH, null),
                        new byte[]{1}, "test", true, true);
                assertThat(reply.status()).isEqualTo(code);
                assertThat(reply.retry()).isEqualTo(code == 429 || code == 500);
                assertThat(reply.delay()).isEqualTo(60);
            }
            assertThat(count.get()).isEqualTo(codes.length);
        } finally {
            sender.stop();
            server.stop(0);
        }
    }
}

package com.orbit.chat.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

class LinkPreviewTest {

    @Test
    void 글에서_링크만_골라요() {
        assertThat(ChatLinks.of("여기 https://a.com/x?y=1. 그리고 (http://localhost:5173/) https:// 끝"))
                .containsExactly("https://a.com/x?y=1", "http://localhost:5173/");
        assertThat(ChatLinks.of("링크 없음")).isEmpty();
        assertThat(ChatLinks.of(null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.0.1", "169.254.169.254", "0.0.0.0",
            "100.64.0.1", "198.18.0.1", "224.0.0.1", "255.255.255.255", "::1", "::", "fe80::1", "fc00::1", "fd00:ec2::254",
            "::ffff:127.0.0.1", "::ffff:169.254.169.254", "64:ff9b::a9fe:a9fe", "2002:7f00:1::", "2001::1"})
    void 내부_주소는_막아요(String ip) throws Exception {
        assertThat(PublicAddress.is(InetAddress.getByName(ip))).isFalse();
        assertThatThrownBy(() -> new LinkPreviewFetcher.PublicOnlyDns().resolve(ip)).isInstanceOf(UnknownHostException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"8.8.8.8", "172.32.0.1", "100.128.0.1", "2606:4700::1111", "2404:6800::1"})
    void 공인_주소는_괜찮아요(String ip) throws Exception {
        assertThat(PublicAddress.is(InetAddress.getByName(ip))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://a.com/", "file:///etc/passwd", "http://a.com:8080/", "https://a.com:80/",
            "https://user:pw@a.com/", "http:///x"})
    void 이상한_주소는_읽지_않아요(String url) {
        assertThat(LinkPreviewFetcher.allowed(URI.create(url))).isFalse();
    }

    @Test
    void 우리_서버_안쪽에는_요청이_가지_않아요() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        // 80 포트를 못 여는 컴퓨터도 있어서, 포트 검사를 건너뛰고 접속 단계만 봐요
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            hits.incrementAndGet();
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        server.start();
        LinkPreviewFetcher fetcher = new LinkPreviewFetcher();
        try {
            int port = server.getAddress().getPort();
            for (String host : new String[] {"localhost", "127.0.0.1", "[::1]", "2130706433"}) {
                assertThatThrownBy(() -> fetcher.get(URI.create("http://" + host + ":" + port + "/"), 8_000_000_000L))
                        .isInstanceOf(UnknownHostException.class);
            }
            assertThat(hits).hasValue(0);
            // 주소를 옮기느라 시간을 다 썼으면 더 읽지 않아요
            assertThat(fetcher.get(URI.create("https://a.com/"), 0).preview()).isEqualTo(LinkPreview.EMPTY);
            assertThat(fetcher.fetch("http://localhost:" + port + "/")).isEqualTo(LinkPreview.EMPTY);
            assertThat(fetcher.fetch("http://169.254.169.254/latest/meta-data/")).isEqualTo(LinkPreview.EMPTY);
            assertThat(fetcher.fetch("https://a.com/잘못 된{주소}")).isEqualTo(LinkPreview.EMPTY);
        } finally {
            fetcher.close();
            server.stop(0);
        }
    }

    @Test
    void 제목과_설명과_그림을_읽어요() {
        String html = """
                <html><head><title>그냥 제목</title>
                <meta content='A &amp; B "노션"' property="og:title">
                <meta name=description content="설명
                  두 줄"><meta property="og:image" content="/img/a.png?x=1&amp;y=2"></head>""";
        assertThat(LinkPreviewParser.parse(html.getBytes(StandardCharsets.UTF_8), null, URI.create("https://a.com/p/q")))
                .isEqualTo(new LinkPreview("A & B \"노션\"", "설명 두 줄", "https://a.com/img/a.png?x=1&y=2"));
    }

    @Test
    void 한글_인코딩을_맞추고_https_가_아닌_그림은_빼요() {
        Charset eucKr = Charset.forName("EUC-KR");
        String html = "<meta charset=euc-kr><title> 옛날 사이트 </title><meta property=og:image content='javascript:alert(1)'>"
                + "<meta name='twitter:image' content='http://a.com/a.png'>";
        assertThat(LinkPreviewParser.parse(html.getBytes(eucKr), null, URI.create("https://a.com/")))
                .isEqualTo(new LinkPreview("옛날 사이트", null, null));
    }
}

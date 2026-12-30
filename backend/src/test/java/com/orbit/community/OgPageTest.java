package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class OgPageTest {

    @Test
    void 설명은_작성자_도구_모델_프롬프트_순서() {
        assertThat(OgPage.describe("nick", List.of("Claude Code"), List.of("Sonnet 5.5"), 5))
                .isEqualTo("nick 님의 설계도 · Claude Code · Sonnet 5.5 · 프롬프트 5개");
        assertThat(OgPage.describe("nick", List.of("Cursor", "Codex"), List.of("GPT", "Claude"), 1))
                .isEqualTo("nick 님의 설계도 · Cursor, Codex · GPT, Claude · 프롬프트 1개");
    }

    @Test
    void 빈_칸은_빠져요() {
        assertThat(OgPage.describe("nick", List.of(), List.of("M"), 0)).isEqualTo("nick 님의 설계도 · M");
        assertThat(OgPage.describe("nick", List.of("T"), List.of(), 0)).isEqualTo("nick 님의 설계도 · T");
        assertThat(OgPage.describe("nick", List.of(" ", "T"), null, 3)).isEqualTo("nick 님의 설계도 · T · 프롬프트 3개");
        assertThat(OgPage.describe("nick", null, null, 0)).isEqualTo("nick 님의 설계도");
    }

    @Test
    void 줄바꿈_탭_연속_공백은_공백_하나() {
        assertThat(OgPage.tidy("  a\r\n\tb \u0000  c\n", 80)).isEqualTo("a b c");
        assertThat(OgPage.tidy(null, 80)).isEmpty();
    }

    @Test
    void 코드_포인트로_자르고_넘으면_말줄임표() {
        String title = "😀".repeat(80);
        assertThat(OgPage.tidy(title, 80)).isEqualTo(title);
        String longer = "😀".repeat(81);
        String cut = OgPage.tidy(longer, 80);
        assertThat(cut.codePointCount(0, cut.length())).isEqualTo(80);
        assertThat(cut).isEqualTo("😀".repeat(79) + "…");
        // 반으로 갈린 서로게이트가 없어요
        assertThat(cut.chars().filter(c -> Character.isSurrogate((char) c)).count() % 2).isZero();

        String description = "가".repeat(200);
        String d = OgPage.tidy(description, 150);
        assertThat(d.codePointCount(0, d.length())).isEqualTo(150);
        assertThat(d).endsWith("…");
    }

    @Test
    void 자르기는_이스케이프_앞에서() {
        // 이스케이프 뒤에 자르면 &amp; 가 중간에서 잘려요
        String out = OgPage.text("&".repeat(100), 80);
        assertThat(out).isEqualTo("&amp;".repeat(79) + "…");
    }

    @Test
    void 이스케이프는_두_번_바뀌지_않아요() {
        assertThat(OgPage.escape("\"><script>alert('x')</script>"))
                .isEqualTo("&quot;&gt;&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;");
        assertThat(OgPage.escape("&amp;")).isEqualTo("&amp;amp;");
        assertThat(OgPage.escape("a & b")).isEqualTo("a &amp; b");
    }

    @Test
    void 만든_HTML_에_날것의_태그가_없어요() {
        var row = new RecipeRepository.OgRow(7, "\"><script>x</script>", "<b>n</b>", List.of("<i>"), List.of("m"), 2, null);
        String html = new OgPage("").recipe("https://orbit.example", row);
        assertThat(html).doesNotContain("<script>").doesNotContain("<b>").doesNotContain("<i>");
        assertThat(html).contains("&lt;script&gt;");
    }

    @Test
    void 공개_주소_검사() {
        assertThat(OgPage.normalizePublicUrl(null)).isEmpty();
        assertThat(OgPage.normalizePublicUrl("")).isEmpty();
        assertThat(OgPage.normalizePublicUrl("   ")).isEmpty();
        assertThat(OgPage.normalizePublicUrl("https://orbit.example.com")).isEqualTo("https://orbit.example.com");
        assertThat(OgPage.normalizePublicUrl("https://orbit.example.com/")).isEqualTo("https://orbit.example.com");
        assertThat(OgPage.normalizePublicUrl("http://localhost:3000")).isEqualTo("http://localhost:3000");
        assertThat(OgPage.normalizePublicUrl("http://[::1]:8080/")).isEqualTo("http://[::1]:8080");
        for (String bad : new String[] {"https://orbit.example.com/community", "https://", "orbit.example.com",
                "ftp://orbit.example.com", "https://orbit example.com", "\"https://orbit.example.com\"",
                "https://orbit.example.com:abc", "https://orbit.example.com\"><x", "https://a.com?x=1"}) {
            assertThatThrownBy(() -> new OgPage(bad)).as(bad).isInstanceOf(IllegalStateException.class);
        }
        assertThatCode(() -> new OgPage("https://orbit.example.com")).doesNotThrowAnyException();
    }

    private static MockHttpServletRequest request(String scheme, String host, String serverName, int port) {
        // Mock 은 Host 헤더에서 서버 이름을 만들어서, 따로 정할 수 있게 덮어써요
        MockHttpServletRequest request = new MockHttpServletRequest() {
            @Override
            public String getServerName() {
                return serverName;
            }
        };
        request.setScheme(scheme);
        request.setServerName(serverName);
        request.setServerPort(port);
        if (host != null) {
            request.addHeader("Host", host);
        }
        return request;
    }

    @Test
    void 공개_주소가_있으면_요청을_보지_않아요() {
        assertThat(new OgPage("https://orbit.example/").origin(request("http", "evil.example", "x", 80)))
                .isEqualTo("https://orbit.example");
    }

    @Test
    void Host_검사() {
        OgPage page = new OgPage("");
        assertThat(page.origin(request("http", "orbit.example.com", "x", 80))).isEqualTo("http://orbit.example.com");
        assertThat(page.origin(request("https", "localhost:3000", "x", 3000))).isEqualTo("https://localhost:3000");
        assertThat(page.origin(request("http", "[::1]:8080", "x", 8080))).isEqualTo("http://[::1]:8080");
        // 이상한 값은 서버 이름으로 (기본 포트가 아니면 :포트)
        assertThat(page.origin(request("http", "evil.example\"><x", "server.local", 80))).isEqualTo("http://server.local");
        assertThat(page.origin(request("http", "a b", "server.local", 8081))).isEqualTo("http://server.local:8081");
        assertThat(page.origin(request("https", "a/b", "server.local", 443))).isEqualTo("https://server.local");
        assertThat(page.origin(request("http", null, "server.local", 80))).isEqualTo("http://server.local");
    }

    @Test
    void 없는_글과_첫_화면의_모양() {
        OgPage page = new OgPage("");
        String missing = page.missing("https://o.example");
        assertThat(missing).contains("<meta name=\"robots\" content=\"noindex\">")
                .contains("<meta property=\"og:url\" content=\"https://o.example/community\">")
                .contains("<link rel=\"canonical\" href=\"https://o.example/community\">")
                .contains("og:image:width");
        String home = page.home("https://o.example");
        assertThat(home).doesNotContain("noindex").contains("og:type\" content=\"website\"")
                .contains("<title>orbit Launchpad</title>")
                .contains("<meta property=\"og:image\" content=\"https://o.example/og/community.png\">");
    }
}

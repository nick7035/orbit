package com.orbit.code;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** AI 로 보내는 diff: 바뀐 줄만, 비밀 값은 가리고, 비밀 파일은 내용을 안 보내요 */
class DiffTextTest {

    @Test
    void 바뀐_줄만_앞뒤_문맥과_함께_보내요() {
        String before = "a\nb\nc\nd\ne\nf\ng\nh";
        String after = "a\nb\nc\nD\ne\nf\ng\nh";
        String diff = DiffText.of("x.txt", "M", before, after).diff();
        assertThat(diff).contains("-d").contains("+D").contains(" c").contains(" e");
        assertThat(diff).doesNotContain(" a\n").doesNotContain(" h");
    }

    @Test
    void 새_파일은_모두_더한_줄이에요() {
        String diff = DiffText.of("n.txt", "A", null, "one\ntwo").diff();
        assertThat(diff).contains("+one").contains("+two");
    }

    @Test
    void 비밀_값은_가려요() {
        String masked = DiffText.mask("""
                const password = "hunter2"
                API_KEY=abc123
                token: ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789
                key = sk-ant-api03-xxxxxxxxxxxxxxxxxxxxxxxx
                -----BEGIN RSA PRIVATE KEY-----
                MIIEowIBAAKCAQEA
                -----END RSA PRIVATE KEY-----
                const name = "orbit\"""");
        assertThat(masked).doesNotContain("hunter2", "abc123", "ghp_ABCDEF", "sk-ant-api03", "MIIEow");
        assertThat(masked).contains("orbit");
    }

    @Test
    void 따옴표_안의_공백까지_가려요() {
        assertThat(DiffText.mask("password = \"my secret phrase\"")).isEqualTo("password = \"***\"");
        assertThat(DiffText.mask("secret: 'two words here'")).isEqualTo("secret: '***'");
        assertThat(DiffText.mask("password = \"a\\\"b c d\"; x = 1")).isEqualTo("password = \"***\"; x = 1");
        assertThat(DiffText.mask("password = \"닫는 따옴표가 없는 값")).isEqualTo("password = \"***");
        assertThat(DiffText.mask("{\"token\": \"abc def\", \"name\": \"orbit\"}"))
                .isEqualTo("{\"token\": \"***\", \"name\": \"orbit\"}");
        assertThat(DiffText.mask("password = \"\"")).isEqualTo("password = \"\"");
        assertThat(DiffText.mask("password = \"" + "긴 값 ".repeat(5_000) + "\"")).isEqualTo("password = \"***\"");
    }

    @Test
    void 주소_속_비밀번호를_가려요() {
        assertThat(DiffText.mask("url: jdbc:postgresql://orbit:pw1234@db:5432/orbit"))
                .isEqualTo("url: jdbc:postgresql://orbit:***@db:5432/orbit");
        assertThat(DiffText.mask("DB=postgres://admin:p@ss!word@localhost/app"))
                .isEqualTo("DB=postgres://admin:***@localhost/app");
        assertThat(DiffText.mask("\"mongodb+srv://u:s3cr3t@cluster0.example.net/db\""))
                .isEqualTo("\"mongodb+srv://u:***@cluster0.example.net/db\"");
        assertThat(DiffText.mask("redis://:onlypass@cache:6379")).isEqualTo("redis://:***@cache:6379");
        String plain = "http://localhost:5173/@vite/client  https://github.com/a/b  mail: a@b.com";
        assertThat(DiffText.mask(plain)).isEqualTo(plain);
    }

    @Test
    void 비밀_파일은_내용을_보내지_않아요() {
        assertThat(DiffText.isSecretFile(".env")).isTrue();
        assertThat(DiffText.isSecretFile("backend/.env.local")).isTrue();
        assertThat(DiffText.isSecretFile("certs/server.pem")).isTrue();
        assertThat(DiffText.isSecretFile(".env.example")).isFalse();
        assertThat(DiffText.isSecretFile("src/App.jsx")).isFalse();
        assertThat(DiffText.of(".env", "M", "A=1", "A=2").diff()).doesNotContain("A=2");
    }

    @Test
    void 너무_크면_자르고_전체_상한을_지켜요() {
        String big = "x\n".repeat(5_000);
        DiffText.FileDiff f = DiffText.of("big.txt", "A", "", big);
        assertThat(f.truncated()).isTrue();
        assertThat(f.diff().length()).isLessThanOrEqualTo(DiffText.MAX_FILE);
        List<DiffText.FileDiff> all = DiffText.limitTotal(List.of(f, f, f, f, f, f, f, f));
        int total = all.stream().filter(d -> !d.diff().startsWith("(")).mapToInt(d -> d.diff().length()).sum();
        assertThat(total).isLessThanOrEqualTo(DiffText.MAX_TOTAL);
        assertThat(all.get(7).diff()).startsWith("(");
    }
}

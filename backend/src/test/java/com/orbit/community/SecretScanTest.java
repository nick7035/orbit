package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.orbit.community.SecretScan.Finding;
import com.orbit.community.SecretScan.Level;

/** 비밀 키 검사 (설계 5장). 시험용 키는 모두 지어낸 값이고, 한 덩어리로 쓰지 않아요 */
class SecretScanTest {

    /** 영숫자만, 40자 */
    private static final String RANDOM = "a1B2c3D4e5".repeat(4);
    private static final String HEX = "0a1b2c3d4e".repeat(4);

    @Test
    void 주소_비밀번호_사이의_작은따옴표는_경고만_해요() {
        for (String pw : List.of("don't1", "a'b".repeat(20000))) {
            String url = "postgres://user:" + pw + "@db.example.com";
            assertThat(blocks(url)).isEmpty();
            assertThat(warns(url)).containsExactly("주소 속 비밀번호");
        }
        for (String code : List.of("'postgres://a:'+pw+'@h.example.com'",
                "{'url':'http://localhost:3000','mail':'a@b.com'}",
                "url==='http://localhost:3000'&&'a@b.com'",
                "'postgres://postgres:postgres@localhost'&&'a@b.com'",
                "'http://example.com'&&'msg:don't@bar.com'",
                "'postgres://user:a'$PW'b@db.example.com'",
                "postgres://us'er:a'b@db.example.com", "postgres://user:a'b@localhost'x",
                "postgres://user:abc@localhost'x'y@db.example.com")) {
            assertThat(scan(code)).as(code).isEmpty();
        }
    }

    private static List<Finding> scan(String text) {
        return SecretScan.scan(List.of(new SecretScan.Text("f", text)));
    }

    private static List<String> blocks(String text) {
        return scan(text).stream().filter(f -> f.level() == Level.BLOCK).map(Finding::kind).toList();
    }

    private static List<String> warns(String text) {
        return scan(text).stream().filter(f -> f.level() == Level.WARN).map(Finding::kind).toList();
    }

    @Test
    void 설계_5장_표의_예시() {
        // 막기
        assertThat(blocks("ghp_" + RANDOM)).containsExactly("GitHub 토큰");
        assertThat(blocks("postgres://admin:" + "s3cretPw9@db.example.com:5432/app")).containsExactly("주소 속 비밀번호");
        assertThat(blocks("sk-" + "proj-" + RANDOM)).containsExactly("OpenAI API 키");
        assertThat(blocks("AIza" + "SyD-1a2B3c4D5e6F7g8H9i0JkLmNoPqRsTu")).containsExactly("Google API 키");
        assertThat(blocks("sk_" + "live_" + RANDOM)).containsExactly("Stripe 키");
        assertThat(blocks("hf_" + RANDOM)).containsExactly("Hugging Face 토큰");
        assertThat(blocks("Authorization: Bearer " + RANDOM)).containsExactly("Bearer 토큰");
        // 통과
        assertThat(scan("token: localStorage 에 저장해 줘")).isEmpty();
        assertThat(scan("API_KEY=YOUR_API_KEY")).isEmpty();
    }

    private static String basic(String login) {
        return Base64.getEncoder().encodeToString(login.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void Basic_로그인_정보를_막아요() {
        String login = basic("admin:realPw-19");
        for (String text : new String[] {"Authorization: Basic " + login, "authorization: basic " + login,
                "curl -H 'Authorization: Basic " + login + "' https://api.example.com", "\"Authorization\": \"Basic " + login + "\"",
                "Basic " + login.replace("=", ""), "Basic " + basic("관리자:비밀번호12"), "Basic " + basic(":onlyTokenValue1")}) {
            assertThat(blocks(text)).as(text).containsExactly("Basic 로그인 정보");
        }
        // 글, 자리 표시, 이름만 있는 것
        for (String text : new String[] {"Basic authentication 을 써 줘", "basic knowledge", "Visual Basic programming",
                "Authorization: Basic <base64>", "Authorization: Basic ${CREDENTIALS}", "Authorization: Basic YOUR_BASE64_LOGIN",
                "Basic " + basic("user:your-password"), "Basic " + basic("user:xxxxxx"), "Basic " + basic("username:"),
                "Basic " + basic("no colon here")}) {
            assertThat(scan(text)).as(text).isEmpty();
        }
    }

    @Test
    void 종류마다_하나씩_막아요() {
        Map<String, String> samples = Map.ofEntries(
                Map.entry("gho_" + RANDOM, "GitHub 토큰"),
                Map.entry("github_pat_" + "11ABCDEFG0123456789012_" + RANDOM, "GitHub 토큰"),
                Map.entry("sk-" + "ant-api03-" + RANDOM + "-_x", "Anthropic API 키"),
                Map.entry("sk-" + "svcacct-" + RANDOM, "OpenAI API 키"),
                Map.entry("sk-" + "admin-" + RANDOM, "OpenAI API 키"),
                Map.entry("sk-" + RANDOM, "OpenAI API 키"),
                Map.entry("sk-" + "or-v1-" + RANDOM, "OpenAI API 키"),
                Map.entry("AKIA" + "IOSFODNN7" + "EXAMPLE", "AWS 액세스 키"),
                Map.entry("ASIA" + "1234567890ABCDEF", "AWS 액세스 키"),
                Map.entry("xox" + "b-1234567890-abcdefghij", "Slack 토큰"),
                Map.entry("xapp-" + "1-A012345-1234567890-abcdef", "Slack 토큰"),
                Map.entry("rk_" + "test_" + RANDOM, "Stripe 키"),
                Map.entry("whsec_" + RANDOM, "Stripe 키"),
                Map.entry("glpat-" + "a1B2c3D4e5F6g7H8i9J0", "GitLab 토큰"),
                Map.entry("npm_" + RANDOM, "npm 토큰"),
                Map.entry("gsk_" + RANDOM + "a1B2c3D4e5", "Groq API 키"),
                Map.entry("sb_" + "secret_" + RANDOM, "Supabase 키"),
                Map.entry("sbp_" + HEX, "Supabase 키"),
                Map.entry("eyJ" + "hbGciOiJIUzI1NiJ9." + "eyJ" + "zdWIiOiIxIn0." + RANDOM, "JWT"),
                Map.entry("https://discord.com/api/webhooks/" + "123456789012345678/" + RANDOM, "Discord 웹훅 주소"),
                Map.entry("https://hooks.slack.com/services/" + "T0123ABCD/B0123ABCD/" + RANDOM, "Slack 웹훅 주소"));
        samples.forEach((text, kind) -> {
            assertThat(blocks(text)).as(kind + " : " + text.substring(0, 6)).containsExactly(kind);
            assertThat(blocks("키는 \"" + text + "\" 예요")).as("따옴표 안 " + kind).containsExactly(kind);
        });
        for (String header : new String[] {"", "RSA ", "EC ", "OPENSSH ", "ENCRYPTED "}) {
            assertThat(blocks("-----BEGIN " + header + "PRIVATE KEY-----")).containsExactly("개인 키");
        }
        assertThat(blocks("-----BEGIN " + "PGP PRIVATE KEY BLOCK-----")).containsExactly("개인 키");
        assertThat(blocks("-----BEGIN PUBLIC KEY-----")).isEmpty();
    }

    @Test
    void 보통_글은_막지_않아요() {
        for (String text : new String[] {
                "task-" + RANDOM,
                "desk-" + RANDOM,
                "my_ghp_" + RANDOM,
                "sk-learn-tutorial-for-beginners",
                "sk-this-is-just-a-very-long-slug-name",
                "postgres://postgres:postgres@localhost:5432/app",
                "postgres://postgres:postgres@127.0.0.1/app",
                "jdbc:postgresql://orbit:Example74@db:5432/orbit",
                "https://example.com:8080/path?a=b@c",
                "{\"url\":\"http://localhost:3000\",\"mail\":\"a@b.com\"}",
                "from huggingface_hub import hf_hub_download",
                "npm_config_registry=https://registry.npmjs.org",
                "Bearer 토큰을 헤더에 넣어 줘",
                "API_KEY=process.env.OPENAI_API_KEY_V2",
                "const token = import.meta.env.VITE_TOKEN_2",
                "token = os.environ[\"TOKEN_V2_KEY\"]",
                "String secret = System.getenv(\"JWT_SECRET_2\");",
                "password = hashPassword1(input)",
                "token_url: https://example.com/oauth2/token",
                "password: 1234567890123456",
                "secret: abc123"}) {
            assertThat(scan(text)).as(text).isEmpty();
        }
    }

    @Test
    void 자리_표시는_막지_않아요() {
        for (String text : new String[] {
                "ghp_" + "x".repeat(36),
                "sk-" + "proj-" + "x".repeat(30),
                "sk-" + "ant-" + "YOUR_ANTHROPIC_API_KEY_123",
                "sk-" + "YOUR_OPENAI_KEY_1234567890abcdefghij",
                "AKIA" + "X".repeat(16),
                "Bearer YOUR_ACCESS_TOKEN_GOES_HERE_1",
                "Bearer <your-access-token>",
                "Bearer ${ACCESS_TOKEN}",
                "Bearer " + "*".repeat(24),
                "Bearer " + "x".repeat(30),
                "postgres://user:<password>@db.example.com/app",
                "postgres://user:${DB_PASSWORD}@db.example.com/app",
                "postgres://user:***@db.example.com/app",
                "postgres://user:YOUR_PASSWORD@db.example.com/app",
                "postgres://user:xxxx@db.example.com/app",
                "https://hooks.slack.com/services/T00000000/B00000000/" + "X".repeat(24),
                "password=${DB_PASSWORD_2}",
                "api_key=<your-api-key-123>",
                "secret: your-secret-value-123"}) {
            assertThat(scan(text)).as(text).isEmpty();
        }
    }

    @Test
    void 키_뒤에_점을_붙여도_막아요() {
        for (String dots : new String[] {"...", "…"}) {
            assertThat(blocks("ghp_" + RANDOM + dots)).containsExactly("GitHub 토큰");
            assertThat(blocks("Bearer " + RANDOM + dots)).containsExactly("Bearer 토큰");
            assertThat(blocks("postgres://a:" + "realPw1" + dots + "@h.example.com")).containsExactly("주소 속 비밀번호");
            assertThat(warns("password=abcd1234efgh" + dots)).containsExactly("비밀번호나 키로 보이는 값");
        }
        // 길이가 모자란 줄임 예시와, 점만 있는 비밀번호는 통과
        assertThat(scan("sk-" + "ant-api03-...")).isEmpty();
        assertThat(scan("ghp_" + "a1B2c3...")).isEmpty();
        assertThat(scan("postgres://user:...@db.example.com/app")).isEmpty();
        assertThat(scan("postgres://user:…@db.example.com/app")).isEmpty();
    }

    @Test
    void Bearer_는_숫자가_있고_코드가_아닐_때만_막아요() {
        assertThat(blocks("Authorization: Bearer " + "token-based-authentication1")).containsExactly("Bearer 토큰");
        assertThat(scan("Use bearer token-based-authentication for login")).isEmpty();
        assertThat(scan("Bearer process.env.OPENAI_API_KEY_2")).isEmpty();
        assertThat(scan("Bearer import.meta.env.VITE_TOKEN_2")).isEmpty();
        // 코드로 시작할 때만 통과해요
        assertThat(blocks("Bearer " + RANDOM + ".process.env")).containsExactly("Bearer 토큰");
        assertThat(blocks("Bearer " + "a1.import.meta.env." + RANDOM)).containsExactly("Bearer 토큰");
    }

    @Test
    void 흔한_예시는_통과하고_진짜_값이_섞이면_막아요() {
        String slack = "xox" + "b-000000000000-000000000000-";
        for (String example : new String[] {
                "sk-" + "ant-api03-" + "x".repeat(40),
                "sk-" + "ant-admin01-" + "X".repeat(40),
                slack + "X".repeat(24),
                "xox" + "b-123456789012-123456789012-" + "x".repeat(24)}) {
            assertThat(scan(example)).as(example).isEmpty();
        }
        assertThat(blocks("sk-" + "ant-api03-" + RANDOM)).containsExactly("Anthropic API 키");
        assertThat(blocks("sk-" + "ant-api03-" + "x".repeat(30) + RANDOM)).containsExactly("Anthropic API 키");
        assertThat(blocks(slack + RANDOM)).containsExactly("Slack 토큰");
        assertThat(blocks(slack + "X".repeat(20) + "a1B2")).containsExactly("Slack 토큰");
    }

    @Test
    void 점이_없는_호스트의_비밀번호는_알려만_줘요() {
        String password = "realPw123456";
        for (String host : new String[] {"postgres", "host:5432", "my-db_1", "postgres."}) {
            assertThat(scan("postgres://user:" + password + "@" + host + "/app")).as(host)
                    .containsExactly(new Finding("f", 1, "주소 속 비밀번호", Level.WARN));
        }
        for (String host : new String[] {"localhost", "127.0.0.1", "db:5432"}) {
            assertThat(scan("postgres://user:" + password + "@" + host + "/app")).as(host).isEmpty();
        }
        for (String host : new String[] {"db.example.com", "10.0.0.5", "${HOST}", "<host>", ""}) {
            assertThat(blocks("postgres://user:" + password + "@" + host + "/app")).as(host)
                    .containsExactly("주소 속 비밀번호");
        }
        // 같은 자리를 두 번 알리지 않아요
        assertThat(scan("password=postgres://user:" + password + "@postgres/app")).hasSize(1);
        assertThat(scan("https://token:" + password + "@myhost")).hasSize(1);
        assertThat(scan("https://user:ghp_" + RANDOM + "@myhost")).extracting(Finding::kind)
                .containsExactly("GitHub 토큰");
    }

    @Test
    void 자리_표시_뒤의_진짜_키는_막아요() {
        assertThat(blocks("ghp_" + "x".repeat(36) + " 대신 ghp_" + RANDOM)).containsExactly("GitHub 토큰");
        assertThat(blocks("postgres://a:***@h.com 말고 postgres://a:" + "realPw1@h.com"))
                .containsExactly("주소 속 비밀번호");
        assertThat(blocks("Bearer YOUR_TOKEN_0000000000000 → Bearer " + RANDOM)).containsExactly("Bearer 토큰");
        // example 이라는 글자만으로는 통과시키지 않아요
        assertThat(blocks("ghp_" + "example" + RANDOM)).containsExactly("GitHub 토큰");
    }

    @Test
    void 의심되는_값은_알려만_줘요() {
        for (String text : new String[] {
                "password=abcd1234efgh",
                "DB_PASSWORD: \"abcd1234efgh\"",
                "const apiKey = 'abcd1234efgh'",
                "api-key => abcd1234efgh",
                "JWT_SECRET=abcd1234efgh",
                "\"access_token\": \"abcd1234efgh\""}) {
            assertThat(warns(text)).as(text).containsExactly("비밀번호나 키로 보이는 값");
            assertThat(blocks(text)).isEmpty();
        }
        // 글자와 숫자가 섞이고 12자 이상일 때만
        assertThat(scan("password=abcdefghijklmn")).isEmpty();
        assertThat(scan("password=abc123")).isEmpty();
    }

    @Test
    void 막은_자리와_겹치는_WARN_은_빼요() {
        assertThat(scan("token=ghp_" + RANDOM)).extracting(Finding::level).containsExactly(Level.BLOCK);
        assertThat(scan("secret=postgres://a:" + "realPw123456@h.com")).extracting(Finding::level)
                .containsExactly(Level.BLOCK);
        // 다른 자리의 의심 값은 남아요
        assertThat(scan("password=abcd1234efgh ghp_" + RANDOM)).extracting(Finding::level)
                .containsExactlyInAnyOrder(Level.BLOCK, Level.WARN);
    }

    @Test
    void 칸과_줄_번호를_알려_줘요() {
        String key = "ghp_" + RANDOM;
        assertThat(scan("\n\n" + key)).containsExactly(new Finding("f", 3, "GitHub 토큰", Level.BLOCK));
        assertThat(scan("첫 줄\r\n둘째 " + key + "\r\n")).extracting(Finding::line).containsExactly(2);
        // 같은 줄의 같은 종류는 한 번만
        assertThat(scan(key + " " + key)).hasSize(1);
        assertThat(scan(key + "\n" + key)).extracting(Finding::line).containsExactly(1, 2);
        var two = SecretScan.scan(List.of(new SecretScan.Text("title", key), new SecretScan.Text("body", "\n" + key)));
        assertThat(two).extracting(Finding::field).containsExactly("title", "body");
        assertThat(two.toString()).doesNotContain(RANDOM);
    }

    @Test
    void 백_개까지만_주고_BLOCK_은_WARN_에_밀리지_않아요() {
        List<SecretScan.Text> texts = new ArrayList<>();
        texts.add(new SecretScan.Text("a", "password=abcd1234efgh\n".repeat(150)));
        texts.add(new SecretScan.Text("b", "ghp_" + RANDOM));
        List<Finding> found = SecretScan.scan(texts);
        assertThat(found).hasSize(100);
        assertThat(found.getLast()).isEqualTo(new Finding("b", 1, "GitHub 토큰", Level.BLOCK));
        assertThat(found.stream().filter(f -> f.level() == Level.WARN)).hasSize(99);
        assertThat(scan(("ghp_" + RANDOM + "\n").repeat(150))).hasSize(100);
    }

    @Test
    void 나쁜_입력도_길이에_비례하는_시간이에요() {
        String[] units = {"a", "sk-", "://a:", "token=", "-----BEGIN ", "eyJ", "eyJaaaaaaaa.", "Bearer ", "bearer a.",
                "password", "password:\"", "api_key = ", "://", "://a@", "ghp_", "xoxb-", "sk_live_", "a@", ":",
                "https://discord.com/api/webhooks/1", "https://hooks.slack.com/services/", " ", "=", "-", ".", "A", "1-",
                "api03-"};
        for (String unit : units) {
            String text = unit.repeat(30000 / unit.length() + 1).substring(0, 30000);
            for (String input : new String[] {text, "://a:" + text, "eyJ" + text, "token=" + text, "xoxb-" + text,
                    "sk-" + "ant-" + text}) {
                long started = System.nanoTime();
                SecretScan.scan(List.of(new SecretScan.Text("f", input)));
                assertThat(Duration.ofNanos(System.nanoTime() - started)).as(unit).isLessThan(Duration.ofSeconds(1));
            }
        }
    }
}

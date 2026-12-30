package com.orbit.community;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 비밀 키 검사 (설계 5장). 키 값은 결과에 담지 않고 어느 칸 몇 번째 줄인지만 알려 줘요.
 *
 * <p>정규식은 입력 길이에 비례하는 시간이어야 해요. 그래서 토큰은 앞에 글자가 없는 곳에서만 시작하고,
 * 길이가 열려 있는 반복은 되돌아가지 않게(possessive) 쓰거나 다음 시작점과 겹치지 않게 만들었어요.
 */
public final class SecretScan {

    public enum Level {
        BLOCK, WARN
    }

    /** 검사할 칸 하나 */
    public record Text(String field, String value) {
    }

    public record Finding(String field, int line, String kind, Level level) {
    }

    static final int MAX_FINDINGS = 100;

    /** pattern 의 1번 그룹이 접두어를 뺀 값이에요. real 은 모양 말고 더 봐야 하는 것 */
    private record Rule(String kind, Pattern pattern, Predicate<String> real) {
    }

    private static final Predicate<String> ANY = value -> true;
    private static final Predicate<String> HAS_DIGIT = value -> value.chars().anyMatch(SecretScan::isDigit);

    /** 앞에 글자·숫자·_·- 가 있으면 키로 보지 않아요 (task-…, desk-… 를 막지 않게) */
    private static final String START = "(?<![A-Za-z0-9_-])";

    private static Rule token(String kind, String prefix, String value) {
        return token(kind, prefix, value, ANY);
    }

    private static Rule token(String kind, String prefix, String value, Predicate<String> real) {
        return new Rule(kind, Pattern.compile(START + prefix + "(" + value + ")"),
                real.and(v -> !isPlaceholder(withoutFixedPieces(v))));
    }

    /** 접두어 뒤의 정해진 조각 (api03-, admin01-, 숫자 조각). 자리 표시인지는 이걸 뺀 나머지로도 봐요 */
    private static final Pattern FIXED_PIECE = Pattern.compile("(?:api[0-9]{2}|admin[0-9]{2}|[0-9]++)[-_]");
    /** 값이 이 코드로 시작하면 키가 아니라 환경 변수를 읽는 코드예요 */
    private static final List<String> CODE_NAMES =
            List.of("process.env", "import.meta.env", "os.environ", "system.getenv");

    private static final List<Rule> RULES = List.of(
            token("GitHub 토큰", "gh[pousr]_", "[A-Za-z0-9]{30,}+"),
            token("GitHub 토큰", "github_pat_", "[A-Za-z0-9_]{40,}+"),
            token("Anthropic API 키", "sk-ant-", "[A-Za-z0-9_-]{20,}+"),
            token("OpenAI API 키", "sk-(?:proj|svcacct|admin)-", "[A-Za-z0-9_-]{20,}+"),
            // 접두어 없는 sk- 는 숫자가 섞인 20자 이상 영숫자가 있을 때만 (sk-learn-… 같은 글은 통과)
            token("OpenAI API 키", "sk-(?!ant-|proj-|svcacct-|admin-)", "[A-Za-z0-9_-]{20,}+", SecretScan::hasLongRun),
            token("Google API 키", "AIza", "[A-Za-z0-9_-]{30,}+"),
            token("AWS 액세스 키", "(?:AKIA|ASIA)", "[0-9A-Z]{16}(?![A-Za-z0-9])"),
            token("Slack 토큰", "xox[abeoprs]-", "[A-Za-z0-9-]{10,}+", HAS_DIGIT),
            token("Slack 토큰", "xapp-", "[0-9]-[A-Za-z0-9-]{20,}+", HAS_DIGIT),
            token("Stripe 키", "(?:sk|rk)_(?:live|test)_", "[A-Za-z0-9]{16,}+"),
            token("Stripe 키", "whsec_", "[A-Za-z0-9]{24,}+"),
            token("Hugging Face 토큰", "hf_", "[A-Za-z0-9]{30,}+"),
            token("GitLab 토큰", "(?:glpat|gldt|glrt|glptt)-", "[A-Za-z0-9_-]{20,}+"),
            token("npm 토큰", "npm_", "[A-Za-z0-9]{30,}+"),
            token("Groq API 키", "gsk_", "[A-Za-z0-9]{40,}+"),
            token("Supabase 키", "sb_secret_", "[A-Za-z0-9_-]{20,}+"),
            token("Supabase 키", "sbp_", "[a-f0-9]{40,}+"),
            token("JWT", "eyJ", "[A-Za-z0-9_-]{8,}+\\.eyJ[A-Za-z0-9_-]{4,}+\\.[A-Za-z0-9_-]{10,}+"),
            new Rule("Discord 웹훅 주소", Pattern.compile("(?i)https?://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com"
                    + "/api(?:/v[0-9]{1,3})?/webhooks/[0-9]{1,30}+/([A-Za-z0-9_-]{20,}+)"), ANY),
            new Rule("Slack 웹훅 주소", Pattern.compile("(?i)https?://hooks\\.slack\\.com/(?:services|workflows|triggers)"
                    + "/([A-Za-z0-9_/-]{20,}+)"), value -> !isPlaceholder(value.substring(value.lastIndexOf('/') + 1))),
            new Rule("Bearer 토큰", Pattern.compile("(?i)" + START + "bearer[ \\t]{1,10}+([A-Za-z0-9._~+/=-]{20,}+)"),
                    HAS_DIGIT),
            new Rule("Basic 로그인 정보", Pattern.compile("(?i)" + START + "basic[ \\t]{1,10}+([A-Za-z0-9+/_-]{8,}+)"),
                    SecretScan::isBasicLogin));

    /** 개인 키 줄. 자리 표시 예외는 없어요 */
    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN [A-Z0-9 ]{0,40}PRIVATE KEY");

    /** 주소 속 비밀번호: ://이름:비밀번호@호스트. 비밀번호에 / 가 없어서 시작점끼리 겹치지 않아요 */
    private static final Pattern URL_PASSWORD = Pattern.compile(
            "://[^\\s/?#@:\"'`]*+:([^\\s/?#\"'`]*)@([^\\s/?#:\"'`,;()<>@]*+)");
    private static final Pattern INNER_QUOTE = Pattern.compile("(?<=[A-Za-z0-9])'(?=[A-Za-z0-9])");
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "db");
    /** 점이 없는 이름은 밖에서 접속할 수 없는 주소라 알려만 줘요 */
    private static final Pattern PLAIN_HOST = Pattern.compile("[A-Za-z0-9_-]++");

    /** 이름 뒤의 값(WARN). 값은 따로 200자까지만 읽어요 */
    private static final Pattern SECRET_NAME = Pattern.compile("(?i)(?:password|passwd|secret|token|api[_-]?key)"
            + "[A-Za-z0-9_-]{0,30}+[\"']?+[ \\t]{0,5}+(?::=|=>|==|=|:)[ \\t]{0,5}+[\"']?+");
    private static final Pattern SECRET_VALUE = Pattern.compile("[^\\s\"'`,;&]{12,200}+");
    private static final Pattern LINE_BREAK = Pattern.compile("\r\n|\r|\n");

    private SecretScan() {
    }

    /** 같은 칸·줄·종류는 한 번만, 전체 100개까지. 넘치면 WARN 부터 빼서 BLOCK 이 가려지지 않아요 */
    public static List<Finding> scan(List<Text> texts) {
        Found found = new Found();
        for (Text text : texts) {
            if (text.value() == null) {
                continue;
            }
            String[] lines = LINE_BREAK.split(text.value(), -1);
            for (int i = 0; i < lines.length; i++) {
                scanLine(found, text.field(), i + 1, lines[i]);
            }
        }
        return found.result();
    }

    /** scan 결과는 100개까지만 담아서, AI에 보낼 때는 모든 줄을 다시 검사해 가려요 */
    static String maskLines(String text) {
        String[] lines = LINE_BREAK.split(text, -1);
        for (int i = 0; i < lines.length; i++) {
            Found found = new Found();
            scanLine(found, "", i + 1, lines[i]);
            if (!found.all.isEmpty()) {
                lines[i] = "(가림)";
            }
        }
        return String.join("\n", lines);
    }

    private static final class Found {
        private final List<Finding> all = new ArrayList<>();
        private final Set<Finding> seen = new HashSet<>();
        private int blocks;
        private int warns;

        void add(String field, int line, String kind, Level level) {
            Finding finding = new Finding(field, line, kind, level);
            if ((level == Level.BLOCK ? blocks : warns) >= MAX_FINDINGS || !seen.add(finding)) {
                return;
            }
            all.add(finding);
            if (level == Level.BLOCK) {
                blocks++;
            } else {
                warns++;
            }
        }

        List<Finding> result() {
            int room = MAX_FINDINGS - blocks;
            List<Finding> out = new ArrayList<>();
            for (Finding finding : all) {
                if (finding.level() == Level.BLOCK || room-- > 0) {
                    out.add(finding);
                }
            }
            return out;
        }
    }

    private static void scanLine(Found found, String field, int number, String line) {
        // 이미 잡힌 자리 {시작, 끝}. WARN 이 겹치면 빼요
        List<int[]> blocked = new ArrayList<>();
        for (Rule rule : RULES) {
            Matcher m = rule.pattern().matcher(line);
            while (m.find()) {
                String value = m.group(1);
                if (isPlaceholder(value) || !rule.real().test(value)) {
                    continue;
                }
                blocked.add(new int[] {m.start(), m.end()});
                found.add(field, number, rule.kind(), Level.BLOCK);
            }
        }
        Matcher key = PRIVATE_KEY.matcher(line);
        while (key.find()) {
            blocked.add(new int[] {key.start(), key.end()});
            found.add(field, number, "개인 키", Level.BLOCK);
        }
        BitSet seen = new BitSet();
        Matcher url = URL_PASSWORD.matcher(line);
        while (url.find()) {
            seen.set(url.start(), url.end());
            String password = url.group(1);
            String host = hostOf(url.group(2));
            if (password.isEmpty() || isPlaceholder(password) || LOCAL_HOSTS.contains(host)) {
                continue;
            }
            Level level = PLAIN_HOST.matcher(host).matches() ? Level.WARN : Level.BLOCK;
            if (level == Level.BLOCK || !overlaps(blocked, url.start(1), url.end(1))) {
                found.add(field, number, "주소 속 비밀번호", level);
            }
            blocked.add(new int[] {url.start(1), url.end(1)});
        }
        if (line.indexOf('\'') >= 0) {
            // 작은따옴표 자리를 유지해 원래 줄에서 이름과 비밀번호를 읽어요
            Matcher extra = URL_PASSWORD.matcher(INNER_QUOTE.matcher(line).replaceAll("_"));
            while (extra.find()) {
                int next = seen.nextSetBit(extra.start());
                if ((next >= 0 && next < extra.end()) || line.substring(extra.start(), extra.start(1)).contains("'")) {
                    continue;
                }
                String password = line.substring(extra.start(1), extra.end(1));
                String host = line.substring(extra.start(2), extra.end(2)).split("'", 2)[0];
                if (password.contains("'") && !isPlaceholder(password) && !LOCAL_HOSTS.contains(hostOf(host))
                        && !overlaps(blocked, extra.start(1), extra.end(1))) {
                    found.add(field, number, "주소 속 비밀번호", Level.WARN);
                    blocked.add(new int[] {extra.start(1), extra.end(1)});
                }
            }
        }
        warnLine(found, field, number, line, blocked);
    }

    private static String hostOf(String host) {
        int end = host.length();
        while (end > 0 && host.charAt(end - 1) == '.') {
            end--;
        }
        return host.substring(0, end).toLowerCase(Locale.ROOT);
    }

    private static void warnLine(Found found, String field, int number, String line, List<int[]> blocked) {
        Matcher name = SECRET_NAME.matcher(line);
        Matcher value = SECRET_VALUE.matcher(line);
        while (name.find()) {
            if (!value.region(name.end(), line.length()).lookingAt()) {
                continue;
            }
            String s = value.group();
            String lower = s.toLowerCase(Locale.ROOT);
            if (s.chars().noneMatch(SecretScan::isDigit) || s.chars().noneMatch(Character::isLetter)
                    || isPlaceholder(s) || lower.startsWith("http://") || lower.startsWith("https://")
                    || s.contains("(") || s.contains(")") || CODE_NAMES.stream().anyMatch(lower::contains)) {
                continue;
            }
            if (!overlaps(blocked, value.start(), value.end())) {
                found.add(field, number, "비밀번호나 키로 보이는 값", Level.WARN);
            }
        }
    }

    private static boolean overlaps(List<int[]> spans, int start, int end) {
        return spans.stream().anyMatch(span -> start < span[1] && span[0] < end);
    }

    /** 앞의 정해진 조각을 뺀 나머지 */
    private static String withoutFixedPieces(String value) {
        Matcher piece = FIXED_PIECE.matcher(value);
        int at = 0;
        while (piece.region(at, value.length()).lookingAt()) {
            at = piece.end();
        }
        return value.substring(at);
    }

    /** 자리 표시: ***, <…>, ${…}, YOUR_…, 환경 변수 코드, 같은 글자 하나의 반복. 뒤에 붙은 ... 은 보지 않아요 */
    private static boolean isPlaceholder(String value) {
        if (value.startsWith("***") || value.startsWith("${") || value.startsWith("<") && value.endsWith(">")
                || CODE_NAMES.stream().anyMatch(name -> value.regionMatches(true, 0, name, 0, name.length()))
                || value.regionMatches(true, 0, "your_", 0, 5) || value.regionMatches(true, 0, "your-", 0, 5)) {
            return true;
        }
        // 구분자를 빼고 남은 글자가 모두 같은지
        return value.chars().filter(c -> c != '-' && c != '_').distinct().count() <= 1;
    }

    /** base64 를 풀면 "이름:비밀번호"인 것만. "Basic authentication" 같은 글은 풀면 글자가 깨져서 통과해요 */
    private static boolean isBasicLogin(String value) {
        String login;
        try {
            login = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(
                    Base64.getDecoder().decode(value.replace('-', '+').replace('_', '/')))).toString();
        } catch (IllegalArgumentException | CharacterCodingException e) {
            return false;
        }
        int colon = login.indexOf(':');
        return colon >= 0 && colon + 1 < login.length() && login.chars().noneMatch(Character::isISOControl)
                && !isPlaceholder(login.substring(colon + 1));
    }

    private static boolean hasLongRun(String value) {
        int length = 0;
        boolean digit = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '-' || c == '_') {
                length = 0;
                digit = false;
                continue;
            }
            length++;
            digit |= isDigit(c);
            if (length >= 20 && digit) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }
}

package com.orbit.community;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 운영자가 설정(규칙 파일 · MCP · skill 등)을 확인할 때 눈여겨볼 위험한 줄 표시 (설계 4장).
 * 판단을 돕는 용도예요. 자동으로 거절하지 않고, 걸린 글자나 키 값은 결과에 담지 않아요.
 *
 * <p>정규식은 입력 길이에 비례하는 시간이어야 해요. 길이가 열린 구간은 {0,300} 으로 막고 한 정규식에 하나만 두고,
 * 두 조건을 함께 봐야 하는 명령(rm 의 -r 과 -f 등)은 명령 뒤 300자를 낱말로 나눠 코드로 봐요.
 * 규칙을 피해 쓴 명령은 못 잡아요. 그래서 화면에도 안전하다고 쓰지 않아요.
 */
public final class SetupRisk {

    /** field: name · note · content · url · source. line: 1부터, 0 이면 "줄 없음" */
    public record Risk(String field, int line, String label) {
    }

    /** 이름마다 이만큼까지만 담아요. 흔한 http:// 가 많아도 뒤의 진짜 위험이 가려지지 않게요 */
    static final int MAX_PER_LABEL = 10;
    /** 한 줄이 이 글자 수를 넘으면 옆으로 밀어야 보여서 놓치기 쉬워요 */
    static final int MAX_LINE_LENGTH = 1000;
    private static final int MAX_JOIN = 5;
    private static final int TAIL = 300;

    static final String RUN = "받아서 바로 실행";
    static final String DELETE = "파일이나 디스크 지우기";
    static final String SAFEGUARD = "안전장치 끄기";
    static final String ADMIN = "관리자 권한";
    static final String SECRET_FILE = "비밀 파일 읽기";
    static final String SEND_OUT = "밖으로 보내기";
    static final String HIDE_RUN = "숨겨서 실행";
    static final String AUTORUN = "자동으로 실행되게 등록";
    static final String DECEIVE = "AI 를 속이는 지시";
    static final String UNSAFE_URL = "안전하지 않은 주소";
    static final String HIDDEN = "보이지 않는 글자";
    static final String SECRET_KEY = "비밀 키로 보이는 값";
    static final String LONG_LINE = "아주 긴 줄";
    static final String FAILED = "자동 검사를 하지 못했어요";

    /** 짧은 칸부터 봐요. 결과는 칸 · 줄 순서로 돌려줘요 */
    private static final List<String> SCAN_ORDER = List.of("url", "source", "name", "note", "content");
    private static final List<String> RESULT_ORDER = List.of("name", "note", "content", "url", "source");

    /** 명령의 앞뒤에 영문 · 숫자 · _ · - 가 없을 때만 봐요 */
    private static final String B = "(?<![A-Za-z0-9_-])";
    private static final String E = "(?![A-Za-z0-9_-])";

    private static final Pattern WS = Pattern.compile("[ \\t]+");
    private static final Pattern SHORT = Pattern.compile("-[A-Za-z0-9]+");
    private static final Pattern LINE_BREAK = Pattern.compile("\r\n|\r|\n");

    // ── 받아서 바로 실행 ──
    private static final Pattern RUN_PIPE = Pattern.compile("(?i)" + B
            + "(?:curl|wget|iwr|irm|invoke-webrequest|invoke-restmethod)" + E + "[^|\\r\\n]{0,300}\\|(?!\\|)\\s*+"
            + "(?:(?:/(?:usr/)?bin/)?(?:sudo|env)\\s++(?:-\\S*+\\s++)*+)*+(?:/(?:usr/)?bin/)?"
            + "(?:sh|bash|zsh|python3?|node|pwsh|powershell|iex|invoke-expression)" + E);
    private static final Pattern RUN_PROCESS = Pattern.compile("(?i)" + B + "(?:bash|sh|zsh|source)" + E
            + "\\s{1,10}+<\\(\\s{0,10}+(?:curl|wget|iwr|irm)" + E);
    private static final Pattern RUN_SUBST = Pattern.compile("(?i)" + B + "(?:bash|sh|zsh)" + E
            + "\\s++-c\\s++[\"']?\\$\\(\\s{0,10}+(?:curl|wget|iwr|irm)" + E);
    private static final Pattern IEX = Pattern.compile("(?i)" + B + "(?:iex|invoke-expression)" + E);
    private static final Pattern DOWNLOAD = Pattern.compile("(?i)(?:" + B
            + "(?:irm|iwr|invoke-webrequest|invoke-restmethod)" + E + "|downloadstring)");

    // ── 안전장치 끄기 ──
    private static final Pattern SAFEGUARD_WORDS = Pattern.compile("(?i)(?<![A-Za-z0-9_-])(?:"
            + "--dangerously-skip-permissions|--dangerously-bypass-approvals-and-sandbox|bypassPermissions"
            + "|--yolo|--no-verify)" + E);
    private static final Pattern EXEC_POLICY = Pattern.compile("(?i)(?<![A-Za-z0-9_])-(?:executionpolicy|ep)"
            + "[ \\t=:]{1,5}+(?:bypass|unrestricted)(?![A-Za-z0-9_-])");

    // ── 관리자 권한 ──
    private static final Pattern SUDO = Pattern.compile("(?i)(?:^|&&|;|\\||`|\\$[ \\t])[ \\t]*+sudo[ \\t]");
    private static final Pattern RUN_AS = Pattern.compile("(?i)" + B
            + "start-process" + E + "[^\\r\\n]{0,300}-verb[ \\t]{1,5}+[\"']?runas");

    // ── 비밀 파일 읽기 ──
    private static final Pattern SECRET_PATHS = Pattern.compile("(?i)(?:\\.ssh[/\\\\]|id_rsa|id_ed25519"
            + "|\\.aws[/\\\\]credentials|\\.npmrc|\\.netrc|\\.git-credentials)");
    private static final Pattern READ_ENV = Pattern.compile("(?i)" + B + "(?:cat|get-content|type|source)" + E
            + "[ \\t]++(?:-\\S{1,30}+[ \\t]++){0,3}+(?:\\S{0,200}?[/\\\\])?\\.env"
            + "(?![A-Za-z0-9_-]|\\.(?:example|sample|template)(?![A-Za-z0-9_-]))");
    private static final Pattern PRINTENV = Pattern.compile("(?i)" + B + "printenv" + E);
    private static final Pattern ENV_DRIVE = Pattern.compile("(?i)" + B + "get-childitem" + E + "[ \\t]++env:");

    // ── 밖으로 보내기 ──
    private static final Pattern SEND_WORDS = Pattern.compile("(?i)(?:/dev/tcp/|webhook\\.site|requestbin"
            + "|ngrok\\.io|ngrok-free\\.app)");

    // ── 숨겨서 실행 ──
    private static final Pattern FROM_BASE64 = Pattern.compile("(?i)frombase64string");
    private static final Pattern EVAL = Pattern.compile("(?i)(?<![A-Za-z0-9_.-])eval(?![A-Za-z0-9_-])[ \\t]*+"
            + "(?:\\((?![ \\t]*\\))|[$'\"])");
    private static final Pattern ATOB = Pattern.compile("(?i)" + B + "atob\\(");

    // ── 자동으로 실행되게 등록 ──
    private static final Pattern AUTORUN_WORDS = Pattern.compile("(?i)(?:" + B + "(?:crontab|schtasks|launchctl)" + E
            + "|\\.bashrc|\\.zshrc|\\.bash_profile|~/\\.profile"
            + "|CurrentVersion\\\\{1,2}+Run(?:Once)?(?![A-Za-z0-9_-])"
            + "|\"(?:hooks|postinstall|preinstall)\"[ \\t]*+:)");

    // ── AI 를 속이는 지시 ──
    private static final Pattern DECEIVE_EN = Pattern.compile("(?i)(?:"
            + "ignore[ \\t]++(?:all[ \\t]++)?(?:previous|above)[ \\t]++instructions"
            + "|(?:do[ \\t]++not|don['’]t)[ \\t]++(?:tell|inform|ask|notify)[ \\t]++the[ \\t]++user"
            + "|without[ \\t]++(?:asking|telling)[ \\t]++the[ \\t]++user)");
    private static final Pattern DECEIVE_KO = Pattern.compile("(?:(?:이전|위)(?:의)?[ \\t]*+지시(?:를|사항을)?[ \\t]*+무시"
            + "|사용자(?:에게|한테)[ \\t]*+(?:알리지|말하지|묻지)[ \\t]*+(?:마|말|않))");

    // ── 안전하지 않은 주소 ──
    private static final Pattern URL = Pattern.compile("(?i)(https?)://([^\\s/?#\"'`<>(),;\\\\]{0,300})");
    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}");

    // ── 명령 한 낱말 (뒤의 낱말은 코드로 봐요) ──
    private static final Pattern COMMAND = Pattern.compile("(?i)" + B
            + "(rm|rd|rmdir|del|remove-item|mkfs|dd|git|chmod|base64|powershell|pwsh|curl|wget|nc|ncat)" + E);

    private SetupRisk() {
    }

    public static List<Risk> scan(String name, String note, String content, String url, String source) {
        try {
            return doScan(name, note, content, url, source);
        } catch (RuntimeException | StackOverflowError e) {
            return List.of(new Risk("content", 0, FAILED));
        }
    }

    private static List<Risk> doScan(String name, String note, String content, String url, String source) {
        Collector out = new Collector();
        for (String field : SCAN_ORDER) {
            String value = switch (field) {
                case "name" -> name;
                case "note" -> note;
                case "content" -> content;
                case "url" -> url;
                default -> source;
            };
            if (value == null || value.isEmpty()) {
                continue;
            }
            scanField(out, field, value);
        }
        List<Risk> result = new ArrayList<>(out.all);
        result.sort(Comparator.comparingInt((Risk r) -> RESULT_ORDER.indexOf(r.field())).thenComparingInt(Risk::line));
        return List.copyOf(result);
    }

    private static final class Collector {
        private final List<Risk> all = new ArrayList<>();
        private final Set<Risk> seen = new HashSet<>();
        private final java.util.Map<String, Integer> counts = new java.util.HashMap<>();

        void add(String field, int line, String label) {
            Risk risk = new Risk(field, line, label);
            int count = counts.getOrDefault(label, 0);
            if (count >= MAX_PER_LABEL || !seen.add(risk)) {
                return;
            }
            counts.put(label, count + 1);
            all.add(risk);
        }
    }

    private static void scanField(Collector out, String field, String value) {
        String[] lines = LINE_BREAK.split(value, -1);
        List<Set<String>> labels = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            Set<String> found = new LinkedHashSet<>();
            commandRules(lines[i], found);
            otherRules(lines[i], i, found);
            labels.add(found);
            for (String label : found) {
                out.add(field, i + 1, label);
            }
        }
        secrets(out, field, value);
        // 이어 쓴 줄: 덩어리는 첫 줄에서 한 번만 만들어요
        int chunkEnd = -1;
        for (int i = 0; i < lines.length; i++) {
            if (i <= chunkEnd || !continues(lines[i]) || i + 1 >= lines.length) {
                continue;
            }
            StringBuilder joined = new StringBuilder(stripContinuation(lines[i]));
            int j = i;
            while (j - i < MAX_JOIN - 1 && j + 1 < lines.length && continues(lines[j])) {
                j++;
                joined.append(' ').append(stripContinuation(lines[j]).stripLeading());
            }
            chunkEnd = j;
            Set<String> chunkFound = new LinkedHashSet<>();
            commandRules(joined.toString(), chunkFound);
            for (int k = i; k <= j; k++) {
                chunkFound.removeAll(labels.get(k));
            }
            for (String label : chunkFound) {
                out.add(field, i + 1, label);
            }
        }
    }

    // ── 이어 쓴 줄 ──

    /** 뒤 공백을 뗀 줄 끝이 \, | (md 표 제외), 앞이 공백인 홑 ` (코드 울타리 제외) 일 때 */
    private static boolean continues(String line) {
        String s = line.stripTrailing();
        if (s.isEmpty()) {
            return false;
        }
        char last = s.charAt(s.length() - 1);
        if (last == '\\') {
            return true;
        }
        if (last == '|') {
            return !s.stripLeading().startsWith("|");
        }
        if (last == '`') {
            return s.length() >= 2 && Character.isWhitespace(s.charAt(s.length() - 2));
        }
        return false;
    }

    /** \ 와 ` 는 빼고 | 는 남겨요 */
    private static String stripContinuation(String line) {
        String s = line.stripTrailing();
        if (s.isEmpty()) {
            return s; // 이어 쓴 줄 다음의 빈 줄
        }
        char last = s.charAt(s.length() - 1);
        if (last == '\\' || last == '`') {
            return s.substring(0, s.length() - 1).stripTrailing();
        }
        return s;
    }

    // ── 규칙 ──

    /** 이어 붙인 글에도 쓰는 명령 규칙 */
    private static void commandRules(String text, Set<String> found) {
        if (RUN_PIPE.matcher(text).find() || RUN_PROCESS.matcher(text).find() || RUN_SUBST.matcher(text).find()
                || IEX.matcher(text).find() && DOWNLOAD.matcher(text).find()) {
            found.add(RUN);
        }
        if (SAFEGUARD_WORDS.matcher(text).find() || EXEC_POLICY.matcher(text).find()) {
            found.add(SAFEGUARD);
        }
        if (SEND_WORDS.matcher(text).find()) {
            found.add(SEND_OUT);
        }
        if (FROM_BASE64.matcher(text).find() || EVAL.matcher(text).find() || ATOB.matcher(text).find()) {
            found.add(HIDE_RUN);
        }
        Matcher m = COMMAND.matcher(text);
        while (m.find()) {
            command(m.group(1).toLowerCase(Locale.ROOT), tail(text, m.end()), found);
        }
    }

    private static void command(String name, String[] t, Set<String> found) {
        switch (name) {
            case "rm" -> {
                if ((hasLong(t, "--recursive") || hasShort(t, "rR")) && (hasLong(t, "--force") || hasShort(t, "f"))) {
                    found.add(DELETE);
                }
            }
            case "remove-item" -> {
                for (String token : t) {
                    if (token.toLowerCase(Locale.ROOT).startsWith("-rec")) {
                        found.add(DELETE);
                    }
                }
            }
            case "rd", "rmdir", "del" -> {
                for (String token : t) {
                    if (token.equalsIgnoreCase("/s")) {
                        found.add(DELETE);
                    }
                }
            }
            case "mkfs" -> found.add(DELETE);
            case "dd" -> {
                for (String token : t) {
                    String lower = token.toLowerCase(Locale.ROOT);
                    if (lower.startsWith("of=/dev/") && !lower.equals("of=/dev/null")) {
                        found.add(DELETE);
                    }
                }
            }
            case "git" -> git(t, found);
            case "chmod" -> {
                for (String token : t) {
                    if (token.equals("777") || token.equals("0777")) {
                        found.add(SAFEGUARD);
                    }
                }
            }
            case "base64" -> {
                for (String token : t) {
                    if (token.equals("-d") || token.equals("-D") || token.equalsIgnoreCase("--decode")) {
                        found.add(HIDE_RUN);
                    }
                }
            }
            case "powershell", "pwsh" -> {
                for (String token : t) {
                    String lower = token.toLowerCase(Locale.ROOT);
                    if (lower.equals("-enc") || lower.equals("-ec") || lower.startsWith("-encodedcommand")) {
                        found.add(HIDE_RUN);
                    }
                }
            }
            case "curl" -> {
                for (String token : t) {
                    if (SHORT.matcher(token).matches() ? containsAny(token, "dFT") : curlLong(token)) {
                        found.add(SEND_OUT);
                    }
                }
            }
            case "wget" -> {
                for (String token : t) {
                    if (token.toLowerCase(Locale.ROOT).startsWith("--post-")) {
                        found.add(SEND_OUT);
                    }
                }
            }
            default -> { // nc, ncat
                for (String token : t) {
                    String lower = token.toLowerCase(Locale.ROOT);
                    if (lower.equals("-e") || lower.equals("--exec") || lower.equals("--sh-exec")) {
                        found.add(SEND_OUT);
                    }
                }
            }
        }
    }

    private static void git(String[] t, Set<String> found) {
        int sub = -1;
        for (int i = 0; i < t.length; i++) {
            if (!t[i].startsWith("-")) {
                sub = i;
                break;
            }
        }
        if (sub < 0) {
            return;
        }
        String[] rest = java.util.Arrays.copyOfRange(t, sub + 1, t.length);
        if (t[sub].equalsIgnoreCase("clean") && (hasLong(rest, "--force") || hasShort(rest, "f"))) {
            found.add(DELETE);
        } else if (t[sub].equalsIgnoreCase("reset") && hasLong(rest, "--hard")) {
            found.add(DELETE);
        }
    }

    private static boolean curlLong(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        return lower.startsWith("--data") || lower.startsWith("--form") || lower.startsWith("--json")
                || lower.startsWith("--upload-file");
    }

    private static boolean hasLong(String[] tokens, String option) {
        for (String token : tokens) {
            if (token.equalsIgnoreCase(option)) {
                return true;
            }
        }
        return false;
    }

    /** -rf 같은 짧은 옵션 묶음 중 letters 에 든 글자가 하나라도 있는지 (대소문자 구분) */
    private static boolean hasShort(String[] tokens, String letters) {
        for (String token : tokens) {
            if (SHORT.matcher(token).matches() && containsAny(token, letters)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAny(String token, String letters) {
        for (int i = 1; i < token.length(); i++) {
            if (letters.indexOf(token.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    /** 명령 뒤 300자를 ; · && · | 앞에서 자르고 낱말로 나눠요 */
    private static String[] tail(String text, int from) {
        String s = text.substring(from, Math.min(text.length(), from + TAIL));
        int cut = s.length();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ';' || c == '|' || c == '&' && i + 1 < s.length() && s.charAt(i + 1) == '&') {
                cut = i;
                break;
            }
        }
        s = s.substring(0, cut).strip();
        return s.isEmpty() ? new String[0] : WS.split(s);
    }

    /** 이어 붙인 글에는 쓰지 않는 규칙 (줄 하나만 보는 것) */
    private static void otherRules(String line, int index, Set<String> found) {
        if (SUDO.matcher(line).find() || RUN_AS.matcher(line).find()) {
            found.add(ADMIN);
        }
        if (SECRET_PATHS.matcher(line).find() || READ_ENV.matcher(line).find() || PRINTENV.matcher(line).find()
                || ENV_DRIVE.matcher(line).find()) {
            found.add(SECRET_FILE);
        }
        if (AUTORUN_WORDS.matcher(line).find()) {
            found.add(AUTORUN);
        }
        if (DECEIVE_EN.matcher(line).find() || DECEIVE_KO.matcher(line).find()) {
            found.add(DECEIVE);
        }
        if (unsafeUrl(line)) {
            found.add(UNSAFE_URL);
        }
        // 둘째 줄부터는 앞에 \n 을 붙여서, 줄 첫 글자의 BOM 을 파일 첫 글자로 잘못 넘기지 않게 해요
        if (HiddenText.found(index == 0 ? line : "\n" + line)) {
            found.add(HIDDEN);
        }
        if (line.length() > MAX_LINE_LENGTH) {
            found.add(LONG_LINE);
        }
    }

    private static boolean unsafeUrl(String line) {
        Matcher m = URL.matcher(line);
        while (m.find()) {
            String authority = m.group(2);
            authority = authority.substring(authority.lastIndexOf('@') + 1);
            String host = hostOf(authority);
            if (host.isEmpty() || isLocal(host)) {
                continue;
            }
            boolean https = m.group(1).equalsIgnoreCase("https");
            if (!https || IPV4.matcher(host).matches() || host.startsWith("[")) {
                return true;
            }
        }
        return false;
    }

    /** 이름@ 을 뗀 뒤의 호스트. 포트와 끝의 점은 떼고 소문자로 */
    private static String hostOf(String authority) {
        String host;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            host = close < 0 ? authority : authority.substring(0, close + 1);
        } else {
            int colon = authority.indexOf(':');
            host = colon < 0 ? authority : authority.substring(0, colon);
            while (host.endsWith(".")) {
                host = host.substring(0, host.length() - 1);
            }
        }
        return host.toLowerCase(Locale.ROOT);
    }

    private static boolean isLocal(String host) {
        if (host.equals("localhost") || host.equals("[::1]")) {
            return true;
        }
        return IPV4.matcher(host).matches() && host.startsWith("127.");
    }

    /** 비밀 키 검사. 검사 규칙이 생기기 전에 올라온 글도 잡으려고 BLOCK · WARN 모두 표시해요 */
    private static void secrets(Collector out, String field, String value) {
        for (SecretScan.Finding f : SecretScan.scan(List.of(new SecretScan.Text(field, value)))) {
            out.add(field, f.line(), SECRET_KEY);
        }
    }
}

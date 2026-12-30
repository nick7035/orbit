package com.orbit.code;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 에게 보낼 바뀐 줄(diff) 만들기 + 비밀 값 가리기.
 *
 * <p>코드는 외부(Claude API)로 나가니까 보내기 전에 꼭 이걸 거쳐요.
 * <ul>
 *   <li>.env, 키 파일(.pem, .key, id_rsa …)은 내용을 아예 안 보내요</li>
 *   <li>password = …, api_key: … 같은 값과 ghp_…, sk-ant-… 같은 토큰 모양은 *** 로 가려요 (따옴표 안은 공백까지 통째로)</li>
 *   <li>DB 주소 속 비밀번호(postgres://사용자:비밀번호@host)도 *** 로 가려요</li>
 *   <li>파일 하나·전체 크기에 상한을 둬요 (비용·속도)</li>
 * </ul>
 */
public final class DiffText {

    /** 파일 하나에 보낼 최대 글자 수 */
    public static final int MAX_FILE = 4_000;
    /** 한 번에 보낼 최대 글자 수 (모든 파일 합계) */
    public static final int MAX_TOTAL = 24_000;
    private static final int CONTEXT = 2;

    private static final Pattern SECRET_FILE = Pattern.compile(
            "(?i)(^|/)(\\.env(\\..+)?|id_rsa.*|id_ed25519.*|.*\\.(pem|key|p12|pfx|jks|keystore)|credentials.*\\.json|.*secret.*)$");
    /** 그룹 1: 이름과 = 까지, 2·3: 큰·작은따옴표 안의 값(닫는 따옴표가 없으면 줄 끝까지), 4: 따옴표 없는 값 */
    private static final Pattern ASSIGNED_SECRET = Pattern.compile(
            "(?i)((?:api[_-]?key|secret|password|passwd|pwd|token|access[_-]?key|private[_-]?key|client[_-]?secret)"
                    + "[\"']?\\s*[:=]\\s*)"
                    + "(?:\"((?:[^\"\\\\]++|\\\\.?)*+)\"?|'((?:[^'\\\\]++|\\\\.?)*+)'?|([^\"'\\s,;]{4,}))");
    /** 주소 속 계정: 스킴://사용자:비밀번호@ (비밀번호에 @ 가 있어도 마지막 @ 앞까지) */
    private static final Pattern URL_PASSWORD = Pattern.compile(
            "(?i)([a-z][a-z0-9+.-]*://[^/\\s:@\"'`]*:)[^/\\s\"'`]+@");
    private static final Pattern TOKEN = Pattern.compile(
            "(gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-ant-[A-Za-z0-9_-]{10,}|sk-[A-Za-z0-9]{20,}"
                    + "|AKIA[0-9A-Z]{16}|xox[baprs]-[A-Za-z0-9-]{10,}|eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,})");
    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----");

    /** 보낼 파일 하나 */
    public record FileDiff(String path, String status, String diff, boolean truncated) {
    }

    private DiffText() {
    }

    /** 내용을 보내면 안 되는 파일인지 (.env.example 은 괜찮아요) */
    public static boolean isSecretFile(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".env.example") || lower.endsWith(".env.sample")) {
            return false;
        }
        return SECRET_FILE.matcher(path).find();
    }

    /** 비밀 값처럼 보이는 것을 *** 로 */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        boolean inKey = false;
        for (String line : text.split("\n", -1)) {
            if (PRIVATE_KEY.matcher(line).find()) {
                inKey = !line.contains("END");
                out.append(line.replaceAll("PRIVATE KEY-----.*", "PRIVATE KEY----- ***")).append('\n');
                continue;
            }
            if (inKey) {
                if (line.contains("-----END")) {
                    inKey = false;
                    out.append(line).append('\n');
                }
                continue; // 키 본문은 통째로 빼요
            }
            String l = URL_PASSWORD.matcher(line).replaceAll("$1***@");
            l = ASSIGNED_SECRET.matcher(l).replaceAll(DiffText::maskAssigned);
            l = TOKEN.matcher(l).replaceAll("***");
            out.append(l).append('\n');
        }
        out.setLength(out.length() - 1);
        return out.toString();
    }

    /** 값만 *** 로 바꾸고 따옴표는 그대로. 4글자보다 짧은 값(빈 문자열 등)은 두어요 */
    private static String maskAssigned(MatchResult m) {
        String all = m.group();
        for (int g = 2; g <= 4; g++) {
            String value = m.group(g);
            if (value != null && value.length() >= 4) {
                all = all.substring(0, m.start(g) - m.start()) + "***" + all.substring(m.end(g) - m.start());
            }
        }
        return Matcher.quoteReplacement(all);
    }

    /**
     * before → after 의 unified diff (앞뒤 2줄씩). 너무 크면 앞부분만 보내고 truncated=true.
     * status: A 새 파일 / M 고침 / D 지움
     */
    public static FileDiff of(String path, String status, String before, String after) {
        if (isSecretFile(path)) {
            return new FileDiff(path, status, "(비밀 값이 있을 수 있는 파일이라 내용은 보내지 않았어요)", false);
        }
        String diff = unified(before == null ? "" : before, after == null ? "" : after);
        return cap(path, status, mask(diff));
    }

    /** GitHub 이 준 patch (이미 diff 모양) */
    public static FileDiff ofPatch(String path, String status, String patch) {
        if (isSecretFile(path)) {
            return new FileDiff(path, status, "(비밀 값이 있을 수 있는 파일이라 내용은 보내지 않았어요)", false);
        }
        if (patch == null) {
            return new FileDiff(path, status, "(바뀐 내용을 볼 수 없는 파일: 너무 크거나 글자가 아니에요)", false);
        }
        return cap(path, status, mask(patch));
    }

    /** 전체 크기 상한: 넘치면 뒤쪽 파일은 이름만 보내요 */
    public static List<FileDiff> limitTotal(List<FileDiff> files) {
        List<FileDiff> out = new ArrayList<>();
        int total = 0;
        for (FileDiff f : files) {
            int len = f.diff().length();
            if (total + len > MAX_TOTAL) {
                out.add(new FileDiff(f.path(), f.status(), "(한 번에 보낼 수 있는 양을 넘어서 내용은 뺐어요)", true));
            } else {
                out.add(f);
                total += len;
            }
        }
        return out;
    }

    private static FileDiff cap(String path, String status, String diff) {
        if (diff.length() <= MAX_FILE) {
            return new FileDiff(path, status, diff, false);
        }
        int cut = diff.lastIndexOf('\n', MAX_FILE);
        return new FileDiff(path, status, diff.substring(0, cut > 0 ? cut : MAX_FILE), true);
    }

    /** 줄 단위 비교 (Merge3 의 Myers diff 를 써요) */
    static String unified(String before, String after) {
        String[] a = before.isEmpty() ? new String[0] : before.split("\n", -1);
        String[] b = after.isEmpty() ? new String[0] : after.split("\n", -1);
        int[] m = Merge3.match(a, b);
        if (m == null) { // 너무 커서 비교 못 함: 새 내용 앞부분만
            return "@@ 비교하기엔 너무 큰 파일이에요 (새 내용 앞부분) @@\n+" + String.join("\n+", java.util.Arrays.copyOf(b, Math.min(b.length, 120)));
        }
        // ops: ' ' 같음, '-' 지움, '+' 추가 (a·b 줄 번호와 함께)
        List<int[]> ops = new ArrayList<>(); // {kind, ai, bi}
        int j = 0;
        for (int i = 0; i < a.length; i++) {
            if (m[i] < 0) {
                ops.add(new int[] {'-', i, j});
                continue;
            }
            while (j < m[i]) {
                ops.add(new int[] {'+', i, j++});
            }
            ops.add(new int[] {' ', i, j++});
        }
        while (j < b.length) {
            ops.add(new int[] {'+', a.length, j++});
        }
        StringBuilder out = new StringBuilder();
        int k = 0;
        while (k < ops.size()) {
            if (ops.get(k)[0] == ' ') {
                k++;
                continue;
            }
            int start = Math.max(0, k - CONTEXT);
            int end = k;
            int lastChange = k;
            while (end < ops.size() && (ops.get(end)[0] != ' ' || end - lastChange <= CONTEXT * 2)) {
                if (ops.get(end)[0] != ' ') {
                    lastChange = end;
                }
                end++;
            }
            end = Math.min(ops.size(), lastChange + CONTEXT + 1);
            int aStart = ops.get(start)[1], bStart = ops.get(start)[2], aLen = 0, bLen = 0;
            StringBuilder h = new StringBuilder();
            for (int x = start; x < end; x++) {
                int[] op = ops.get(x);
                if (op[0] == ' ') {
                    h.append(' ').append(a[op[1]]).append('\n');
                    aLen++;
                    bLen++;
                } else if (op[0] == '-') {
                    h.append('-').append(a[op[1]]).append('\n');
                    aLen++;
                } else {
                    h.append('+').append(b[op[2]]).append('\n');
                    bLen++;
                }
            }
            out.append("@@ -").append(aStart + 1).append(',').append(aLen)
                    .append(" +").append(bStart + 1).append(',').append(bLen).append(" @@\n").append(h);
            k = end;
        }
        return out.toString().stripTrailing();
    }
}

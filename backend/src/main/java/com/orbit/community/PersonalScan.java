package com.orbit.community;

import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 가져오기·발사·설정 확인에서 개인정보를 비밀 키로 표시하지 않도록 SecretScan과 나눠요 */
final class PersonalScan {
    private static final Pattern USER = Pattern.compile("://[^\\s/?#\"'<>]*@");
    private static final Pattern PHONE = Pattern.compile("(?<![a-zA-Z0-9-])(?<!\\d\\.)"
            + "(?:(?:01[016789]|\\+82[ -]?0?10)[ .-]?\\d{3,4}[ .-]?|0(?:2|[3-6]\\d)-\\d{3,4}-)"
            + "\\d{4}(?![a-zA-Z0-9-]|\\.\\d)");
    private static final Pattern EMAIL = Pattern.compile("(?i)(?<![a-z0-9._%+-])([a-z0-9._%+-]++)@"
            + "((?:[a-z0-9][a-z0-9-]{0,62}\\.){1,126}[a-z]{2,63})(?![a-z0-9-])");
    private static final Set<String> EXAMPLES = Set.of("example.com", "example.org", "example.net",
            "test.com", "localhost", "users.noreply.github.com");

    private PersonalScan() {
    }

    static boolean link(String field) {
        return field.equals("siteUrl") || field.equals("repoUrl") || field.endsWith(".url");
    }

    static boolean personal(String kind) {
        return kind.equals("전화번호") || kind.equals("이메일 주소");
    }

    static List<SecretScan.Finding> scan(List<SecretScan.Text> texts) {
        Set<SecretScan.Finding> out = new LinkedHashSet<>();
        for (var t : texts) {
            if (link(t.field()) || t.value() == null) {
                continue;
            }
            int line = 0;
            for (String value : t.value().split("\\r\\n?|\\n")) {
                int number = ++line;
                matches(value, (start, end, kind) -> {
                    if (out.size() < SecretScan.MAX_FINDINGS) {
                        out.add(new SecretScan.Finding(t.field(), number, kind, SecretScan.Level.WARN));
                    }
                });
                if (out.size() == SecretScan.MAX_FINDINGS) {
                    return List.copyOf(out);
                }
            }
        }
        return List.copyOf(out);
    }

    /** 찾은 값들 그대로 */
    static Set<String> values(String text) {
        Set<String> out = new LinkedHashSet<>();
        matches(text, (start, end, kind) -> out.add(text.substring(start, end)));
        return out;
    }

    static String mask(String text) {
        BitSet hidden = new BitSet();
        matches(text, (start, end, kind) -> hidden.set(start, end));
        StringBuilder out = new StringBuilder();
        int from = 0;
        for (int start = hidden.nextSetBit(0); start >= 0; start = hidden.nextSetBit(from)) {
            out.append(text, from, start).append("(가림)");
            from = hidden.nextClearBit(start);
        }
        return out.append(text, from, text.length()).toString();
    }

    private interface Match {
        void accept(int start, int end, String kind);
    }

    private static void matches(String text, Match match) {
        BitSet users = new BitSet();
        Matcher user = USER.matcher(text);
        while (user.find()) {
            users.set(user.start(), user.end());
        }
        Matcher email = EMAIL.matcher(text);
        while (email.find()) {
            String name = email.group(1).toLowerCase(Locale.ROOT);
            if (!users.get(email.start()) && !name.startsWith("your") && !name.equals("git")
                    && !name.equals("noreply") && !name.equals("no-reply")
                    && !EXAMPLES.contains(email.group(2).toLowerCase(Locale.ROOT))) {
                match.accept(email.start(), email.end(), "이메일 주소");
            }
        }
        Matcher phone = PHONE.matcher(text);
        while (phone.find()) {
            String digits = phone.group().replaceAll("\\D", "");
            String tail = digits.substring(digits.length() - 8);
            if (!users.get(phone.start()) && !tail.matches("(\\d)\\1{7}")
                    && !(digits.matches("(?:010|820?10)12345678"))) {
                match.accept(phone.start(), phone.end(), "전화번호");
            }
        }
    }
}

package com.orbit.cloud;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** ZIP 안에서 같은 폴더의 파일과 하위 폴더는 이름을 함께 세요. */
final class ZipNames {

    private static final Pattern UNSAFE = Pattern.compile("[/\\\\:*?\"<>|\\p{Cc}]");
    private static final Pattern RESERVED = Pattern.compile("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]", Pattern.CASE_INSENSITIVE);
    private static final int MAX = 250;

    private ZipNames() {
    }

    private static String trimEnd(String name) {
        int end = name.length();
        while (end > 0 && (name.charAt(end - 1) == '.' || name.charAt(end - 1) == ' ')) {
            end--;
        }
        return end == 0 ? "_" : name.substring(0, end);
    }

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    static String clean(String raw) {
        String name = trimEnd(UNSAFE.matcher(raw).replaceAll("_"));
        int dot = name.indexOf('.');
        String first = dot < 0 ? name : name.substring(0, dot).stripTrailing();
        if (RESERVED.matcher(first).matches()) {
            name = "_" + name;
        }
        return fit(name, "");
    }

    static String fit(String name, String suffix) {
        int dot = name.lastIndexOf('.');
        String ext = dot > 0 && bytes(name.substring(dot)) <= 32 ? name.substring(dot) : "";
        String base = name.substring(0, name.length() - ext.length());
        int left = MAX - bytes(ext) - bytes(suffix);
        int end = 0;
        while (end < base.length()) {
            int next = end + Character.charCount(base.codePointAt(end));
            left -= bytes(base.substring(end, next));
            if (left < 0) break;
            end = next;
        }
        return trimEnd(base.substring(0, end)) + suffix + ext;
    }

    static final class Directory {
        private final String prefix;
        private final Set<String> used = new HashSet<>();
        private final Directory settings;

        Directory(String name, boolean launch) {
            this(launch, clean(name) + "/");
        }

        private Directory(boolean launch, String prefix) {
            this.prefix = prefix;
            this.settings = launch ? new Directory(false, prefix + "설정/") : null;
        }

        private String allocate(String raw) {
            String name = clean(raw);
            String candidate = name;
            for (int n = 2; !used.add(candidate.toLowerCase(Locale.ROOT)); n++) {
                candidate = fit(name, " (" + n + ")");
            }
            return prefix + candidate;
        }

        Directory child(String name) {
            return child(name, false);
        }

        /** launch: 이 하위 폴더가 발사 폴더면 그 안의 설정 파일도 설정/ 아래로 가요 */
        Directory child(String name, boolean launch) {
            return new Directory(launch, (settings == null ? this : settings).allocate(name) + "/");
        }

        String file(String name) {
            if (settings != null && !name.equals("시작하기.md") && !name.equals("프롬프트.md")) {
                return settings.allocate(name);
            }
            return allocate(name);
        }
    }
}

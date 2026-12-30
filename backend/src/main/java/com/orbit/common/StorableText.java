package com.orbit.common;

/** DB(PostgreSQL)에 저장할 수 있는 글인지 봐요 */
public final class StorableText {

    private StorableText() {
    }

    /** NUL 과 짝이 없는 서로게이트는 저장할 수 없어요 */
    public static boolean ok(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == 0 || Character.isLowSurrogate(c)) {
                return false;
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) {
                    return false;
                }
                i++;
            }
        }
        return true;
    }
}

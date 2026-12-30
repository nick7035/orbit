package com.orbit.common;

/** 앞말의 받침에 맞는 조사를 붙여요. "을(를)" 처럼 둘 다 적지 않게 해요 (화면의 josa.js 와 같은 규칙) */
public final class Josa {

    private Josa() {
    }

    /** Josa.attach("파일", "을", "를") → "파일을" */
    public static String attach(String word, String withFinal, String withoutFinal) {
        return word + (hasFinal(word) ? withFinal : withoutFinal);
    }

    private static boolean hasFinal(String word) {
        int end = word.length();
        while (end > 0 && !Character.isLetterOrDigit(word.charAt(end - 1))) {
            end--;
        }
        if (end == 0) {
            return false;
        }
        char ch = Character.toLowerCase(word.charAt(end - 1));
        if (ch >= '가' && ch <= '힣') {
            return (ch - '가') % 28 != 0;
        }
        // 숫자와 영어는 읽는 소리로: 영 일 삼 육 칠 팔 · 엘 엠 엔 알
        return "013678lmnr".indexOf(ch) >= 0;
    }
}

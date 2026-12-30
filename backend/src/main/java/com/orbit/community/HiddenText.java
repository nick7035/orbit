package com.orbit.community;

/**
 * 보이지 않는 글자 검사. 있으면 AI 에게 몰래 지시를 숨길 수 있어서 발사할 때 걸러요 (설계 4-5).
 * 걸린 글자 자체는 어디에도 남기지 않고 "있다 / 없다"만 알려 줘요.
 */
final class HiddenText {

    private static final int BOM = 0xFEFF;
    private static final int ZWJ = 0x200D;
    private static final int BLACK_FLAG = 0x1F3F4;
    private static final int TAG_END = 0xE007F;
    /** 영국 · 스코틀랜드 · 웨일스 깃발 (gbeng · gbsct · gbwls) 의 태그 글자 */
    private static final String[] REGION_TAGS = {"gbeng", "gbsct", "gbwls"};

    private HiddenText() {
    }

    /** 하나라도 있으면 true */
    static boolean found(String text) {
        return filter(text, null);
    }

    static String strip(String text) {
        StringBuilder out = new StringBuilder();
        filter(text, out);
        return out.toString();
    }

    private static boolean filter(String text, StringBuilder out) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int[] cps = text.codePoints().toArray();
        int i = cps.length > 0 && cps[0] == BOM ? 1 : 0;
        while (i < cps.length) {
            int cp = cps[i];
            if (cp == BLACK_FLAG) {
                int used = regionFlagLength(cps, i);
                if (used > 0) {
                    if (out != null) {
                        out.append(new String(cps, i, used));
                    }
                    i += used;
                    continue;
                }
            }
            boolean remove;
            if (cp == 0xFE0E || cp == 0xFE0F) {
                remove = i > 0 && (cps[i - 1] == 0xFE0E || cps[i - 1] == 0xFE0F);
            } else if (cp == ZWJ) {
                remove = !emojiBefore(cps, i) || !(i + 1 < cps.length && emoji(cps[i + 1]));
            } else {
                remove = hidden(cp);
            }
            if (remove && out == null) {
                return true;
            } else if (!remove && out != null) {
                out.appendCodePoint(cp);
            }
            i++;
        }
        return false;
    }

    /** U+1F3F4 + 태그 글자 + U+E007F 가 정확히 지역 깃발이면 그 길이, 아니면 0 */
    private static int regionFlagLength(int[] cps, int start) {
        for (String region : REGION_TAGS) {
            int length = 1 + region.length() + 1;
            if (start + length > cps.length || cps[start + length - 1] != TAG_END) {
                continue;
            }
            boolean same = true;
            for (int k = 0; k < region.length(); k++) {
                if (cps[start + 1 + k] != 0xE0000 + region.charAt(k)) {
                    same = false;
                    break;
                }
            }
            if (same) {
                return length;
            }
        }
        return 0;
    }

    /** ZWJ 바로 앞이 이모지인지 (변형 고르기 · 피부색은 건너뛰어요) */
    private static boolean emojiBefore(int[] cps, int zwj) {
        int k = zwj - 1;
        while (k >= 0 && (cps[k] == 0xFE0F || cps[k] == 0xFE0E || (cps[k] >= 0x1F3FB && cps[k] <= 0x1F3FF))) {
            k--;
        }
        return k >= 0 && emoji(cps[k]);
    }

    private static boolean emoji(int cp) {
        if ((cp >= '0' && cp <= '9') || cp == '#' || cp == '*') {
            return false;
        }
        return Character.isEmoji(cp);
    }

    private static boolean hidden(int cp) {
        if (Character.getType(cp) == Character.FORMAT) {
            return true;
        }
        return cp == 0x034F || cp == 0x115F || cp == 0x1160 || cp == 0x17B4 || cp == 0x17B5
                || (cp >= 0x180B && cp <= 0x180F) || cp == 0x3164 || cp == 0xFFA0
                || (cp >= 0xFE00 && cp <= 0xFE0D) || (cp >= 0xE0100 && cp <= 0xE01EF);
    }
}

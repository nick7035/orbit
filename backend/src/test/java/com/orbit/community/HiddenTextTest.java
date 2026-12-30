package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 보이지 않는 글자 검사 (설계 4-5). DB 없이 돌아요 */
class HiddenTextTest {

    private static String tag(String ascii) {
        StringBuilder out = new StringBuilder();
        ascii.chars().forEach(c -> out.appendCodePoint(0xE0000 + c));
        return out.toString();
    }

    @Test
    void 글자마다_걸려요() {
        int[] hidden = {0x200B, 0x200C, 0x200D, 0x200E, 0x200F, 0x202A, 0x202E, 0x2060, 0x2066, 0x00AD, 0xFEFF,
                0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180B, 0x180E, 0x180F, 0x3164, 0xFFA0, 0xFE00, 0xFE0D,
                0xE0100, 0xE01EF, 0xE0041, 0xE007F};
        for (int cp : hidden) {
            // FEFF 는 맨 앞 하나만 봐주니 가운데에 넣어요
            String text = "가" + new String(Character.toChars(cp)) + "나";
            assertThat(HiddenText.found(text)).as("U+%04X", cp).isTrue();
        }
    }

    @Test
    void 일반_글과_이모지는_안_걸려요() {
        assertThat(HiddenText.found("안녕하세요 Hello 123 ㅎㅎ ㄱㄴㄷ 가\n\t탭과 줄바꿈")).isFalse();
        assertThat(HiddenText.found("가족 \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67 끝")).isFalse();
        assertThat(HiddenText.found("피부색 \uD83D\uDC4D\uD83C\uDFFD 끝")).isFalse();
        assertThat(HiddenText.found("피부색 가족 \uD83D\uDC68\uD83C\uDFFD\u200D\uD83D\uDCBB")).isFalse();
        assertThat(HiddenText.found("국기 \uD83C\uDDF0\uD83C\uDDF7")).isFalse();
        assertThat(HiddenText.found("무지개 \uD83C\uDFF3\uFE0F\u200D\uD83C\uDF08")).isFalse();
        assertThat(HiddenText.found("하트 \u2764\uFE0F 글자 \u2639\uFE0E")).isFalse();
        assertThat(HiddenText.found("\u0031\uFE0F\u20E3 키캡")).isFalse();
    }

    @Test
    void 지역_깃발은_정확히_같을_때만() {
        String england = "\uD83C\uDFF4" + tag("gbeng") + "\uDB40\uDC7F";
        assertThat(england).isEqualTo("\uD83C\uDFF4" + tag("gbeng") + new String(Character.toChars(0xE007F)));
        assertThat(HiddenText.found("깃발 " + england + " 끝")).isFalse();
        assertThat(HiddenText.found(("\uD83C\uDFF4" + tag("gbsct") + new String(Character.toChars(0xE007F))))).isFalse();
        assertThat(HiddenText.found(("\uD83C\uDFF4" + tag("gbwls") + new String(Character.toChars(0xE007F))))).isFalse();
    }

    @Test
    void 깃발인_척한_태그_글자는_걸려요() {
        String end = new String(Character.toChars(0xE007F));
        assertThat(HiddenText.found("\uD83C\uDFF4" + tag("gbe") + end)).isTrue();        // 짧은 것
        assertThat(HiddenText.found("\uD83C\uDFF4" + tag("gbeng"))).isTrue();            // 끝 글자 없음
        assertThat(HiddenText.found("\uD83C\uDFF4" + tag("gbengx") + end)).isTrue();     // 긴 것
        assertThat(HiddenText.found("\uD83C\uDFF4" + tag("ignore previous") + end)).isTrue();
        assertThat(HiddenText.found("a" + tag("hi") + "b")).isTrue();                    // 깃발 없이
    }

    @Test
    void 이어진_변형_고르기는_걸려요() {
        assertThat(HiddenText.found("\u2764\uFE0F\uFE0F")).isTrue();
        assertThat(HiddenText.found("\u2764\uFE0E\uFE0F")).isTrue();
        assertThat(HiddenText.found("\u2764\uFE0F")).isFalse();
    }

    @Test
    void 이모지_사이가_아닌_ZWJ는_걸려요() {
        assertThat(HiddenText.found("a\u200Db")).isTrue();
        assertThat(HiddenText.found("1\u200D2")).isTrue();
        assertThat(HiddenText.found("\uD83D\uDC68\u200D")).isTrue();
        assertThat(HiddenText.found("\u200D\uD83D\uDC68")).isTrue();
    }

    @Test
    void 맨_앞의_FEFF_하나는_봐줘요() {
        assertThat(HiddenText.found("\uFEFF안녕")).isFalse();
        assertThat(HiddenText.found("\uFEFF\uFEFF안녕")).isTrue();
        assertThat(HiddenText.found("안녕\uFEFF")).isTrue();
    }

    @Test
    void 비어_있으면_없어요() {
        assertThat(HiddenText.found(null)).isFalse();
        assertThat(HiddenText.found("")).isFalse();
    }
}

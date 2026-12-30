package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 브라우저가 보낸 파일 종류가 쓸 수 없는 값이면 확장자로 추측해요 */
class FileMimeTest {

    @Test
    void 정상_값은_그대로_써요() {
        assertThat(FileTypes.detectMime("a.bin", "text/plain;charset=UTF-8")).isEqualTo("text/plain;charset=UTF-8");
    }

    @Test
    void 깨졌거나_와일드카드거나_너무_긴_값은_버려요() {
        for (String bad : new String[] {"abc", "text/", "*/*", "image/*", "text/plain;x=" + "a".repeat(100)}) {
            assertThat(FileTypes.detectMime("a.png", bad)).as(bad).isEqualTo("image/png");
            assertThat(FileTypes.detectMime("noext", bad)).as(bad).isEqualTo("application/octet-stream");
        }
        assertThat(FileTypes.parseMime("abc")).isNull();
        assertThat(FileTypes.parseMime("*/*")).isNull();
    }
}

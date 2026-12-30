package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

/** 사진 종류·크기 읽기: 잘리거나 이상한 파일에서도 오류 없이 null 을 돌려줘요 */
class ImageSniffTest {

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] png(int w, int h) {
        byte[] b = new byte[33];
        byte[] head = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
        System.arraycopy(head, 0, b, 0, head.length);
        for (int i = 0; i < 4; i++) {
            b[16 + i] = (byte) (w >>> (24 - 8 * i));
            b[20 + i] = (byte) (h >>> (24 - 8 * i));
        }
        return b;
    }

    private static byte[] jpeg(int w, int h) {
        return new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 4, 0, 0,
                (byte) 0xFF, (byte) 0xC0, 0, 11, 8, (byte) (h >> 8), (byte) h, (byte) (w >> 8), (byte) w, 3, 0, 0};
    }

    private static byte[] riff(String chunk, int length) {
        byte[] b = new byte[length];
        System.arraycopy(ascii("RIFF"), 0, b, 0, 4);
        System.arraycopy(ascii("WEBP" + chunk), 0, b, 8, 8);
        return b;
    }

    private static byte[] vp8(int w, int h) {
        byte[] b = riff("VP8 ", 30);
        b[23] = (byte) 0x9D;
        b[24] = 0x01;
        b[25] = 0x2A;
        b[26] = (byte) w;
        b[27] = (byte) (w >> 8);
        b[28] = (byte) h;
        b[29] = (byte) (h >> 8);
        return b;
    }

    private static byte[] vp8l(int w, int h, int length) {
        byte[] b = riff("VP8L", length);
        b[20] = 0x2F;
        int bits = (w - 1) | (h - 1) << 14;
        b[21] = (byte) bits;
        b[22] = (byte) (bits >> 8);
        b[23] = (byte) (bits >> 16);
        b[24] = (byte) (bits >> 24);
        return b;
    }

    private static byte[] vp8x(int w, int h, int flags) {
        byte[] b = riff("VP8X", 30);
        b[20] = (byte) flags;
        b[24] = (byte) (w - 1);
        b[25] = (byte) ((w - 1) >> 8);
        b[26] = (byte) ((w - 1) >> 16);
        b[27] = (byte) (h - 1);
        b[28] = (byte) ((h - 1) >> 8);
        b[29] = (byte) ((h - 1) >> 16);
        return b;
    }

    @Test
    void 종류를_알아봐요() {
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0};

        assertThat(ImageSniff.detect(png(1, 1))).isEqualTo("png");
        assertThat(ImageSniff.detect(jpeg(1, 1))).isEqualTo("jpeg");
        assertThat(ImageSniff.detect(vp8(1, 1))).isEqualTo("webp");
        assertThat(ImageSniff.detect(vp8l(1, 1, 25))).isEqualTo("webp");
        assertThat(ImageSniff.detect(vp8x(1, 1, 0))).isEqualTo("webp");
        assertThat(ImageSniff.detect(gif)).isEqualTo("gif"); // 마켓은 GIF 도 받아요
        assertThat(ImageSniff.detect(ascii("hello"))).isNull();
        assertThat(ImageSniff.detect(null)).isNull();
        assertThat(ImageSniff.detect(new byte[0])).isNull();
    }

    @Test
    void 크기를_읽어요() {
        assertThat(ImageSniff.size(png(640, 480), "png")).containsExactly(640, 480);
        assertThat(ImageSniff.size(jpeg(300, 200), "jpeg")).containsExactly(300, 200);
        assertThat(ImageSniff.size(vp8(123, 45), "webp")).containsExactly(123, 45);
        assertThat(ImageSniff.size(vp8l(100, 80, 25), "webp")).containsExactly(100, 80); // 25바이트도 읽어요
        assertThat(ImageSniff.size(vp8l(100, 80, 29), "webp")).containsExactly(100, 80);
        assertThat(ImageSniff.size(vp8x(4096, 17, 0), "webp")).containsExactly(4096, 17);
    }

    @Test
    void 잘리거나_이상하면_null() {
        byte[] png = png(10, 10);
        assertThat(ImageSniff.size(Arrays.copyOf(png, 20), "png")).isNull();
        assertThat(ImageSniff.size(png(0x80000000, 10), "png")).isNull(); // 음수
        assertThat(ImageSniff.size(png(10, 0), "png")).isNull();

        byte[] jpeg = jpeg(10, 10);
        assertThat(ImageSniff.size(Arrays.copyOf(jpeg, 12), "jpeg")).isNull();
        byte[] shortFrame = jpeg.clone();
        shortFrame[11] = 6; // SOF 길이 6 (7 미만)
        assertThat(ImageSniff.size(shortFrame, "jpeg")).isNull();
        byte[] tiny = jpeg.clone();
        tiny[5] = 2; // 앞 조각 길이 2: 다음 표시를 바로 읽어요 (오류 없이)
        assertThat(ImageSniff.size(tiny, "jpeg")).isNull();
        byte[] zeroMarker = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0, 4, 0, 0};
        assertThat(ImageSniff.size(zeroMarker, "jpeg")).isNull(); // FF 00
        byte[] segmentTwo = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC0, 0, 2, 0, 0, 0, 0, 0};
        assertThat(ImageSniff.size(segmentTwo, "jpeg")).isNull(); // SOF 길이 2

        assertThat(ImageSniff.size(Arrays.copyOf(vp8(10, 10), 29), "webp")).isNull();
        assertThat(ImageSniff.size(Arrays.copyOf(vp8x(10, 10, 0), 29), "webp")).isNull();
        assertThat(ImageSniff.size(Arrays.copyOf(vp8l(10, 10, 25), 24), "webp")).isNull();
        assertThat(ImageSniff.size(null, "png")).isNull();
        assertThat(ImageSniff.size(png, null)).isNull();
        assertThat(ImageSniff.size(png, "gif")).isNull();
    }

    @Test
    void 움직이는_WEBP는_따로_알아봐요() {
        assertThat(ImageSniff.isAnimatedWebp(vp8x(10, 10, 0x02))).isTrue();
        assertThat(ImageSniff.isAnimatedWebp(vp8x(10, 10, 0x10))).isFalse();
        assertThat(ImageSniff.isAnimatedWebp(vp8(10, 10))).isFalse();
        assertThat(ImageSniff.isAnimatedWebp(png(1, 1))).isFalse();
        assertThat(ImageSniff.isAnimatedWebp(null)).isFalse();
        // 크기는 읽혀요: 마켓은 움직이는 WEBP 도 그대로 받아요
        assertThat(ImageSniff.size(vp8x(10, 10, 0x02), "webp")).containsExactly(10, 10);
    }
}

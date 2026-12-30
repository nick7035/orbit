package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

/** JPG 사진 정보(EXIF)에서 찍은 시각 읽기 */
class ExifDateTest {

    /** 찍은 시각(DateTimeOriginal)만 들어 있는 아주 작은 JPG 앞부분 (빅엔디안 MM) */
    static byte[] jpegWithDate(String date) {
        ByteArrayOutputStream tiff = new ByteArrayOutputStream();
        // TIFF 머리: MM, 42, IFD0 위치 8
        write(tiff, 'M', 'M', 0, 42, 0, 0, 0, 8);
        // IFD0: 1개 (ExifIFD 포인터 → 26), 다음 IFD 없음
        write(tiff, 0, 1, 0x87, 0x69, 0, 4, 0, 0, 0, 1, 0, 0, 0, 26, 0, 0, 0, 0);
        // Exif IFD (26): 1개 (DateTimeOriginal, ASCII 20글자 → 44), 다음 없음
        write(tiff, 0, 1, 0x90, 0x03, 0, 2, 0, 0, 0, 20, 0, 0, 0, 44, 0, 0, 0, 0);
        tiff.writeBytes(date.getBytes(StandardCharsets.US_ASCII));
        tiff.write(0);
        byte[] t = tiff.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int len = 2 + 6 + t.length;
        write(out, 0xFF, 0xD8, 0xFF, 0xE1, len >> 8, len & 0xff, 'E', 'x', 'i', 'f', 0, 0);
        out.writeBytes(t);
        write(out, 0xFF, 0xDA, 0, 2, 0xFF, 0xD9);
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, int... bytes) {
        for (int b : bytes) {
            out.write(b);
        }
    }

    @Test
    void 찍은_시각을_읽는다() {
        assertThat(ExifDate.read(jpegWithDate("2026:12:20 14:30:05")))
                .contains(LocalDateTime.of(2026, 12, 20, 14, 30, 5));
    }

    @Test
    void 시계가_안_맞춰진_사진과_이상한_값은_버린다() {
        assertThat(ExifDate.read(jpegWithDate("0000:00:00 00:00:00"))).isEmpty();
        assertThat(ExifDate.read(jpegWithDate("1970:01:01 00:00:00"))).isEmpty();
        assertThat(ExifDate.read(jpegWithDate("abcd:ef:gh ij:kl:mn"))).isEmpty();
    }

    @Test
    void 마커_앞에_채운_FF_는_건너뛴다() {
        byte[] full = jpegWithDate("2026:12:20 14:30:05");
        byte[] padded = new byte[full.length + 3];
        System.arraycopy(full, 0, padded, 0, 2);
        padded[2] = padded[3] = padded[4] = (byte) 0xFF;
        System.arraycopy(full, 2, padded, 5, full.length - 2);

        assertThat(ExifDate.read(padded)).contains(LocalDateTime.of(2026, 12, 20, 14, 30, 5));
    }

    @Test
    void 촬영_시각_쪽이_깨졌으면_DateTime_을_쓴다() {
        ByteArrayOutputStream tiff = new ByteArrayOutputStream();
        write(tiff, 'M', 'M', 0, 42, 0, 0, 0, 8);
        // IFD0: 2개 — DateTime(→ 38), ExifIFD 포인터(파일 밖을 가리켜요)
        write(tiff, 0, 2,
                0x01, 0x32, 0, 2, 0, 0, 0, 20, 0, 0, 0, 38,
                0x87, 0x69, 0, 4, 0, 0, 0, 1, 0xFF, 0xFF, 0xFF, 0xF0,
                0, 0, 0, 0);
        tiff.writeBytes("2026:12:21 08:00:00".getBytes(StandardCharsets.US_ASCII));
        tiff.write(0);
        byte[] t = tiff.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int len = 2 + 6 + t.length;
        write(out, 0xFF, 0xD8, 0xFF, 0xE1, len >> 8, len & 0xff, 'E', 'x', 'i', 'f', 0, 0);
        out.writeBytes(t);
        write(out, 0xFF, 0xDA, 0, 2, 0xFF, 0xD9);

        assertThat(ExifDate.read(out.toByteArray())).contains(LocalDateTime.of(2026, 12, 21, 8, 0));
    }

    @Test
    void 사진_정보가_없거나_잘린_파일은_빈_값() {
        assertThat(ExifDate.read(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xDA, 0, 2})).isEmpty();
        assertThat(ExifDate.read(new byte[] {1, 2, 3})).isEmpty();
        byte[] full = jpegWithDate("2026:12:20 14:30:05");
        assertThat(ExifDate.read(java.util.Arrays.copyOf(full, 30))).isEmpty();
    }
}

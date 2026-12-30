package com.orbit.trip;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * JPG 사진 정보(EXIF)에서 찍은 시각(DateTimeOriginal, 없으면 DateTime)만 꺼내요.
 * 라이브러리 없이 필요한 부분만 읽어요. 형식이 이상하면 조용히 비어 있는 값을 돌려줘요 (그러면 올린 날로 넣어요).
 * 사진 앞부분(최대 {@link #HEAD_BYTES})만 넘겨 주면 돼요.
 */
final class ExifDate {

    static final int HEAD_BYTES = 128 * 1024;
    private static final int TAG_DATETIME = 0x0132;
    private static final int TAG_EXIF_IFD = 0x8769;
    private static final int TAG_DATETIME_ORIGINAL = 0x9003;
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss");

    private ExifDate() {
    }

    static Optional<LocalDateTime> read(byte[] b) {
        try {
            return Optional.ofNullable(parse(b));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static LocalDateTime parse(byte[] b) {
        if (b.length < 4 || u8(b, 0) != 0xFF || u8(b, 1) != 0xD8) {
            return null;
        }
        int p = 2;
        while (p + 4 <= b.length) {
            if (u8(b, p) != 0xFF) {
                return null;
            }
            if (u8(b, p + 1) == 0xFF) {
                p++; // 마커 앞에 채워 넣은 0xFF
                continue;
            }
            int marker = u8(b, p + 1);
            if (marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7) || marker == 0x01) {
                p += 2;
                continue;
            }
            if (marker == 0xDA || marker == 0xD9) {
                return null; // 사진 내용이 시작됐는데 EXIF 가 없었어요
            }
            int len = (u8(b, p + 2) << 8) | u8(b, p + 3);
            int seg = p + 4;
            if (marker == 0xE1 && seg + 6 <= b.length && b[seg] == 'E' && b[seg + 1] == 'x' && b[seg + 2] == 'i'
                    && b[seg + 3] == 'f' && b[seg + 4] == 0 && b[seg + 5] == 0) {
                return tiff(b, seg + 6, Math.min(b.length, p + 2 + len));
            }
            p += 2 + len;
        }
        return null;
    }

    private static LocalDateTime tiff(byte[] b, int base, int end) {
        boolean little;
        if (b[base] == 'I' && b[base + 1] == 'I') {
            little = true;
        } else if (b[base] == 'M' && b[base + 1] == 'M') {
            little = false;
        } else {
            return null;
        }
        if (u16(b, base + 2, little) != 42) {
            return null;
        }
        // 파일에 적힌 위치는 4바이트라 int 를 넘을 수 있어서 long 으로 계산하고 범위를 확인해요
        long ifd0 = base + u32(b, base + 4, little);
        String fallback = null;
        Long exifIfd = null;
        if (ifd0 + 2 > end) {
            return null;
        }
        int n = u16(b, (int) ifd0, little);
        for (int i = 0; i < n; i++) {
            if (ifd0 + 2 + (i + 1) * 12L > end) {
                break;
            }
            int e = (int) ifd0 + 2 + i * 12;
            int tag = u16(b, e, little);
            if (tag == TAG_DATETIME) {
                fallback = ascii(b, base, e, little, end);
            } else if (tag == TAG_EXIF_IFD) {
                exifIfd = base + u32(b, e + 8, little);
            }
        }
        if (exifIfd != null && exifIfd + 2 <= end) {
            int m = u16(b, exifIfd.intValue(), little);
            for (int i = 0; i < m; i++) {
                if (exifIfd + 2 + (i + 1) * 12L > end) {
                    break;
                }
                int e = exifIfd.intValue() + 2 + i * 12;
                if (u16(b, e, little) == TAG_DATETIME_ORIGINAL) {
                    LocalDateTime t = toTime(ascii(b, base, e, little, end));
                    if (t != null) {
                        return t;
                    }
                }
            }
        }
        return toTime(fallback);
    }

    /** ASCII 값 (20바이트라 항상 다른 곳을 가리켜요) */
    private static String ascii(byte[] b, int base, int entry, boolean little, int end) {
        int type = u16(b, entry + 2, little);
        long count = u32(b, entry + 4, little);
        if (type != 2 || count < 19 || count > 64) {
            return null;
        }
        long off = base + u32(b, entry + 8, little);
        if (off + 19 > end) {
            return null;
        }
        return new String(b, (int) off, 19, java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static LocalDateTime toTime(String s) {
        if (s == null) {
            return null;
        }
        try {
            LocalDateTime t = LocalDateTime.parse(s, FORMAT);
            // 카메라 시계가 안 맞춰진 사진(0000·1970 등)은 버려요
            return t.getYear() < 1990 ? null : t;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static int u8(byte[] b, int i) {
        return b[i] & 0xff;
    }

    private static int u16(byte[] b, int i, boolean little) {
        return little ? u8(b, i) | (u8(b, i + 1) << 8) : (u8(b, i) << 8) | u8(b, i + 1);
    }

    private static long u32(byte[] b, int i, boolean little) {
        return little
                ? (u8(b, i) | (u8(b, i + 1) << 8) | (u8(b, i + 2) << 16) | ((long) u8(b, i + 3) << 24))
                : (((long) u8(b, i) << 24) | (u8(b, i + 1) << 16) | (u8(b, i + 2) << 8) | u8(b, i + 3));
    }
}

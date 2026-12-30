package com.orbit.common;

/**
 * 사진 파일을 앞부분(매직 넘버)으로 알아보고, 가로·세로를 읽어요. 파일 이름이나 보낸 형식은 믿지 않아요.
 * 마켓 사진과 프로필 사진이 같이 써요.
 */
public final class ImageSniff {

    public static final String PNG = "png";
    public static final String JPEG = "jpeg";
    public static final String WEBP = "webp";
    public static final String GIF = "gif";

    private ImageSniff() {
    }

    /** 앞부분(16바이트 이상이면 좋아요)으로 종류를 알아봐요. 모르면 null */
    public static String detect(byte[] h) {
        if (h == null) {
            return null;
        }
        if (h.length >= 8 && (h[0] & 0xff) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G'
                && h[4] == 0x0D && h[5] == 0x0A && h[6] == 0x1A && h[7] == 0x0A) {
            return PNG;
        }
        if (h.length >= 3 && (h[0] & 0xff) == 0xFF && (h[1] & 0xff) == 0xD8 && (h[2] & 0xff) == 0xFF) {
            return JPEG;
        }
        // GIF87a · GIF89a 만 (예전엔 GIF8 까지만 봤어요, 검수 L-3)
        if (h.length >= 6 && h[0] == 'G' && h[1] == 'I' && h[2] == 'F' && h[3] == '8'
                && (h[4] == '7' || h[4] == '9') && h[5] == 'a') {
            return GIF;
        }
        if (h.length >= 16 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P' && h[12] == 'V' && h[13] == 'P'
                && h[14] == '8' && (h[15] == ' ' || h[15] == 'L' || h[15] == 'X')) {
            return WEBP;
        }
        return null;
    }

    public static String mime(String kind) {
        return kind == null ? null : "image/" + kind;
    }

    /** 가로·세로(픽셀) {가로, 세로}. PNG·JPEG·WEBP 만 읽고, 못 읽거나 이상하면 null */
    public static int[] size(byte[] b, String kind) {
        if (b == null || kind == null) {
            return null;
        }
        try {
            int[] size = switch (kind) {
                case PNG -> png(b);
                case JPEG -> jpeg(b);
                case WEBP -> webp(b);
                default -> null;
            };
            return size != null && size[0] > 0 && size[1] > 0 ? size : null;
        } catch (ArrayIndexOutOfBoundsException e) {
            return null; // 잘린 파일
        }
    }

    /** 움직이는 WEBP 인지 (VP8X 머리의 애니메이션 표시). 프로필 사진은 움직이는 사진을 받지 않아요 */
    public static boolean isAnimatedWebp(byte[] b) {
        return b != null && b.length >= 21 && WEBP.equals(detect(b)) && b[15] == 'X' && (b[20] & 0x02) != 0;
    }

    private static int[] png(byte[] b) {
        // 8바이트 머리 다음이 IHDR 조각이에요
        if (b.length < 24 || b[12] != 'I' || b[13] != 'H' || b[14] != 'D' || b[15] != 'R') {
            return null;
        }
        return new int[] {be32(b, 16), be32(b, 20)};
    }

    private static int[] jpeg(byte[] b) {
        int pos = 2;
        while (pos + 4 <= b.length) {
            if ((b[pos] & 0xff) != 0xFF) {
                return null;
            }
            int marker = b[pos + 1] & 0xff;
            if (marker == 0x00) { // 본문 안의 채움이지 표시가 아니에요
                return null;
            }
            if (marker == 0xFF) { // 채움 바이트
                pos++;
                continue;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) { // 길이가 없는 표시
                pos += 2;
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) { // 끝·본문 시작: 크기 표시가 없었어요
                return null;
            }
            int length = be16(b, pos + 2);
            if (length < 2) {
                return null;
            }
            boolean frame = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (frame) {
                // 길이(2) + 정밀도(1) + 세로(2) + 가로(2) + 구성 수(1) 이상이어야 해요
                return length < 7 ? null : new int[] {be16(b, pos + 7), be16(b, pos + 5)};
            }
            pos += 2 + length;
        }
        return null;
    }

    private static int[] webp(byte[] b) {
        if (b.length < 25) {
            return null;
        }
        return switch (b[15]) {
            case ' ' -> b.length >= 30 && (b[23] & 0xff) == 0x9D && (b[24] & 0xff) == 0x01 && (b[25] & 0xff) == 0x2A
                    ? new int[] {le16(b, 26) & 0x3fff, le16(b, 28) & 0x3fff} : null;
            case 'L' -> {
                if ((b[20] & 0xff) != 0x2F) {
                    yield null;
                }
                int bits = (b[21] & 0xff) | (b[22] & 0xff) << 8 | (b[23] & 0xff) << 16 | (b[24] & 0xff) << 24;
                yield new int[] {(bits & 0x3fff) + 1, ((bits >>> 14) & 0x3fff) + 1};
            }
            case 'X' -> b.length >= 30 ? new int[] {le24(b, 24) + 1, le24(b, 27) + 1} : null;
            default -> null;
        };
    }

    private static int be16(byte[] b, int at) {
        return (b[at] & 0xff) << 8 | (b[at + 1] & 0xff);
    }

    private static int be32(byte[] b, int at) {
        return (b[at] & 0xff) << 24 | (b[at + 1] & 0xff) << 16 | (b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff);
    }

    private static int le16(byte[] b, int at) {
        return (b[at] & 0xff) | (b[at + 1] & 0xff) << 8;
    }

    private static int le24(byte[] b, int at) {
        return (b[at] & 0xff) | (b[at + 1] & 0xff) << 8 | (b[at + 2] & 0xff) << 16;
    }
}

package com.orbit.common;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 사진 안의 부가 정보(찍은 위치 GPS·기기·날짜 같은 EXIF, XMP, 글 조각)를 지워요 (검수 L-3).
 * 그림 자체는 다시 압축하지 않고 부가 정보 조각만 빼서, 화질이 그대로예요.
 *
 * <ul>
 *   <li>JPEG: APP1(EXIF·XMP) · APP13(IPTC) 조각을 빼요. ICC 색 정보(APP2)는 남겨요</li>
 *   <li>PNG: eXIf · tEXt · zTXt · iTXt 조각을 빼요</li>
 *   <li>WEBP: EXIF · XMP 조각을 빼고 머리의 표시도 지워요</li>
 * </ul>
 */
public final class ImageMetadata {

    private ImageMetadata() {
    }

    /** 움직이는 PNG(APNG) 인지. 그림 조각(IDAT)보다 앞에 acTL 조각이 있어요 */
    public static boolean isAnimatedPng(byte[] b) {
        if (!ImageSniff.PNG.equals(ImageSniff.detect(b))) {
            return false;
        }
        long pos = 8;
        while (pos + 8 <= b.length) {
            int at = (int) pos;
            long length = be32(b, at) & 0xffffffffL;
            String type = new String(b, at + 4, 4, StandardCharsets.ISO_8859_1);
            if (type.equals("acTL")) {
                return true;
            }
            if (type.equals("IDAT") || type.equals("IEND")) {
                return false;
            }
            pos += 12 + length;
        }
        return false;
    }

    /** 부가 정보를 뺀 사진. 모양이 이상해서 못 읽으면 null */
    public static byte[] strip(byte[] b, String kind) {
        if (b == null || kind == null) {
            return null;
        }
        try {
            return switch (kind) {
                case ImageSniff.JPEG -> jpeg(b);
                case ImageSniff.PNG -> png(b);
                case ImageSniff.WEBP -> webp(b);
                default -> null;
            };
        } catch (ArrayIndexOutOfBoundsException | IllegalArgumentException e) {
            return null; // 잘린 파일
        }
    }

    private static byte[] jpeg(byte[] b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        out.write(b, 0, 2); // SOI
        int pos = 2;
        while (pos + 4 <= b.length) {
            if ((b[pos] & 0xff) != 0xFF) {
                return null;
            }
            int marker = b[pos + 1] & 0xff;
            if (marker == 0xFF) { // 채움 바이트
                pos++;
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) {
                // 끝 또는 그림 본문 시작: 여기부터는 그대로 붙여요
                out.write(b, pos, b.length - pos);
                return out.toByteArray();
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                out.write(b, pos, 2);
                pos += 2;
                continue;
            }
            int length = be16(b, pos + 2);
            if (length < 2 || pos + 2 + length > b.length) {
                return null;
            }
            boolean meta = marker == 0xE1 || marker == 0xED; // APP1(EXIF·XMP) · APP13(IPTC)
            if (!meta) {
                out.write(b, pos, 2 + length);
            }
            pos += 2 + length;
        }
        return null;
    }

    private static byte[] png(byte[] b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        out.write(b, 0, 8);
        int pos = 8;
        while (pos + 12 <= b.length) {
            long length = be32(b, pos) & 0xffffffffL;
            long end = pos + 12 + length;
            if (end > b.length) {
                return null;
            }
            String type = new String(b, pos + 4, 4, StandardCharsets.ISO_8859_1);
            boolean meta = type.equals("eXIf") || type.equals("tEXt") || type.equals("zTXt") || type.equals("iTXt");
            if (!meta) {
                out.write(b, pos, (int) (end - pos));
            }
            pos = (int) end;
            if (type.equals("IEND")) {
                return out.toByteArray();
            }
        }
        return null;
    }

    private static byte[] webp(byte[] b) {
        if (b.length < 12 || b[15] != 'X') {
            return b.clone(); // 단순 WEBP(VP8·VP8L)에는 부가 정보 조각이 없어요
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        out.write(b, 0, 12); // RIFF 크기는 마지막에 고쳐요
        int pos = 12;
        while (pos + 8 <= b.length) {
            String type = new String(b, pos, 4, StandardCharsets.ISO_8859_1);
            long size = le32(b, pos + 4) & 0xffffffffL;
            long end = pos + 8 + size + (size & 1); // 홀수면 1바이트 채움
            if (end > b.length) {
                end = b.length; // 마지막 조각의 채움이 빠진 파일도 있어요
                if (pos + 8 + size > b.length) {
                    return null;
                }
            }
            if (!type.equals("EXIF") && !type.equals("XMP ")) {
                out.write(b, pos, (int) (end - pos));
            }
            pos = (int) end;
        }
        byte[] r = out.toByteArray();
        if (r.length >= 21) {
            r[20] &= (byte) ~0x0C; // VP8X 표시에서 EXIF(0x08)·XMP(0x04) 끄기
        }
        int riff = r.length - 8;
        r[4] = (byte) riff;
        r[5] = (byte) (riff >>> 8);
        r[6] = (byte) (riff >>> 16);
        r[7] = (byte) (riff >>> 24);
        return r;
    }

    private static int be16(byte[] b, int at) {
        return (b[at] & 0xff) << 8 | (b[at + 1] & 0xff);
    }

    private static int be32(byte[] b, int at) {
        return (b[at] & 0xff) << 24 | (b[at + 1] & 0xff) << 16 | (b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff);
    }

    private static int le32(byte[] b, int at) {
        return (b[at] & 0xff) | (b[at + 1] & 0xff) << 8 | (b[at + 2] & 0xff) << 16 | (b[at + 3] & 0xff) << 24;
    }
}

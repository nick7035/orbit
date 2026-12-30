package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

class ImageMetadataTest {

    private static final byte[] GPS = "Exif\0\0GPS-37.5665,126.9780".getBytes(StandardCharsets.ISO_8859_1);

    private static byte[] image(String format) throws Exception {
        BufferedImage img = new BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB);
        var out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(img, format, out)).isTrue();
        return out.toByteArray();
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        return new String(haystack, StandardCharsets.ISO_8859_1).contains(new String(needle, StandardCharsets.ISO_8859_1));
    }

    private static byte[] concat(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }

    private static byte[] slice(byte[] b, int from, int to) {
        byte[] r = new byte[to - from];
        System.arraycopy(b, from, r, 0, r.length);
        return r;
    }

    private static byte[] pngChunk(String type, byte[] data) {
        ByteBuffer buf = ByteBuffer.allocate(12 + data.length);
        buf.putInt(data.length);
        byte[] t = type.getBytes(StandardCharsets.ISO_8859_1);
        buf.put(t).put(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        buf.putInt((int) crc.getValue());
        return buf.array();
    }

    @Test
    void JPEG_의_EXIF_를_빼도_그림은_그대로예요() throws Exception {
        byte[] jpeg = image("jpg");
        byte[] app1 = concat(new byte[] {(byte) 0xFF, (byte) 0xE1, 0, (byte) (GPS.length + 2)}, GPS);
        byte[] withExif = concat(slice(jpeg, 0, 2), app1, slice(jpeg, 2, jpeg.length));
        assertThat(contains(withExif, GPS)).isTrue();

        byte[] clean = ImageMetadata.strip(withExif, ImageSniff.JPEG);

        assertThat(clean).isEqualTo(jpeg);
        assertThat(ImageIO.read(new ByteArrayInputStream(clean)).getWidth()).isEqualTo(8);
    }

    @Test
    void PNG_의_글_조각을_빼요() throws Exception {
        byte[] png = image("png");
        // IHDR(8 + 25) 바로 뒤에 넣어요
        byte[] withText = concat(slice(png, 0, 33), pngChunk("tEXt", GPS), pngChunk("eXIf", GPS), slice(png, 33, png.length));

        byte[] clean = ImageMetadata.strip(withText, ImageSniff.PNG);

        assertThat(contains(clean, GPS)).isFalse();
        assertThat(clean).isEqualTo(png);
        assertThat(ImageIO.read(new ByteArrayInputStream(clean)).getHeight()).isEqualTo(6);
    }

    @Test
    void 움직이는_PNG_를_알아봐요() throws Exception {
        byte[] png = image("png");
        byte[] apng = concat(slice(png, 0, 33), pngChunk("acTL", new byte[8]), slice(png, 33, png.length));

        assertThat(ImageMetadata.isAnimatedPng(apng)).isTrue();
        assertThat(ImageMetadata.isAnimatedPng(png)).isFalse();
        assertThat(ImageMetadata.isAnimatedPng(image("jpg"))).isFalse();
    }

    @Test
    void WEBP_의_EXIF_조각을_빼고_머리를_고쳐요() {
        byte[] vp8x = new byte[18];
        System.arraycopy("VP8X".getBytes(StandardCharsets.US_ASCII), 0, vp8x, 0, 4);
        vp8x[4] = 10;
        vp8x[8] = 0x08; // EXIF 있음 표시
        byte[] exif = concat("EXIF".getBytes(StandardCharsets.US_ASCII), new byte[] {(byte) GPS.length, 0, 0, 0}, GPS,
                GPS.length % 2 == 1 ? new byte[1] : new byte[0]);
        byte[] body = concat("WEBP".getBytes(StandardCharsets.US_ASCII), vp8x, exif);
        byte[] webp = concat("RIFF".getBytes(StandardCharsets.US_ASCII),
                new byte[] {(byte) body.length, (byte) (body.length >> 8), 0, 0}, body);
        assertThat(ImageSniff.detect(webp)).isEqualTo(ImageSniff.WEBP);

        byte[] clean = ImageMetadata.strip(webp, ImageSniff.WEBP);

        assertThat(contains(clean, GPS)).isFalse();
        assertThat(clean).hasSize(30);
        assertThat(clean[4]).isEqualTo((byte) 22); // RIFF 크기 = 전체 - 8
        assertThat(clean[20] & 0x08).isZero();
    }

    @Test
    void 잘린_사진은_null() throws Exception {
        byte[] png = image("png");
        assertThat(ImageMetadata.strip(slice(png, 0, 20), ImageSniff.PNG)).isNull();
        byte[] jpeg = image("jpg");
        assertThat(ImageMetadata.strip(slice(jpeg, 0, 10), ImageSniff.JPEG)).isNull();
    }

    @Test
    void GIF_는_GIF87a_GIF89a_만() {
        assertThat(ImageSniff.detect("GIF89a....".getBytes(StandardCharsets.US_ASCII))).isEqualTo(ImageSniff.GIF);
        assertThat(ImageSniff.detect("GIF87a....".getBytes(StandardCharsets.US_ASCII))).isEqualTo(ImageSniff.GIF);
        assertThat(ImageSniff.detect("GIF8zz....".getBytes(StandardCharsets.US_ASCII))).isNull();
    }
}

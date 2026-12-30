package com.orbit.market.message;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** 대화방 사진·영상: 파일 종류 확인과 보기 주소 서명 */
class MessageFilesTest {

    private static byte[] bytes(int... b) {
        byte[] out = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            out[i] = (byte) b[i];
        }
        return out;
    }

    private static byte[] ftyp(String brand) {
        byte[] out = new byte[16];
        System.arraycopy("ftyp".getBytes(StandardCharsets.US_ASCII), 0, out, 4, 4);
        System.arraycopy(brand.getBytes(StandardCharsets.US_ASCII), 0, out, 8, 4);
        return out;
    }

    @Test
    void 사진과_영상_종류를_파일_앞부분으로_알아봐요() {
        assertThat(MessageService.sniff(bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A))).isEqualTo("image/png");
        assertThat(MessageService.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0))).isEqualTo("image/jpeg");
        assertThat(MessageService.sniff(bytes('G', 'I', 'F', '8', '9', 'a'))).isEqualTo("image/gif");
        assertThat(MessageService.sniff(ftyp("isom"))).isEqualTo("video/mp4");
        assertThat(MessageService.sniff(ftyp("qt  "))).isEqualTo("video/quicktime");
        assertThat(MessageService.sniff(bytes(0x1A, 0x45, 0xDF, 0xA3))).isEqualTo("video/webm");
    }

    @Test
    void 사진_영상이_아니면_받지_않아요() {
        assertThat(MessageService.sniff("<svg onload=alert(1)>".getBytes(StandardCharsets.UTF_8))).isNull();
        assertThat(MessageService.sniff(bytes('P', 'K', 3, 4))).isNull();
        assertThat(MessageService.sniff(new byte[0])).isNull();
    }

    @Test
    void 서명한_주소는_그_메시지에만_맞아요() {
        MessageFileSigner signer = new MessageFileSigner("test-secret", 600);
        String token = signer.sign(42);
        assertThat(signer.verify(token)).isEqualTo(new MessageFileSigner.Link(42, null));
        assertThat(signer.verify(token + "x")).isNull();
        assertThat(signer.verify(null)).isNull();
        assertThat(new MessageFileSigner("other-secret", 600).verify(token)).isNull();
    }

    @Test
    void 받은_사람을_넣은_주소는_그_사람이_적혀_있어요() {
        MessageFileSigner signer = new MessageFileSigner("test-secret", 600);
        assertThat(signer.verify(signer.sign(42, 9))).isEqualTo(new MessageFileSigner.Link(42, 9L));
    }

    @Test
    void 기한이_지난_주소는_안_열려요() {
        MessageFileSigner signer = new MessageFileSigner("test-secret", -1);
        assertThat(signer.verify(signer.sign(7, 3))).isNull();
    }
}

package com.orbit.dm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import com.orbit.market.message.MessageFileSigner;

class DmFileSignerTest {

    private static final String SECRET = "test-link-secret-0123456789";

    private final DmFileSigner signer = new DmFileSigner(SECRET, 21600);

    @Test
    void 서명한_사람과_메시지가_그대로_나와요() {
        assertThat(signer.verify(signer.sign(5, 7))).isEqualTo(new DmFileSigner.Link(5, 7));
        assertThat(signer.verify(signer.sign(5, 8))).isEqualTo(new DmFileSigner.Link(5, 8));
        assertThat(signer.verify(signer.sign(6, 7))).isEqualTo(new DmFileSigner.Link(6, 7));
    }

    @Test
    void 지난_주소는_거절() {
        assertThat(signer.verify(new DmFileSigner(SECRET, -10).sign(5, 7))).isNull();
    }

    @Test
    void 내용이나_서명을_고치면_거절() {
        String token = signer.sign(5, 7);
        String[] mine = token.split("\\.");
        String[] other = signer.sign(5, 8).split("\\.");
        assertThat(signer.verify(other[0] + "." + mine[1])).isNull(); // 받는 사람 바꿔 끼우기
        assertThat(signer.verify(mine[0] + "." + other[1])).isNull();
        assertThat(signer.verify(mine[0])).isNull();
        assertThat(signer.verify("!!!.???")).isNull();
        assertThat(signer.verify(null)).isNull();
        assertThat(signer.verify(new DmFileSigner("another-secret-0123456789", 21600).sign(5, 7))).isNull();
    }

    @Test
    void 다른_종류의_서명은_거절() {
        MessageFileSigner market = new MessageFileSigner(SECRET, 21600);
        assertThat(signer.verify(market.sign(5, 7))).isNull();
        assertThat(signer.verify(market.sign(5))).isNull();
    }

    @Test
    void 회원_id_가_0_이하면_거절() throws Exception {
        assertThatThrownBy(() -> signer.sign(5, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> signer.sign(5, -1)).isInstanceOf(IllegalArgumentException.class);
        // 서명 자체는 맞아도 받는 사람이 없으면 안 돼요
        assertThat(signer.verify(forge("dmfile.5.0."))).isNull();
        assertThat(signer.verify(forge("dmfile.5.-1."))).isNull();
        assertThat(signer.verify(forge("dmfile.5.7."))).isEqualTo(new DmFileSigner.Link(5, 7));
    }

    private static String forge(String head) throws Exception {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String p = b64.encodeToString((head + (Instant.now().getEpochSecond() + 60)).getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return p + "." + b64.encodeToString(mac.doFinal(p.getBytes(StandardCharsets.UTF_8)));
    }
}

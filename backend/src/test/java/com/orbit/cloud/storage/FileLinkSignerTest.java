package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.orbit.common.ApiException;

/** 다운로드·미리보기 링크 서명 */
class FileLinkSignerTest {

    FileLinkSigner signer = new FileLinkSigner("test-secret", 600);

    @Test
    void 내려받기_미리보기_PDF미리보기를_구분한다() {
        var download = signer.verify(signer.sign(1, 2, 3, false));
        var inline = signer.verify(signer.sign(1, 2, 3, true));
        var converted = signer.verify(signer.signConverted(1, 2, 3));

        assertThat(download.inline()).isFalse();
        assertThat(download.converted()).isFalse();
        assertThat(inline.inline()).isTrue();
        assertThat(inline.converted()).isFalse();
        assertThat(converted.inline()).isTrue();
        assertThat(converted.converted()).isTrue();
        assertThat(converted.fileId()).isEqualTo(1);
        assertThat(converted.versionId()).isEqualTo(2);
        assertThat(converted.userId()).isEqualTo(3);
    }

    /** 같은 키로 아무 내용이나 서명해요 */
    private static String signed(String payload) throws Exception {
        var b64 = Base64.getUrlEncoder().withoutPadding();
        return seal(b64.encodeToString(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static String seal(String p) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return p + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(p.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void 서명이_맞아도_모양이_다르면_403() throws Exception {
        assertThat(signer.verify(signed("1.2.3.0.9999999999")).fileId()).isEqualTo(1); // 서명 방식 확인
        for (String token : new String[] {signed("1.2.3.0"), signed("1.2.3.0.9999999999.1"), signed("a.2.3.0.9999999999"),
                signed("1.2.3.3.9999999999"), signed("1.2.3.0.x"), signed("meeting:1"), signed(""), seal("%%%")}) {
            assertThatThrownBy(() -> signer.verify(token)).as(token)
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        }
    }

    @Test
    void 다른_키로_서명한_링크는_막는다() {
        String token = new FileLinkSigner("other-secret", 600).signConverted(1, 2, 3);

        assertThatThrownBy(() -> signer.verify(token)).isInstanceOf(ApiException.class);
    }
}

package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.orbit.common.ApiException;

class FolderLinkSignerTest {

    private final FileLinkSigner signer = new FileLinkSigner("test-secret", 600);

    @Test
    void 폴더와_파일_주소는_서로_바꿔_쓸_수_없어요() {
        String folder = signer.signFolder(17, 23);
        var claims = signer.verifyFolder(folder);
        assertThat(claims.folderId()).isEqualTo(17);
        assertThat(claims.userId()).isEqualTo(23);
        assertThatThrownBy(() -> signer.verify(folder)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        forbidden(signer.sign(17, 1, 23, false));
    }

    @Test
    void 고치거나_지난_주소는_막아요() {
        String token = signer.signFolder(17, 23);
        forbidden("A" + token.substring(1));
        forbidden(new FileLinkSigner("test-secret", -10).signFolder(17, 23));
    }

    private void forbidden(String token) {
        assertThatThrownBy(() -> signer.verifyFolder(token)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}

package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

/** 새 파일은 S3, 아직 안 옮긴 예전 파일은 예전 저장소에서 */
class S3StorageServiceTest {

    S3BlobStore s3;
    StorageService previous;
    S3StorageService storage;

    @BeforeEach
    void setUp() {
        s3 = mock(S3BlobStore.class);
        previous = mock(StorageService.class);
        storage = new S3StorageService(s3, previous);
    }

    @Test
    void 새_파일은_S3에_저장한다() throws Exception {
        when(s3.save(anyString(), any())).thenReturn(3L);

        var saved = storage.save(new ByteArrayInputStream("abc".getBytes()));

        assertThat(saved.sizeBytes()).isEqualTo(3);
        assertThat(saved.key()).matches("\\d{4}/\\d{2}/[0-9a-f-]{36}");
        verify(previous, never()).save(any());
    }

    @Test
    void S3에_있으면_S3에서_읽는다() {
        var file = new ByteArrayResource(new byte[] {1});
        when(s3.open("k")).thenReturn(Optional.of(file));

        assertThat(storage.load("k")).isSameAs(file);
        verify(previous, never()).load(anyString());
    }

    @Test
    void S3에_아직_없는_예전_파일은_예전_저장소에서_읽는다() {
        var file = new ByteArrayResource(new byte[] {2});
        when(s3.open("k")).thenReturn(Optional.empty());
        when(previous.load("k")).thenReturn(file);

        assertThat(storage.load("k")).isSameAs(file);
    }

    @Test
    void 지울_때는_예전_저장소의_사본까지_지운다() {
        storage.delete("k");

        verify(s3).delete("k");
        verify(previous).delete("k");
    }
}

package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

/** 공용 DB 에 표가 있으면 DB, 없으면 이 PC 폴더 */
class SharedStorageServiceTest {

    DbBlobStore db;
    LocalStorageService local;
    SharedStorageService storage;

    @BeforeEach
    void setUp() {
        db = mock(DbBlobStore.class);
        local = mock(LocalStorageService.class);
        storage = new SharedStorageService(db, local);
    }

    @Test
    void 표가_있으면_DB에_저장한다() throws Exception {
        when(db.ready()).thenReturn(true);
        when(db.save(anyString(), any())).thenReturn(3L);

        var saved = storage.save(new ByteArrayInputStream("abc".getBytes()));

        assertThat(saved.sizeBytes()).isEqualTo(3);
        assertThat(saved.key()).matches("\\d{4}/\\d{2}/[0-9a-f-]{36}");
        verify(local, never()).save(any());
    }

    @Test
    void 표가_없으면_예전처럼_PC_폴더에_저장한다() throws Exception {
        InputStream in = new ByteArrayInputStream("abc".getBytes());
        when(local.save(in)).thenReturn(new StorageService.StoredObject("local-key", 3));

        assertThat(storage.save(in).key()).isEqualTo("local-key");
        verify(db, never()).save(anyString(), any());
    }

    @Test
    void DB에_있으면_DB에서_읽는다() {
        var blob = new ByteArrayResource(new byte[] {1});
        when(db.ready()).thenReturn(true);
        when(db.open("k")).thenReturn(Optional.of(blob));

        assertThat(storage.load("k")).isSameAs(blob);
        verify(local, never()).load(anyString());
    }

    @Test
    void DB에_없는_예전_파일은_PC_폴더에서_읽는다() {
        var file = new ByteArrayResource(new byte[] {2});
        when(db.ready()).thenReturn(true);
        when(db.open("k")).thenReturn(Optional.empty());
        when(local.load("k")).thenReturn(file);

        assertThat(storage.load("k")).isSameAs(file);
    }

    @Test
    void 지울_때는_둘_다_지운다() {
        when(db.ready()).thenReturn(true);

        storage.delete("k");

        verify(db).delete("k");
        verify(local).delete("k");
    }
}

package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.transaction.PlatformTransactionManager;

import com.orbit.common.ApiException;

/** 서버가 켜질 때 이 PC 에만 있던 예전 파일을 공용 DB 로 올리기 */
class LocalFileSharerTest {

    DbBlobStore db;
    LocalStorageService local;
    LocalFileSharer sharer;

    @BeforeEach
    void setUp() {
        db = mock(DbBlobStore.class);
        local = mock(LocalStorageService.class);
        when(db.tryLock(anyString())).thenReturn(true);
        sharer = new LocalFileSharer(db, local, mock(PlatformTransactionManager.class), true);
    }

    @Test
    void 이_PC에_있는_것만_올린다() throws Exception {
        when(db.ready()).thenReturn(true);
        when(db.missingKeys()).thenReturn(List.of("mine", "theirs"));
        when(local.load("mine")).thenReturn(new ByteArrayResource(new byte[] {1, 2}));
        when(local.load("theirs")).thenThrow(ApiException.notFound("파일 내용"));

        assertThat(sharer.shareAll()).isEqualTo(1);
        verify(db).deleteUnfinished("mine");
        verify(db).save(eq("mine"), any());
        verify(db, never()).save(eq("theirs"), any());
    }

    @Test
    void 표가_없으면_아무것도_안_한다() throws Exception {
        assertThat(sharer.shareAll()).isZero();
        verify(db, never()).missingKeys();
        verify(db, never()).save(anyString(), any());
    }
}

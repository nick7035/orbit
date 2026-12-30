package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

import com.orbit.common.ApiException;

/** 예전 파일을 S3 로: 없는 것만 올리고, 크기를 확인한 뒤 DB 에서 지우기. PC 폴더 파일도 S3 로 */
class DbToS3MigratorTest {

    DbBlobStore db;
    LocalStorageService local;
    S3BlobStore s3;

    @BeforeEach
    void setUp() {
        db = mock(DbBlobStore.class);
        local = mock(LocalStorageService.class);
        s3 = mock(S3BlobStore.class);
        when(db.ready()).thenReturn(true);
    }

    private DbToS3Migrator migrator(boolean deleteFromDb) {
        return new DbToS3Migrator(db, local, s3, true, deleteFromDb, "지금 DB");
    }

    @Test
    void DB_파일을_S3로_옮기고_DB에서_지운다() throws Exception {
        when(db.completeKeys()).thenReturn(List.of("new", "old"));
        when(s3.exists("old")).thenReturn(true);
        when(db.open("new")).thenReturn(Optional.of(new ByteArrayResource("abc".getBytes())));
        when(s3.save(eq("new"), any(InputStream.class))).thenReturn(3L);

        var result = migrator(true).migrateAll();

        assertThat(result).isEqualTo(new DbToS3Migrator.Result(1, 1, 0));
        verify(s3, never()).save(eq("old"), any());
        verify(db).delete("new");
        verify(db).delete("old"); // 전에 S3 로 복사만 하고 못 지운 것도 지워요
    }

    @Test
    void 지우기를_끄면_DB에_사본을_남긴다() throws Exception {
        when(db.completeKeys()).thenReturn(List.of("new"));
        when(db.open("new")).thenReturn(Optional.of(new ByteArrayResource("abc".getBytes())));
        when(s3.save(eq("new"), any(InputStream.class))).thenReturn(3L);

        migrator(false).migrateAll();

        verify(db, never()).delete(anyString());
    }

    @Test
    void 크기가_다르면_S3_사본을_지우고_DB는_그대로_둔다() throws Exception {
        when(db.completeKeys()).thenReturn(List.of("k"));
        when(db.open("k")).thenReturn(Optional.of(new ByteArrayResource("abc".getBytes())));
        when(s3.save(eq("k"), any(InputStream.class))).thenReturn(2L);

        var result = migrator(true).migrateAll();

        assertThat(result.failed()).isEqualTo(1);
        verify(s3).delete("k");
        verify(db, never()).delete("k");
    }

    @Test
    void S3에_올리다_실패하면_DB에서_지우지_않는다() throws Exception {
        when(db.completeKeys()).thenReturn(List.of("k"));
        when(db.open("k")).thenReturn(Optional.of(new ByteArrayResource("abc".getBytes())));
        when(s3.save(eq("k"), any(InputStream.class))).thenThrow(new RuntimeException("network"));

        assertThat(migrator(true).migrateAll().failed()).isEqualTo(1);
        verify(db, never()).delete("k");
    }

    @Test
    void 하나가_실패해도_나머지는_계속_옮긴다() throws Exception {
        when(db.completeKeys()).thenReturn(List.of("bad", "good"));
        when(s3.exists("bad")).thenThrow(new RuntimeException("network"));
        when(db.open("good")).thenReturn(Optional.of(new ByteArrayResource("x".getBytes())));
        when(s3.save(eq("good"), any(InputStream.class))).thenReturn(1L);

        assertThat(migrator(true).migrateAll()).isEqualTo(new DbToS3Migrator.Result(1, 0, 1));
    }

    @Test
    void 이_PC_폴더에만_있던_파일은_DB를_거치지_않고_S3로_올린다() throws Exception {
        when(db.completeKeys()).thenReturn(List.of());
        when(db.missingKeys()).thenReturn(List.of("mine", "theirs"));
        when(local.load("mine")).thenReturn(new ByteArrayResource("ab".getBytes()));
        when(local.load("theirs")).thenThrow(ApiException.notFound("파일 내용"));
        when(s3.save(eq("mine"), any(InputStream.class))).thenReturn(2L);

        assertThat(migrator(true).migrateAll()).isEqualTo(new DbToS3Migrator.Result(1, 1, 0));
        verify(db, never()).save(anyString(), any());
        verify(local, never()).delete(anyString());
    }

    @Test
    void DB에_표가_없으면_아무것도_하지_않는다() {
        when(db.ready()).thenReturn(false);

        assertThat(migrator(true).migrateAll()).isEqualTo(new DbToS3Migrator.Result(0, 0, 0));
        verify(db, never()).completeKeys();
    }
}

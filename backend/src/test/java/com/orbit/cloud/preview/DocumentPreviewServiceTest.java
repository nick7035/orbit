package com.orbit.cloud.preview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

import com.orbit.cloud.preview.DocumentPreviewService.Status;
import com.orbit.cloud.storage.StorageService;
import com.orbit.cloud.storage.StorageService.StoredObject;

/** 문서 미리보기 규칙 (DB·LibreOffice 없이 돌아가요) */
class DocumentPreviewServiceTest {

    static final long V = 7L;
    static final Instant NOW = Instant.parse("2026-11-25T03:00:00Z");

    PreviewRepository repo;
    PdfConverter converter;
    StorageService storage;
    DocumentPreviewService service;

    @BeforeEach
    void setUp() {
        repo = mock(PreviewRepository.class);
        converter = mock(PdfConverter.class);
        storage = mock(StorageService.class);
        when(converter.available()).thenReturn(true);
        when(repo.tableExists()).thenReturn(true);
        // 변환을 뒤로 미루지 않고 바로 실행해요
        service = new DocumentPreviewService(repo, converter, storage, Runnable::run, 1024, 300,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void LibreOffice가_없으면_아무것도_적지_않고_UNAVAILABLE() {
        when(converter.available()).thenReturn(false);

        var s = service.ensure(V, "pptx", "k", 10);

        assertThat(s.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(s.error()).contains("LibreOffice");
        verify(repo, never()).insertPending(anyLong());
    }

    @Test
    void 표가_없는_DB면_건드리지_않고_UNAVAILABLE() {
        when(repo.tableExists()).thenReturn(false);

        var s = service.ensure(V, "pptx", "k", 10);

        assertThat(s.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(service.enabled()).isFalse();
        assertThat(service.find(V)).isNull();
        verify(repo, never()).find(anyLong());
        verify(repo, never()).insertPending(anyLong());
        // 1분 안에는 다시 묻지 않아요
        verify(repo, org.mockito.Mockito.times(1)).tableExists();
    }

    @Test
    void 처음이면_PENDING으로_적고_PDF로_바꿔_저장한다() throws Exception {
        when(repo.find(V)).thenReturn(Optional.empty());
        when(repo.insertPending(V)).thenReturn(true);
        when(storage.load("orig")).thenReturn(new ByteArrayResource("pptx 내용".getBytes()));
        when(converter.toPdf(any(), any())).thenAnswer(inv -> {
            Path src = inv.getArgument(0);
            assertThat(src.getFileName().toString()).isEqualTo("source.pptx");
            return Files.writeString(src.resolveSibling("source.pdf"), "%PDF-1.7");
        });
        when(storage.save(any())).thenReturn(new StoredObject("pdf-key", 8));
        when(repo.markReady(V, "pdf-key")).thenReturn(true);

        var s = service.ensure(V, "pptx", "orig", 10);

        assertThat(s.status()).isEqualTo(Status.PENDING);
        verify(repo).markReady(V, "pdf-key");
        verify(storage, never()).delete(anyString());
    }

    @Test
    void 다른_요청이_먼저_넣었으면_다시_바꾸지_않는다() {
        when(repo.find(V)).thenReturn(Optional.empty());
        when(repo.insertPending(V)).thenReturn(false);

        assertThat(service.ensure(V, "docx", "orig", 10).status()).isEqualTo(Status.PENDING);
        verify(converter, never()).toPdf(any(), any());
    }

    @Test
    void 너무_큰_파일은_바로_실패로_적는다() {
        when(repo.find(V)).thenReturn(Optional.empty());

        var s = service.ensure(V, "pptx", "orig", 5000);

        assertThat(s.status()).isEqualTo(Status.FAILED);
        verify(repo).insertFailed(eq(V), any());
        verify(repo, never()).insertPending(anyLong());
    }

    @Test
    void 변환에_실패하면_이유를_적는다() {
        when(repo.find(V)).thenReturn(Optional.empty());
        when(repo.insertPending(V)).thenReturn(true);
        when(storage.load("orig")).thenReturn(new ByteArrayResource(new byte[] {1}));
        when(converter.toPdf(any(), any())).thenThrow(new PdfConverter.ConversionException("못 바꿨어요"));

        service.ensure(V, "docx", "orig", 10);

        verify(repo).markFailed(V, "못 바꿨어요");
    }

    @Test
    void 그사이_버전이_지워졌으면_만든_PDF를_지운다() {
        when(repo.find(V)).thenReturn(Optional.empty());
        when(repo.insertPending(V)).thenReturn(true);
        when(storage.load("orig")).thenReturn(new ByteArrayResource(new byte[] {1}));
        when(converter.toPdf(any(), any())).thenAnswer(inv ->
                Files.writeString(((Path) inv.getArgument(1)).resolve("x.pdf"), "%PDF"));
        when(storage.save(any())).thenReturn(new StoredObject("pdf-key", 4));
        when(repo.markReady(V, "pdf-key")).thenReturn(false);

        service.ensure(V, "xlsx", "orig", 10);

        verify(storage).delete("pdf-key");
    }

    @Test
    void 이미_있으면_그_상태를_돌려준다() {
        when(repo.find(V)).thenReturn(Optional.of(
                new PreviewRepository.Row("READY", "pdf-key", null, OffsetDateTime.now())));

        var s = service.ensure(V, "pptx", "orig", 10);

        assertThat(s.status()).isEqualTo(Status.READY);
        assertThat(s.storageKey()).isEqualTo("pdf-key");
        verify(converter, never()).toPdf(any(), any());
    }

    @Test
    void 오래_멈춘_PENDING은_다시_바꾼다() {
        when(repo.find(V)).thenReturn(Optional.of(new PreviewRepository.Row("PENDING", null, null,
                OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC))));
        when(repo.claimStale(eq(V), any())).thenReturn(true);
        when(storage.load("orig")).thenReturn(new ByteArrayResource(new byte[] {1}));
        when(converter.toPdf(any(), any())).thenThrow(new PdfConverter.ConversionException("x"));

        service.ensure(V, "pptx", "orig", 10);

        verify(repo).claimStale(V, OffsetDateTime.ofInstant(NOW.minusSeconds(300), ZoneOffset.UTC));
        verify(converter).toPdf(any(), any());
    }

    @Test
    void 확장자가_이상하면_bin으로_바꿔_쓴다() {
        when(repo.find(V)).thenReturn(Optional.empty());
        when(repo.insertPending(V)).thenReturn(true);
        when(storage.load("orig")).thenReturn(new ByteArrayResource(new byte[] {1}));
        when(converter.toPdf(any(), any())).thenAnswer(inv -> {
            assertThat(((Path) inv.getArgument(0)).getFileName().toString()).isEqualTo("source.bin");
            throw new PdfConverter.ConversionException("x");
        });

        service.ensure(V, "../x", "orig", 10);

        verify(converter).toPdf(any(), any());
    }
}

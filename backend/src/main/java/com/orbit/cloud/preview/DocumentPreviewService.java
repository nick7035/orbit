package com.orbit.cloud.preview;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.orbit.cloud.storage.StorageService;
import com.orbit.cloud.storage.StorageService.StoredObject;
import com.orbit.common.AfterCommit;
import com.orbit.common.TableCheck;

import jakarta.annotation.PreDestroy;

/**
 * 문서 미리보기: PPT·워드·엑셀을 PDF 로 바꿔 저장하고, 미리보기 때 그 PDF 를 보여 줘요.
 *
 * <h2>흐름</h2>
 * <ol>
 *   <li>파일을 올리거나 미리보기를 열면 {@link #ensure} 를 불러요</li>
 *   <li>처음이면 file_previews 에 PENDING 으로 적고, DB 저장(commit)이 끝난 뒤 뒤에서 변환을 시작해요</li>
 *   <li>변환이 끝나면 READY(PDF 저장 위치) 또는 FAILED(이유)로 바꿔요</li>
 *   <li>화면은 PENDING 인 동안 몇 초마다 다시 물어봐요</li>
 * </ol>
 * 서버에 LibreOffice 가 없으면 {@link Status#UNAVAILABLE} 만 돌려주고 아무것도 적지 않아요.
 * 그래서 나중에 깔고 서버를 다시 켜면 바로 미리보기가 돼요.
 */
@Service
public class DocumentPreviewService {

    private static final Logger log = LoggerFactory.getLogger(DocumentPreviewService.class);

    public enum Status { READY, PENDING, FAILED, UNAVAILABLE }

    /** 미리보기 상태. READY 일 때만 storageKey 가 있어요 */
    public record State(Status status, String storageKey, String error) {
        static State of(PreviewRepository.Row r) {
            return new State(Status.valueOf(r.status()), r.storageKey(), r.error());
        }
    }

    private final PreviewRepository repo;
    private final PdfConverter converter;
    private final StorageService storage;
    private final Executor executor;
    private final long maxBytes;
    private final long staleSeconds;
    private final Clock clock;

    private final TableCheck table;

    @Autowired
    public DocumentPreviewService(PreviewRepository repo, PdfConverter converter, StorageService storage,
                                  @Value("${orbit.preview.max-mb:50}") long maxMb,
                                  @Value("${orbit.preview.timeout-seconds:90}") long timeoutSeconds,
                                  @Value("${orbit.preview.workers:2}") int workers) {
        this(repo, converter, storage, newPool(workers), maxMb * 1024 * 1024, timeoutSeconds * 3 + 60,
                Clock.systemDefaultZone());
    }

    /** 테스트용: 바로 실행하는 executor, 고정된 시계 */
    DocumentPreviewService(PreviewRepository repo, PdfConverter converter, StorageService storage, Executor executor,
                           long maxBytes, long staleSeconds, Clock clock) {
        this.repo = repo;
        this.converter = converter;
        this.storage = storage;
        this.executor = executor;
        this.maxBytes = maxBytes;
        this.staleSeconds = staleSeconds;
        this.clock = clock;
        this.table = new TableCheck("file_previews", "문서 미리보기", repo::tableExists, clock);
    }

    /** 이 서버에서 문서 미리보기를 만들 수 있는지 */
    public boolean enabled() {
        return converter.available() && tableReady();
    }

    /** 지금 상태만 봐요 (변환을 시작하지 않아요). 없으면 null */
    public State find(long versionId) {
        if (!tableReady()) {
            return null;
        }
        return repo.find(versionId).map(State::of).orElse(null);
    }

    /** 이 파일들의 미리보기 PDF 저장 위치 (표가 없으면 빈 목록) */
    public List<String> storageKeysOfFiles(Long[] fileIds) {
        return tableReady() ? repo.storageKeysOfFiles(fileIds) : List.of();
    }

    /**
     * file_previews 표가 있는지.
     * 표가 없을 때 그대로 쓰면 SQL 오류로 파일 올리기까지 실패해서, 미리보기만 끄고 나머지는 그대로 돌아가게 해요.
     */
    private boolean tableReady() {
        return table.ready();
    }

    /**
     * 미리보기 상태를 돌려주고, 아직 없으면 변환을 시작해요.
     * 부르는 쪽의 트랜잭션이 commit 된 뒤에 변환이 시작돼요.
     *
     * @param ext 원본 확장자 (pptx 등, LibreOffice 가 형식을 알아보는 데 써요)
     */
    public State ensure(long versionId, String ext, String storageKey, long sizeBytes) {
        if (!converter.available()) {
            return new State(Status.UNAVAILABLE, null, "서버에 문서 변환 프로그램(LibreOffice)이 없어서 미리볼 수 없어요");
        }
        if (!tableReady()) {
            return new State(Status.UNAVAILABLE, null, "서버 DB 에 미리보기 표가 아직 없어서 미리볼 수 없어요. 내려받아서 열어 주세요");
        }
        var row = repo.find(versionId);
        if (row.isEmpty()) {
            if (sizeBytes > maxBytes) {
                String error = "파일이 커서(" + (maxBytes / 1024 / 1024) + "MB 넘음) 미리보기를 만들지 않아요. 내려받아서 열어 주세요";
                repo.insertFailed(versionId, error);
                return new State(Status.FAILED, null, error);
            }
            if (repo.insertPending(versionId)) {
                schedule(versionId, ext, storageKey);
            }
            return new State(Status.PENDING, null, null);
        }
        State state = State.of(row.get());
        if (state.status() == Status.PENDING
                && repo.claimStale(versionId, OffsetDateTime.now(clock).minusSeconds(staleSeconds))) {
            // 변환 중에 서버가 꺼졌던 것 같아요. 다시 해요
            schedule(versionId, ext, storageKey);
        }
        return state;
    }

    private void schedule(long versionId, String ext, String storageKey) {
        AfterCommit.run(() -> {
            try {
                executor.execute(() -> convert(versionId, ext, storageKey));
            } catch (RejectedExecutionException e) {
                // 기다리는 파일이 너무 많아요. PENDING 으로 두면 나중에 다시 열 때 이어서 해요
                log.warn("문서 미리보기 대기열이 가득 찼어요 (버전 {})", versionId);
            }
        });
    }

    /** 실제 변환 (뒤에서 실행돼요) */
    void convert(long versionId, String ext, String storageKey) {
        Path work = null;
        try {
            work = Files.createTempDirectory("orbit-preview-");
            Path source = work.resolve("source." + safeExt(ext));
            try (InputStream in = storage.load(storageKey).getInputStream()) {
                Files.copy(in, source);
            }
            Path pdf = converter.toPdf(source, work);
            StoredObject saved;
            try (InputStream in = Files.newInputStream(pdf)) {
                saved = storage.save(in);
            }
            if (!repo.markReady(versionId, saved.key())) {
                storage.delete(saved.key()); // 그사이 파일 버전이 지워졌거나, 다른 작업이 먼저 만들었어요
            }
        } catch (PdfConverter.ConversionException e) {
            repo.markFailed(versionId, e.getMessage());
        } catch (IOException | RuntimeException e) {
            log.warn("문서 미리보기를 만들지 못했어요 (버전 {}): {}", versionId, e.toString());
            repo.markFailed(versionId, "미리보기를 만들지 못했어요. 내려받아서 열어 주세요");
        } finally {
            deleteQuietly(work);
        }
    }

    private static String safeExt(String ext) {
        return ext == null || !ext.matches("[a-z0-9]{1,8}") ? "bin" : ext;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException | UncheckedIOException ignored) {
            // 임시 폴더라 남아도 괜찮아요
        }
    }

    private static ExecutorService newPool(int workers) {
        int n = Math.max(1, workers);
        AtomicInteger seq = new AtomicInteger();
        return new ThreadPoolExecutor(n, n, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(100), r -> {
            Thread t = new Thread(r, "doc-preview-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdown() {
        if (executor instanceof ExecutorService es) {
            es.shutdownNow();
        }
    }
}

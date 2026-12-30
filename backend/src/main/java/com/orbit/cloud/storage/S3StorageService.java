package com.orbit.cloud.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import org.springframework.core.io.Resource;

/**
 * S3 를 쓰는 서버의 저장소 ({@link StorageConfig} 가 S3_BUCKET 이 있을 때 골라요).
 * <ul>
 *   <li>저장: 새 파일은 모두 S3</li>
 *   <li>읽기: S3 에 있으면 S3, 없으면 예전 저장소(공용 DB → 이 PC 폴더). 아직 S3 로 옮기지 않은 예전 파일용</li>
 *   <li>지우기: 모두 (예전 저장소에 남은 사본까지)</li>
 * </ul>
 */
public class S3StorageService implements StorageService {

    private final S3BlobStore s3;
    private final StorageService previous;

    public S3StorageService(S3BlobStore s3, StorageService previous) {
        this.s3 = s3;
        this.previous = previous;
    }

    @Override
    public StoredObject save(InputStream content) {
        String key = StorageService.newKey();
        try {
            return new StoredObject(key, s3.save(key, content));
        } catch (IOException e) {
            throw new UncheckedIOException("파일 저장 실패", e);
        }
    }

    @Override
    public Resource load(String storageKey) {
        return s3.open(storageKey).orElseGet(() -> previous.load(storageKey));
    }

    @Override
    public void delete(String storageKey) {
        s3.delete(storageKey);
        previous.delete(storageKey);
    }
}

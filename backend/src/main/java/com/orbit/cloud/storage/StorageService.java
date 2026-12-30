package com.orbit.cloud.storage;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.UUID;

import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;

/**
 * 파일 내용을 저장하는 곳. S3_BUCKET 이 있으면 AWS S3(S3StorageService)에,
 * 없으면 공용 DB(SharedStorageService → DbBlobStore)에 저장해요. DB 에 표가 아직 없으면 서버 디스크(LocalStorageService).
 * 어느 쪽을 쓸지는 {@link StorageConfig} 가 골라요.
 */
public interface StorageService {

    /** 내용을 저장하고 저장 위치(storage_key)를 돌려줘요 */
    StoredObject save(InputStream content);

    Resource load(String storageKey);

    void delete(String storageKey);

    /** 지우기. 실패해도 넘어가요 (DB 에서 가리키는 곳을 먼저 지운 뒤 부르니 화면에는 안 보여요) */
    default void deleteQuietly(String storageKey) {
        try {
            delete(storageKey);
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(StorageService.class).warn("파일 내용을 지우지 못했어요 ({}): {}", storageKey, e.toString());
        }
    }

    record StoredObject(String key, long sizeBytes) {
    }

    /** 새 저장 위치: 연/월/무작위 (파일 이름을 쓰지 않아서 경로 조작을 막아요) */
    static String newKey() {
        LocalDate d = LocalDate.now();
        return "%d/%02d/%s".formatted(d.getYear(), d.getMonthValue(), UUID.randomUUID());
    }
}

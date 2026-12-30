package com.orbit.cloud.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

/**
 * 팀원 모두가 같은 파일을 보도록 파일 내용을 공용 DB 에 저장해요.
 * <ul>
 *   <li>저장: DB 에 file_blobs 표가 있으면 DB, 없으면 예전처럼 이 PC 폴더</li>
 *   <li>읽기: DB 에 있으면 DB, 없으면 이 PC 폴더 (표가 생기기 전에 올린 예전 파일)</li>
 *   <li>지우기: 둘 다</li>
 * </ul>
 * S3 를 쓰는 서버에서는 S3StorageService 가 이걸 "예전 저장소"로 감싸요 ({@link StorageConfig}).
 */
@Service
public class SharedStorageService implements StorageService {

    private final DbBlobStore db;
    private final LocalStorageService local;

    public SharedStorageService(DbBlobStore db, LocalStorageService local) {
        this.db = db;
        this.local = local;
    }

    @Override
    public StoredObject save(InputStream content) {
        if (!db.ready()) {
            return local.save(content);
        }
        String key = StorageService.newKey();
        try {
            return new StoredObject(key, db.save(key, content));
        } catch (IOException e) {
            throw new UncheckedIOException("파일 저장 실패", e);
        }
    }

    @Override
    public Resource load(String storageKey) {
        if (db.ready()) {
            var found = db.open(storageKey);
            if (found.isPresent()) {
                return found.get();
            }
        }
        return local.load(storageKey);
    }

    @Override
    public void delete(String storageKey) {
        if (db.ready()) {
            db.delete(storageKey);
        }
        local.delete(storageKey);
    }
}

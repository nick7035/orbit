package com.orbit.cloud.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import com.orbit.common.ApiException;

/**
 * 서버 디스크에 저장 (orbit.storage.local-dir). 파일 이름 대신 무작위 키로 저장해서 경로 조작을 막아요.
 * 이제는 공용 DB 에 표가 없을 때만 써요 ({@link SharedStorageService}).
 */
@Service
public class LocalStorageService implements StorageService {

    private final Path root;

    public LocalStorageService(@Value("${orbit.storage.local-dir}") String dir) throws IOException {
        this.root = Path.of(dir).toAbsolutePath().normalize();
        Files.createDirectories(root);
    }

    @Override
    public StoredObject save(InputStream content) {
        String key = StorageService.newKey();
        Path target = resolve(key);
        try {
            Files.createDirectories(target.getParent());
            Path tmp = Files.createTempFile(target.getParent(), "upload-", ".part");
            try {
                long size = Files.copy(content, tmp, StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
                return new StoredObject(key, size);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("파일 저장 실패", e);
        }
    }

    @Override
    public Resource load(String storageKey) {
        Path p = resolve(storageKey);
        if (!Files.isRegularFile(p)) {
            throw ApiException.notFound("파일 내용");
        }
        return new FileSystemResource(p);
    }

    @Override
    public void delete(String storageKey) {
        try {
            Files.deleteIfExists(resolve(storageKey));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Path resolve(String key) {
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root)) {
            throw ApiException.badRequest("잘못된 저장 위치예요.");
        }
        return p;
    }
}

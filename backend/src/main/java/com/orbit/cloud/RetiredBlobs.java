package com.orbit.cloud;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ClusterLock;

/**
 * 문서를 저장하면서 더 쓰지 않게 된 옛 내용을 1시간 뒤에 지워요 (retired_blobs).
 * 바로 지우면 그 순간 ZIP 을 만들거나 내려받던 요청이 깨지고, 저장과 삭제 사이에 서버가 꺼지면 내용이 주인 없이 남아요.
 */
@Component
public class RetiredBlobs {

    private static final Logger log = LoggerFactory.getLogger(RetiredBlobs.class);
    private static final int BATCH = 1000;

    private final JdbcTemplate jdbc;
    private final StorageService storage;
    private final ClusterLock lock;
    private final DocumentSchema schema;

    RetiredBlobs(JdbcTemplate jdbc, StorageService storage, ClusterLock lock, DocumentSchema schema) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.lock = lock;
        this.schema = schema;
    }

    /** 버전의 내용을 바꾸는 트랜잭션 안에서 불러요 */
    void retire(String storageKey) {
        jdbc.update("insert into retired_blobs (storage_key, delete_after) values (?, now() + interval '1 hour') "
                + "on conflict do nothing", storageKey);
    }

    /** DB 에서 이미 지운 파일 내용을 지워요. 저장소가 잠깐 안 되면 적어 두고 나중에 다시 지워요 */
    public void deleteOrRetry(String storageKey) {
        try {
            storage.delete(storageKey);
        } catch (RuntimeException e) {
            log.warn("파일 내용을 지우지 못해서 나중에 다시 지워요 ({}): {}", storageKey, e.toString());
            try {
                if (schema.ready()) {
                    retire(storageKey);
                }
            } catch (RuntimeException again) {
                log.warn("다시 지울 목록에 적지 못했어요 ({})", storageKey, again);
            }
        }
    }

    @Scheduled(initialDelayString = "PT3M", fixedDelayString = "PT10M")
    void run() {
        try {
            if (schema.ready()) {
                lock.runIfFree(ClusterLock.Job.RETIRED_BLOBS, this::sweep);
            }
        } catch (RuntimeException e) {
            log.warn("옛 문서 내용 정리 실패", e);
        }
    }

    /** @return 지운 개수 */
    int sweep() {
        List<String> keys = jdbc.queryForList(
                "select storage_key from retired_blobs where delete_after < now() order by delete_after limit " + BATCH,
                String.class);
        int deleted = 0;
        for (String key : keys) {
            try {
                storage.delete(key);
                jdbc.update("delete from retired_blobs where storage_key = ?", key);
                deleted++;
            } catch (RuntimeException e) {
                // 줄을 남겨 둬서 다음에 다시 지워요
                log.warn("옛 문서 내용을 지우지 못했어요 ({}): {}", key, e.toString());
            }
        }
        return deleted;
    }
}

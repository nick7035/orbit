package com.orbit.cloud.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 서버가 켜지면, 이 PC 폴더에만 있던 예전 파일을 공용 DB 로 올려요.
 * (공용 DB 저장 전에는 파일이 올린 사람 PC 에만 있어서, 다른 팀원 화면에서는 깨졌어요)
 * 파일 목록에 적혀 있는데 DB 에 내용이 없는 것만 골라서, 이 PC 에 그 파일이 있으면 올려요.
 * 각 팀원이 새 코드로 서버를 한 번 켜면 그 PC 에 있던 파일이 모두 공유돼요.
 */
@Component
public class LocalFileSharer {

    private static final Logger log = LoggerFactory.getLogger(LocalFileSharer.class);

    private final DbBlobStore db;
    private final LocalStorageService local;
    private final boolean enabled;
    private final boolean s3;
    private final TransactionTemplate tx;

    @Autowired
    public LocalFileSharer(DbBlobStore db, LocalStorageService local, PlatformTransactionManager txManager,
                           @Value("${orbit.storage.share-local:true}") boolean enabled,
                           @Value("${orbit.storage.s3.bucket:}") String s3Bucket) {
        this.tx = new TransactionTemplate(txManager);
        this.db = db;
        this.local = local;
        this.enabled = enabled;
        this.s3 = !s3Bucket.isBlank();
    }

    /** S3 를 쓰지 않는 서버 (테스트용) */
    public LocalFileSharer(DbBlobStore db, LocalStorageService local, PlatformTransactionManager txManager,
                           boolean enabled) {
        this(db, local, txManager, enabled, "");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!enabled) {
            return;
        }
        // 파일이 많으면 오래 걸려서, 서버 켜기를 막지 않게 뒤에서 해요
        Thread t = new Thread(() -> {
            deleteAbandoned();
            if (!s3) {
                shareAll(); // S3 를 쓰면 PC 폴더 파일은 DB 를 거치지 않고 DbToS3Migrator 가 S3 로 바로 올려요
            }
        }, "share-local-files");
        t.setDaemon(true);
        t.start();
    }

    /** 쓰다가 멈춘 채 남은 파일 치우기 */
    void deleteAbandoned() {
        try {
            if (db.ready()) {
                int deleted = db.deleteAbandoned();
                if (deleted > 0) {
                    log.info("쓰다 멈춘 파일 {}개를 공용 DB 에서 지웠어요", deleted);
                }
            }
        } catch (RuntimeException e) {
            log.warn("쓰다 멈춘 파일을 지우지 못했어요: {}", e.toString());
        }
    }

    /** 올린 파일 개수 */
    int shareAll() {
        try {
            if (!db.ready()) {
                return 0;
            }
            int shared = 0;
            for (String key : db.missingKeys()) {
                if (share(key)) {
                    shared++;
                }
            }
            if (shared > 0) {
                log.info("이 PC 에만 있던 파일 {}개를 공용 DB 에 올렸어요", shared);
            }
            return shared;
        } catch (RuntimeException e) {
            log.warn("예전 파일을 공용 DB 에 올리지 못했어요: {}", e.toString());
            return 0;
        }
    }

    private boolean share(String key) {
        Resource r;
        try {
            r = local.load(key);
        } catch (RuntimeException e) {
            return false; // 이 PC 에 없는 파일 (다른 팀원 PC 에 있어요)
        }
        try (InputStream in = r.getInputStream()) {
            // 파일마다 트랜잭션 하나. 같은 파일을 가진 서버가 둘이면 한 곳만 올려요
            return Boolean.TRUE.equals(tx.execute(status -> {
                if (!db.tryLock(key) || db.complete(key)) {
                    return false;
                }
                db.deleteUnfinished(key); // 전에 올리다 멈춘 게 있으면 지우고 다시
                try {
                    db.save(key, in);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return true;
            }));
        } catch (Exception e) {
            log.warn("파일을 공용 DB 에 올리지 못했어요 ({}): {}", key, e.toString());
            return false;
        }
    }
}

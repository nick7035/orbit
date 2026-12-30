package com.orbit.cloud.storage;

import java.io.InputStream;
import java.util.Properties;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

/**
 * S3 를 쓰는 서버가 켜지면, 예전 방식으로 저장했던 파일 내용을 S3 로 옮겨요.
 * <ul>
 *   <li>예전 DB(file_blobs) 의 파일: migrate-from.url 이 있으면 그 DB(예: 108 PC 공용 DB)에서 바로 읽어서,
 *       지금 붙은 DB(RDS)를 거치지 않아요. 예전 DB 는 읽기만 하고 지우지 않아요.
 *       migrate-from.url 이 없으면 지금 붙은 DB 의 file_blobs 에서 옮기고, S3 에 들어간 걸 확인한 뒤 지워요.</li>
 *   <li>이 PC 폴더(더 예전 방식)의 파일: 파일 목록에 적혀 있는데 S3 에 없는 것만 S3 로 올려요 (폴더 파일은 그대로 둬요)</li>
 * </ul>
 * 저장 위치(storage_key)를 그대로 S3 키로 써서 DB 의 다른 표(파일 목록 등)는 바꾸지 않아요.
 * 이미 S3 에 있는 파일은 건너뛰어서, 서버를 여러 번 켜도 한 번씩만 올라가요. 실패한 파일은 다음에 켤 때 다시 해요.
 */
@Component
@ConditionalOnExpression("!'${orbit.storage.s3.bucket:}'.isBlank()")
public class DbToS3Migrator {

    private static final Logger log = LoggerFactory.getLogger(DbToS3Migrator.class);

    private final DbBlobStore source;
    private final LocalStorageService local;
    private final S3BlobStore s3;
    private final boolean enabled;
    private final boolean deleteFromSource;
    private final String sourceName;

    @Autowired
    public DbToS3Migrator(DbBlobStore db, LocalStorageService local, S3BlobStore s3,
                          @Value("${orbit.storage.s3.migrate-db:true}") boolean enabled,
                          @Value("${orbit.storage.s3.delete-db-after-migrate:true}") boolean deleteFromDb,
                          @Value("${orbit.storage.s3.migrate-from.url:}") String fromUrl,
                          @Value("${orbit.storage.s3.migrate-from.username:}") String fromUser,
                          @Value("${orbit.storage.s3.migrate-from.password:}") String fromPassword) {
        this(fromUrl.isBlank() ? db : new DbBlobStore(new JdbcTemplate(dataSource(fromUrl, fromUser, fromPassword))),
                local, s3, enabled,
                fromUrl.isBlank() && deleteFromDb, // 예전 DB 는 읽기만 해요
                fromUrl.isBlank() ? "지금 DB" : "예전 DB(" + fromUrl.replaceAll("^jdbc:postgresql://", "") + ")");
    }

    /** 테스트용 */
    DbToS3Migrator(DbBlobStore source, LocalStorageService local, S3BlobStore s3, boolean enabled,
                   boolean deleteFromSource, String sourceName) {
        this.source = source;
        this.local = local;
        this.s3 = s3;
        this.enabled = enabled;
        this.deleteFromSource = deleteFromSource;
        this.sourceName = sourceName;
    }

    private static DriverManagerDataSource dataSource(String url, String user, String password) {
        var ds = new DriverManagerDataSource(url, user, password);
        ds.setDriverClassName("org.postgresql.Driver");
        var props = new Properties();
        props.setProperty("currentSchema", "orbit,market,community,public"); // 구역을 나눈 DB 에서도 file_blobs 를 찾게
        ds.setConnectionProperties(props);
        return ds;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!enabled) {
            return;
        }
        // 파일이 많으면 오래 걸려서, 서버 켜기를 막지 않게 뒤에서 해요
        Thread t = new Thread(this::migrateAll, "db-to-s3");
        t.setDaemon(true);
        t.start();
    }

    /** 결과: 옮긴 수, 이미 S3 에 있던 수, 실패한 수 */
    record Result(int copied, int skipped, int failed) {
    }

    Result migrateAll() {
        int[] count = new int[3];
        try {
            if (!source.ready()) {
                return new Result(0, 0, 0);
            }
            var dbKeys = source.completeKeys();
            if (!dbKeys.isEmpty()) {
                log.info("{} 에 있는 파일 {}개를 S3 로 옮겨요", sourceName, dbKeys.size());
            }
            for (String key : dbKeys) {
                count[migrate(key, () -> source.open(key).orElse(null), true).ordinal()]++;
            }
            // 예전에 이 PC 폴더에만 저장했던 파일
            for (String key : source.missingKeys()) {
                count[migrate(key, () -> loadLocal(key), false).ordinal()]++;
            }
            if (count[0] > 0 || count[2] > 0) {
                log.info("S3 로 옮기기 끝: 새로 {}개, 이미 있음 {}개, 실패 {}개 (실패한 건 다음에 서버를 켤 때 다시 해요)",
                        count[0], count[1], count[2]);
            }
        } catch (RuntimeException e) {
            log.warn("예전 파일을 S3 로 옮기지 못했어요 ({}): {}", sourceName, e.toString());
        }
        return new Result(count[0], count[1], count[2]);
    }

    private enum Outcome { COPIED, SKIPPED, FAILED }

    /** source 가 null 이면 옮길 내용이 없는 것 (그사이 지워졌거나 다른 팀원 PC 에만 있는 파일) */
    private Outcome migrate(String key, Supplier<Resource> content, boolean fromDb) {
        try {
            if (s3.exists(key)) {
                if (fromDb) {
                    deleteFromSource(key);
                }
                return Outcome.SKIPPED;
            }
            Resource r = content.get();
            if (r == null) {
                return Outcome.SKIPPED;
            }
            long size;
            try (InputStream in = r.getInputStream()) {
                size = s3.save(key, in);
            }
            if (size != r.contentLength()) {
                s3.delete(key);
                throw new IllegalStateException("크기가 달라요 (원래 " + r.contentLength() + " / S3 " + size + ")");
            }
            if (fromDb) {
                deleteFromSource(key);
            }
            return Outcome.COPIED;
        } catch (Exception e) {
            log.warn("파일을 S3 로 옮기지 못했어요 ({}): {}", key, e.toString());
            return Outcome.FAILED;
        }
    }

    /** 지금 DB 에서 옮긴 경우에만, S3 에 들어간 걸 확인한 파일을 지워요 */
    private void deleteFromSource(String key) {
        if (deleteFromSource) {
            source.delete(key);
        }
    }

    private Resource loadLocal(String key) {
        try {
            return local.load(key);
        } catch (RuntimeException e) {
            return null; // 이 PC 에 없는 파일
        }
    }
}

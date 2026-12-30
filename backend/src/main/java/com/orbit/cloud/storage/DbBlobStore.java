package com.orbit.cloud.storage;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.TableCheck;

/**
 * 파일 내용을 공용 DB 에 저장해요 (file_blobs, file_blob_chunks).
 * 내용은 1MB 조각으로 나눠 한 조각씩 쓰고 읽어서, 큰 파일도 서버 메모리를 많이 쓰지 않아요.
 * 조각을 다 쓴 뒤에 크기(size_bytes)를 적어서, 쓰다 멈춘 파일은 없는 것으로 봐요.
 */
@Component
public class DbBlobStore {

    static final int CHUNK = 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final int chunkSize;
    private final TableCheck table;

    @Autowired
    public DbBlobStore(JdbcTemplate jdbc) {
        this(jdbc, CHUNK, Clock.systemDefaultZone());
    }

    /** 테스트용: 작은 조각 크기 */
    DbBlobStore(JdbcTemplate jdbc, int chunkSize, Clock clock) {
        this.jdbc = jdbc;
        this.chunkSize = chunkSize;
        this.table = new TableCheck("file_blobs", "공용 DB 파일 저장", () -> TableCheck.exists(jdbc, "file_blobs"),
                clock);
    }

    /** DB 에 저장할 수 있는지 (표가 아직 없으면 예전처럼 PC 폴더에 저장해요) */
    public boolean ready() {
        return table.ready();
    }

    /** 내용을 조각내 저장하고 크기를 돌려줘요. 중간에 실패하면 쓴 조각을 지워요 */
    public long save(String key, InputStream in) throws IOException {
        jdbc.update("insert into file_blobs (storage_key) values (?)", key);
        try {
            long size = 0;
            int no = 0;
            while (true) {
                byte[] buf = in.readNBytes(chunkSize);
                if (buf.length == 0) {
                    break;
                }
                jdbc.update("insert into file_blob_chunks (storage_key, chunk_no, data) values (?, ?, ?)",
                        key, no++, buf);
                size += buf.length;
                if (buf.length < chunkSize) {
                    break;
                }
            }
            jdbc.update("update file_blobs set size_bytes = ? where storage_key = ?", size, key);
            return size;
        } catch (IOException | RuntimeException e) {
            try {
                delete(key);
            } catch (RuntimeException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    /** 다 쓴 파일이면 읽을 수 있는 Resource. 없거나 쓰는 중이면 비어 있어요 */
    public Optional<Resource> open(String key) {
        return jdbc.query("select size_bytes from file_blobs where storage_key = ? and size_bytes is not null",
                        (rs, i) -> rs.getLong(1), key).stream().findFirst()
                .map(size -> new BlobResource(key, size, chunkSize, no -> chunk(key, no)));
    }

    public void delete(String key) {
        jdbc.update("delete from file_blobs where storage_key = ?", key);
    }

    /** 쓰다 멈춘 파일만 지워요 (다 쓴 파일은 그대로) */
    void deleteUnfinished(String key) {
        jdbc.update("delete from file_blobs where storage_key = ? and size_bytes is null", key);
    }

    /** 만든 지 하루가 넘었는데 다 못 쓴 파일(쓰다가 서버가 꺼짐)을 지워요. 지운 개수 */
    int deleteAbandoned() {
        return jdbc.update("delete from file_blobs where size_bytes is null and created_at < now() - interval '24 hours'");
    }

    /** 이 파일을 올리는 일을 맡아요 (트랜잭션이 끝나면 풀려요). 다른 서버가 올리는 중이면 false */
    boolean tryLock(String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select pg_try_advisory_xact_lock(hashtextextended(?, 0))",
                Boolean.class, "orbit-blob:" + key));
    }

    /** 다 올라와 있는지 */
    boolean complete(String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from file_blobs where storage_key = ? and size_bytes is not null)",
                Boolean.class, key));
    }

    /** 다 쓴 파일의 저장 위치 전부 (S3 로 옮길 때 써요) */
    List<String> completeKeys() {
        return jdbc.queryForList("select storage_key from file_blobs where size_bytes is not null order by created_at",
                String.class);
    }

    /** 파일 목록(file_versions)·미리보기(file_previews)에 적혀 있는데 아직 DB 에 내용이 없는 저장 위치 */
    List<String> missingKeys() {
        String previews = TableCheck.exists(jdbc, "file_previews")
                ? " union select storage_key from file_previews where storage_key is not null" : "";
        return jdbc.queryForList("""
                select k from (select storage_key as k from file_versions%s) x
                where not exists (select 1 from file_blobs b where b.storage_key = x.k and b.size_bytes is not null)
                """.formatted(previews), String.class);
    }

    private byte[] chunk(String key, int no) throws IOException {
        try {
            List<byte[]> rows = jdbc.query(
                    "select data from file_blob_chunks where storage_key = ? and chunk_no = ?",
                    (rs, i) -> rs.getBytes(1), key, no);
            if (rows.isEmpty()) {
                throw new IOException("파일 조각이 없어요: " + key + " #" + no);
            }
            return rows.getFirst();
        } catch (DataAccessException e) {
            throw new IOException("파일 조각을 읽지 못했어요: " + key + " #" + no, e);
        }
    }
}

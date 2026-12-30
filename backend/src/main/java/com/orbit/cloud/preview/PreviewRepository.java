package com.orbit.cloud.preview;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/** file_previews 표 (문서 미리보기 변환 결과) */
@Repository
public class PreviewRepository {

    public record Row(String status, String storageKey, String error, OffsetDateTime updatedAt) {
    }

    private final JdbcTemplate jdbc;

    public PreviewRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * file_previews 표가 있는지.
     * 공용 DB 는 develop 에 머지된 뒤에 표를 만들어서, 그 전에는 없을 수 있어요.
     */
    public boolean tableExists() {
        return TableCheck.exists(jdbc, "file_previews");
    }

    public Optional<Row> find(long versionId) {
        return jdbc.query("select status, storage_key, error, updated_at from file_previews where version_id = ?",
                (rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class)), versionId).stream().findFirst();
    }

    /**
     * 이 파일들의 모든 버전에서 만든 미리보기 PDF 저장 위치 (휴지통 비우기 때 함께 지워요).
     * 지우는 트랜잭션 안에서 불러요. 행을 모두 잠가서, 마침 끝나 가는 변환은 먼저 적히거나(여기서 읽어요)
     * 지운 뒤에 실패해요(만든 PDF 를 스스로 지워요). 저장 위치가 있는 것만 SQL 로 고르면 끝나 가는 행을 놓쳐요
     */
    public List<String> storageKeysOfFiles(Long[] fileIds) {
        return jdbc.queryForList("""
                select p.storage_key from file_previews p join file_versions v on v.id = p.version_id
                where v.file_id = any(?) order by p.version_id for update of p""", String.class, (Object) fileIds)
                .stream().filter(java.util.Objects::nonNull).toList();
    }

    /** 처음 요청이면 PENDING 으로 넣고 true. 이미 있으면 false (다른 요청이 먼저 넣었어요) */
    public boolean insertPending(long versionId) {
        return jdbc.update("""
                insert into file_previews (version_id, status) values (?, 'PENDING')
                on conflict (version_id) do nothing""", versionId) == 1;
    }

    /** 바로 실패로 기록 (너무 큰 파일 등) */
    public void insertFailed(long versionId, String error) {
        jdbc.update("""
                insert into file_previews (version_id, status, error) values (?, 'FAILED', ?)
                on conflict (version_id) do nothing""", versionId, cut(error));
    }

    /**
     * 오래 멈춘 PENDING(서버가 변환 중에 꺼졌을 때)을 다시 맡아요.
     * 여러 서버가 동시에 불러도 한 곳만 true 를 받아요.
     */
    public boolean claimStale(long versionId, OffsetDateTime before) {
        return jdbc.update("""
                update file_previews set updated_at = now()
                where version_id = ? and status = 'PENDING' and updated_at < ?""", versionId, before) == 1;
    }

    /** 완료. 그사이 버전이 지워졌거나 다른 작업이 먼저 끝냈으면 false */
    public boolean markReady(long versionId, String storageKey) {
        return jdbc.update("""
                update file_previews set status = 'READY', storage_key = ?, error = null, updated_at = now()
                where version_id = ? and status <> 'READY'""", storageKey, versionId) == 1;
    }

    public void markFailed(long versionId, String error) {
        jdbc.update("""
                update file_previews set status = 'FAILED', error = ?, updated_at = now()
                where version_id = ? and status = 'PENDING'""", cut(error), versionId);
    }

    private static String cut(String s) {
        return s == null || s.length() <= 300 ? s : s.substring(0, 300);
    }
}

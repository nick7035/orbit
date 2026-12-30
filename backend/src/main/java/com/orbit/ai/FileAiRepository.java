package com.orbit.ai;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 자료 요약에서 쓰는 DB 읽기·쓰기 (files 의 ai_ 칸, teams.features 의 aiFileSummary).
 * 결과를 쓸 때는 항상 "그 사이 새 버전이 올라오지 않았는지(current_version_id)"와, 문서 화면에서 같은 버전의 글을
 * 고치지 않았는지(storage_key)를 조건에 넣어요.
 */
@Repository
public class FileAiRepository {

    public static final String PENDING = "PENDING";
    public static final String RUNNING = "RUNNING";

    /** 처리할 파일 한 개 (최신 버전 기준) */
    public record Job(long fileId, long teamId, String name, long versionId, String storageKey, long sizeBytes,
                      String status, int attempts, OffsetDateTime updatedAt, boolean trashed) {
    }

    private final JdbcTemplate jdbc;

    public FileAiRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── 팀 설정 ──

    /** 팀의 자료 자동 요약 켜짐 여부. 설정한 적이 없으면 켜짐 */
    public boolean enabled(long teamId) {
        Boolean on = jdbc.queryForObject(
                "select coalesce((features ->> 'aiFileSummary')::boolean, true) from teams where id = ?",
                Boolean.class, teamId);
        return on == null || on;
    }

    public void setEnabled(long teamId, boolean on) {
        jdbc.update("update teams set features = jsonb_set(coalesce(features, '{}'::jsonb), '{aiFileSummary}', "
                + "to_jsonb(?::boolean)) where id = ?", on, teamId);
    }

    /** 끄면 아직 시작하지 않은 대기는 없애요 (처리 중인 것은 끝까지 가요) */
    public int clearPending(long teamId) {
        return jdbc.update("update files set ai_status = null, ai_error = null "
                + "where team_id = ? and ai_status = 'PENDING'", teamId);
    }

    // ── 대기열 ──

    private static final String JOB_SELECT = """
            select f.id, f.team_id, f.name, f.ai_status, f.ai_attempts, f.ai_updated_at, f.deleted_at,
                   v.id as version_id, v.storage_key, v.size_bytes
              from files f
              join file_versions v on v.id = f.current_version_id
             where f.id = ?
            """;

    public Optional<Job> findJob(long fileId) {
        return job(JOB_SELECT, fileId);
    }

    /**
     * findJob 과 같지만 files 행을 잠가요 (트랜잭션이 끝날 때까지). "AI 요약 만들기" 버튼을 동시에 두 번 누르거나
     * 다른 팀원과 겹쳐도 "진행 중" 검사와 대기 표시가 한 번에 하나씩만 일어나게요. 워커의 process() 는 잠그지 않아요.
     */
    public Optional<Job> findJobForUpdate(long fileId) {
        return job(JOB_SELECT + " for update of f", fileId);
    }

    private Optional<Job> job(String sql, long fileId) {
        return jdbc.query(sql, (rs, i) -> new Job(rs.getLong("id"), rs.getLong("team_id"), rs.getString("name"),
                rs.getLong("version_id"), rs.getString("storage_key"), rs.getLong("size_bytes"),
                rs.getString("ai_status"), rs.getInt("ai_attempts"),
                rs.getObject("ai_updated_at", OffsetDateTime.class), rs.getObject("deleted_at") != null),
                fileId).stream().findFirst();
    }

    /** 요약 대기로 (새로 올렸거나 다시 요약 요청). 예전 요약은 새 요약이 나올 때까지 그대로 둬요 */
    public void markPending(long fileId) {
        jdbc.update("update files set ai_status = 'PENDING', ai_attempts = 0, ai_error = null, ai_started_at = null "
                + "where id = ?", fileId);
    }

    /** 팀 안에 내용이 똑같은 파일의 요약이 있으면 새 버전의 요약으로 써요. 없으면 false */
    public boolean reuseSameContent(long teamId, long fileId, long versionId) {
        return jdbc.update("""
                update files f
                   set ai_status = 'DONE', ai_summary = s.ai_summary, ai_tags = s.ai_tags, ai_model = s.ai_model,
                       ai_version_id = ?, ai_error = null, ai_attempts = 0, ai_started_at = null, ai_updated_at = now()
                  from (select o.ai_summary, o.ai_tags, o.ai_model
                          from files o
                          join file_versions ov on ov.id = o.ai_version_id
                          join file_versions nv on nv.id = ?
                         where o.team_id = ? and o.deleted_at is null and o.ai_status = 'DONE' and o.ai_summary is not null
                           and ov.content_hash = nv.content_hash
                         order by o.id = ? desc, o.id
                         limit 1) s
                 where f.id = ?
                """, versionId, versionId, teamId, fileId, fileId) == 1;
    }

    /** 대기 → 처리 중. 다른 서버가 먼저 가져갔거나 새 버전이 올라왔으면 false */
    public boolean claim(Job job) {
        return jdbc.update("""
                update files set ai_status = 'RUNNING', ai_started_at = now(), ai_attempts = ai_attempts + 1
                 where id = ? and ai_status = 'PENDING'
                   and current_version_id = (select id from file_versions where id = ? and storage_key = ?)
                """, job.fileId(), job.versionId(), job.storageKey()) == 1;
    }

    /** note: 요약과 같이 보여 줄 말 (앞부분만 읽었을 때). 없으면 null */
    public boolean saveDone(Job job, String summary, String tagsJson, String model, String note) {
        return jdbc.update("""
                update files set ai_status = 'DONE', ai_summary = ?, ai_tags = ?::jsonb, ai_model = ?,
                                 ai_version_id = ?, ai_error = ?, ai_updated_at = now()
                 where id = ? and ai_status = 'RUNNING'
                   and current_version_id = (select id from file_versions where id = ? and storage_key = ?)
                """, summary, tagsJson, model, job.versionId(), note, job.fileId(), job.versionId(), job.storageKey()) == 1;
    }

    /** 요약하지 않는 형식. 예전 버전의 요약도 지워요 (이 버전과 맞지 않으니까) */
    public boolean saveSkipped(long fileId, long versionId, String reason) {
        return jdbc.update("""
                update files set ai_status = 'SKIPPED', ai_summary = null, ai_tags = null, ai_model = null,
                                 ai_version_id = ?, ai_error = ?, ai_updated_at = now()
                 where id = ? and current_version_id = ?
                """, versionId, cut(reason), fileId, versionId) == 1;
    }

    /** 대기열에서 처리하다가 요약하지 않기로 한 파일. 그사이 글을 고쳐 대기가 없어졌으면 쓰지 않아요 */
    public boolean saveSkipped(Job job, String reason) {
        return jdbc.update("""
                update files set ai_status = 'SKIPPED', ai_summary = null, ai_tags = null, ai_model = null,
                                 ai_version_id = ?, ai_error = ?, ai_updated_at = now()
                 where id = ? and ai_status in ('PENDING', 'RUNNING')
                   and current_version_id = (select id from file_versions where id = ? and storage_key = ?)
                """, job.versionId(), cut(reason), job.fileId(), job.versionId(), job.storageKey()) == 1;
    }

    /**
     * 문서 화면에서 글을 고쳤어요. 버전 번호가 그대로일 수 있어서, 있던 요약은 예전 것으로 표시하고(ai_version_id 비우기)
     * 기다리거나 하던 요약은 없애요. 자동 저장이라 자주 오니 새로 요약하지는 않아요
     */
    public void markEdited(long fileId) {
        jdbc.update("""
                update files set ai_version_id = null, ai_error = null,
                                 ai_status = case when ai_status = 'DONE' then ai_status end
                 where id = ? and (ai_version_id is not null or ai_status is not null)
                """, fileId);
    }

    /** 실패했지만 다시 시도할 수 있어요. ai_started_at 이 남아 있어서 1분 뒤에 다시 줄 서요 */
    public boolean retryLater(Job job, String error) {
        return jdbc.update("""
                update files set ai_status = 'PENDING', ai_error = ?
                 where id = ? and ai_status = 'RUNNING'
                   and current_version_id = (select id from file_versions where id = ? and storage_key = ?)
                """, cut(error), job.fileId(), job.versionId(), job.storageKey()) == 1;
    }

    public boolean saveFailed(Job job, String error) {
        return jdbc.update("""
                update files set ai_status = 'FAILED', ai_error = ?, ai_updated_at = now()
                 where id = ? and ai_status = 'RUNNING'
                   and current_version_id = (select id from file_versions where id = ? and storage_key = ?)
                """, cut(error), job.fileId(), job.versionId(), job.storageKey()) == 1;
    }

    /** 팀 설정이 꺼진 뒤에 차례가 온 파일 */
    public void clearStatus(long fileId) {
        jdbc.update("update files set ai_status = null, ai_error = null where id = ? and ai_status = 'PENDING'",
                fileId);
    }

    /**
     * 처리 중에 서버가 꺼져서 RUNNING 으로 남은 것은 다시 대기로 (AI 호출 제한 시간 150초보다 넉넉히).
     * 이미 maxAttempts 번 시도했으면 실패로 끝내요 (처리할 때마다 서버가 죽는 파일이 끝없이 돌지 않게)
     */
    public int resetStuck(int maxAttempts) {
        return jdbc.update("""
                update files set
                       ai_status = case when ai_attempts >= ? then 'FAILED' else 'PENDING' end,
                       ai_error = case when ai_attempts >= ? then '처리 중에 여러 번 멈춰서 요약하지 못했어요' else ai_error end,
                       ai_updated_at = case when ai_attempts >= ? then now() else ai_updated_at end
                 where ai_status = 'RUNNING' and ai_started_at < now() - interval '5 minutes'
                """, maxAttempts, maxAttempts, maxAttempts);
    }

    /**
     * 지금 이 서버에서 못 읽는 파일: 대기는 두고 차례만 뒤로 (1분 뒤부터 다시 볼 수 있어요).
     * 다른 팀원 PC 의 서버가 가진 파일일 수 있어서 바로 실패로 보지는 않지만, 처음 못 읽은 때부터 giveUpAfter 가
     * 지나도 아무 서버도 못 읽으면 FAILED 로 끝내요. 시계는 새 칸 없이 ai_error(같은 문구) + ai_updated_at 이에요:
     * 같은 문구면 ai_updated_at 을 그대로 두고, 다른 문구(또는 없음)면 문구를 넣으면서 지금으로 바꿔 새로 시작해요.
     * markPending(새 업로드·다시 요약)이 ai_error 를 지우니 그때 시계도 다시 시작돼요.
     *
     * @return 이번에 FAILED 가 됐으면 true
     */
    public boolean postpone(Job job, String error, Duration giveUpAfter) {
        String text = cut(error);
        double secs = (double) giveUpAfter.toSeconds();
        List<String> status = jdbc.queryForList("""
                update files
                   set ai_status = case when ai_error = ? and ai_updated_at < now() - make_interval(secs => ?)
                                        then 'FAILED' else ai_status end,
                       ai_updated_at = case when ai_error = ? and ai_updated_at >= now() - make_interval(secs => ?)
                                            then ai_updated_at else now() end,
                       ai_error = ?,
                       ai_started_at = now()
                 where id = ? and deleted_at is null and ai_status = 'PENDING'
                   and current_version_id = (select id from file_versions where id = ? and storage_key = ?)
                returning ai_status""", String.class, text, secs, text, secs, text,
                job.fileId(), job.versionId(), job.storageKey());
        return status.size() == 1 && "FAILED".equals(status.get(0));
    }

    /** 지금 처리할 차례인 대기 파일 (방금 실패한 것은 1분 쉬었다가) */
    public List<Long> dueIds(int limit) {
        return jdbc.queryForList("""
                select id from files
                 where ai_status = 'PENDING'
                   and deleted_at is null
                   and (ai_started_at is null or ai_started_at < now() - interval '1 minute')
                 order by ai_started_at nulls first, id
                 limit ?
                """, Long.class, limit);
    }

    /** 팀에서 많이 쓰는 태그 (AI 가 같은 말을 다르게 만들지 않게 같이 보내요) */
    public List<String> teamTags(long teamId, int limit) {
        return jdbc.queryForList("""
                select t.tag
                  from files f
                 cross join lateral jsonb_array_elements_text(f.ai_tags) as t(tag)
                 where f.team_id = ? and f.deleted_at is null and jsonb_typeof(f.ai_tags) = 'array'
                 group by t.tag
                 order by count(*) desc, t.tag
                 limit ?
                """, String.class, teamId, limit);
    }

    private static String cut(String s) {
        if (s == null) {
            return null;
        }
        return s.length() > 300 ? s.substring(0, 300) : s;
    }
}

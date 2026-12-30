package com.orbit.contribution;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/**
 * 기여도의 "파일 기여" 판단. 파일 검토 목록(승인·반려 화면)은 뺐고, 이제 파일은 업무와 함께 승인돼요.
 *
 * 파일의 상태는 이렇게 정해요:
 *   1. file_reviews.status 가 있으면 그대로 (예전에 검토 화면에서 정한 것. 새로 생기지는 않아요)
 *   2. 없으면, 승인된 업무 제출에 붙은 파일은 승인 (승인 시각·승인한 사람은 카드의 것)
 *      - 카드가 승인될 때의 그 제출(승인 전 마지막 제출)에 붙은 파일만 봐요. 반려된 예전 제출의 첨부는 빼요
 *      - 카드를 승인한 사람이 파일을 올린 사람이면 빼요 (내 파일을 내가 승인할 수 없어요)
 *      - 올린 사람은 제출한 그 버전을 올린 사람이에요 (제출한 버전을 모르면 파일을 처음 올린 사람)
 *   3. 그 밖에는 대기 (점수 없음)
 * 카드를 다시 열면 2번이 풀려서 자동으로 빠져요.
 * file_reviews 표가 없을 수 있어서(마이그레이션 전) 부르기 전에 FileReviewTable 로 확인해요.
 */
@Repository
public class FileReviewRepository {

    /** 팀의 (휴지통에 없는) 파일마다 검토 상태. 파라미터: team_id. pinned: 제출한 때의 버전 칸(V111)이 있는지 */
    static String effective(boolean pinned) {
        return EFFECTIVE.formatted(pinned ? "coalesce(v.uploaded_by, f.uploaded_by)" : "f.uploaded_by",
                pinned ? "left join file_versions v on v.id = ef.file_version_id" : "",
                pinned ? "coalesce(v.uploaded_by, f.uploaded_by)" : "f.uploaded_by");
    }

    private static final String EFFECTIVE = """
            select f.id, f.name, f.created_at as uploaded_at,
                   case when r.status is null and a.task_id is not null then a.uploader_id else f.uploaded_by end as uploaded_by,
                   coalesce(r.status, case when a.task_id is not null then 'APPROVED' else 'PENDING' end) as status,
                   (r.status is null and a.task_id is not null) as auto_approved,
                   case when r.status is not null then r.reviewer_id else a.reviewer_id end as reviewer_id,
                   case when r.status is not null then r.reviewed_at else a.approved_at end as reviewed_at,
                   a.task_id as auto_task_id
              from files f
              left join file_reviews r on r.file_id = f.id
              left join lateral (
                    select t.id as task_id, t.approved_at, t.reviewer_id, %s as uploader_id
                      from task_event_files ef
                      %s
                      join task_events e on e.id = ef.event_id
                      join tasks t on t.id = e.task_id
                     where ef.file_id = f.id and t.approved_at is not null
                       and t.reviewer_id is distinct from %s
                       and e.id = (select e2.id from task_events e2
                                    where e2.task_id = t.id and e2.kind = 'SUBMITTED' and e2.created_at <= t.approved_at
                                    order by e2.created_at desc, e2.id desc
                                    limit 1)
                     order by t.approved_at, t.id
                     limit 1) a on true
             where f.team_id = ? and f.deleted_at is null
            """;

    private final JdbcTemplate jdbc;

    public FileReviewRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean tableExists() {
        return TableCheck.exists(jdbc, "file_reviews");
    }
}

package com.orbit.contribution;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/**
 * 기여도 집계 (읽기 전용). 점수를 따로 쌓아 두지 않고 실제 데이터(카드·승인 기록·파일 검토)에서 매번 읽어요.
 * 그래서 같은 일이 두 번 잡히지 않고, 다시 열기·반려·검토 변경이 있으면 저절로 빠져요.
 *   업무 완료: 완료된(승인된) 카드의 담당자. 시각 = 승인 시각. 다시 열면 completed_at 이 비워져 빠져요
 *     기한 준수: 완료 시각(승인받은 제출의 제출 시각) ≤ 기한이면 기한 안이에요 (보여 주기만, 점수 없음)
 *   업무 생성: 카드를 만든 사람. 시각 = 만든 시각. 지운 카드는 행이 없어 빠져요
 *   업무 검증: 완료된 카드를 승인한 사람(tasks.reviewer_id). 시각 = 승인 시각. 담당자도 같이 줘서 본인 승인을 가려요
 *   파일 기여: 검토에서 승인된 파일을 올린 사람. 파일 하나에 한 줄이라 새 버전·이름 바꾸기는 다시 잡히지 않아요
 *   회의 참석: 끝난 회의에 10분 넘게 있었던 사람 (회의 하나에 한 줄). 시각 = 회의 시작
 *   코드 커밋: 팀 저장소 커밋을 한 사람 + 실시간 코딩으로 함께 고친 사람(commit_coauthors). 머지 커밋은 빼요. 시각 = 커밋 시각
 * 점수(1건당 점수, 하루 제한, 본인 승인 0점)는 ContributionService 에서 매겨요.
 */
@Repository
public class ContributionRepository {

    private static final String TASKS = """
            select 'TASK_DONE' as kind, t.assignee_id as user_id, coalesce(t.approved_at, t.completed_at) as at,
                   t.id as task_id, t.number as task_number, t.title as task_title,
                   cast(null as bigint) as file_id, cast(null as varchar) as file_name, cast(null as bigint) as counterpart_id,
                   case when t.due_at is null then null else t.completed_at <= t.due_at end as on_time,
                   cast(null as bigint) as ref_id, cast(null as varchar) as ref_title
              from tasks t
             where t.team_id = ? and t.assignee_id is not null and t.completed_at is not null
            union all
            select 'TASK_CREATED', t.created_by, t.created_at, t.id, t.number, t.title, null, null, null, null, null, null
              from tasks t
             where t.team_id = ? and t.created_by is not null
            union all
            select 'REVIEW', t.reviewer_id, t.approved_at, t.id, t.number, t.title, null, null, t.assignee_id, null, null, null
              from tasks t
             where t.team_id = ? and t.reviewer_id is not null and t.approved_at is not null and t.completed_at is not null
            union all
            select 'MEETING', p.user_id, m.started_at, null, null, null, null, null, null, null, m.id, m.title
              from meetings m
              join meeting_participants p on p.meeting_id = m.id
             where m.team_id = ? and m.started_at is not null and m.ended_at is not null
             group by m.id, m.title, m.started_at, m.ended_at, p.user_id
            having sum(extract(epoch from (least(coalesce(p.left_at, m.ended_at), m.ended_at) - p.joined_at))) >= ?
            union all
            select 'CODE', x.user_id, c.committed_at, lt.id, lt.number, lt.title, null, null, null, null,
                   c.id, split_part(c.message, chr(10), 1)
              from github_commits c
              join github_repos r on r.id = c.repo_id
              join lateral (select c.author_user_id as user_id where c.author_user_id is not null
                            union
                            select ca.user_id from commit_coauthors ca where ca.commit_id = c.id and ca.edited_lines > 0) x on true
              left join lateral (select t.id, t.number, t.title from commit_tasks ct join tasks t on t.id = ct.task_id
                                  where ct.commit_id = c.id order by t.number limit 1) lt on true
             where r.team_id = ? and c.message not like 'Merge %'
            """;

    /** 승인된 파일. 바로가기용 관련 카드는 자동 승인한 카드 → 붙인 카드 → 제출한 카드 순으로 하나 */
    private static final String FILES = """
            union all
            select 'FILE', ef.uploaded_by, ef.reviewed_at, lt.id, lt.number, lt.title, ef.id, ef.name, null, null, null, null
              from (%s) ef
              left join lateral (
                    select t.id, t.number, t.title from tasks t
                     where t.id = coalesce(ef.auto_task_id,
                                           (select min(tf.task_id) from task_files tf where tf.file_id = ef.id),
                                           (select min(e.task_id) from task_event_files x
                                              join task_events e on e.id = x.event_id where x.file_id = ef.id))) lt on true
             where ef.status = 'APPROVED' and ef.uploaded_by is not null and ef.reviewed_at is not null
            """;

    /** 회의는 이만큼(초) 넘게 있어야 참석으로 쳐요 (들어왔다 바로 나간 건 빼요) */
    static final int MEETING_MIN_SECONDS = 600;

    private final JdbcTemplate jdbc;
    private final TableCheck pinnedVersion;

    public ContributionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.pinnedVersion = new TableCheck("orbit.task_event_files.file_version_id", "제출한 버전으로 파일 기여 세기",
                () -> TableCheck.hasColumn(jdbc, "orbit.task_event_files", "file_version_id"), Clock.systemDefaultZone());
    }

    public Optional<ContributionDtos.TeamInfo> findTeam(Long teamId) {
        return jdbc.query("select id, name from teams where id = ?",
                (rs, i) -> new ContributionDtos.TeamInfo(rs.getLong("id"), rs.getString("name")), teamId)
                .stream().findFirst();
    }

    /** 지금 팀원 (이름 순) */
    public List<ContributionDtos.Member> members(Long teamId) {
        return jdbc.query("""
                select u.id, member_name(tm.team_id, u.id) as name
                  from team_members tm
                  join users u on u.id = tm.user_id
                 where tm.team_id = ?
                 order by name, u.id
                """, (rs, i) -> new ContributionDtos.Member(rs.getLong("id"), rs.getString("name")), teamId);
    }

    /** user id → 화면에 보일 이름 (팀을 나간 사람의 이름을 찾을 때) */
    public Map<Long, String> userNames(Long teamId, Collection<Long> userIds) {
        Map<Long, String> names = new HashMap<>();
        if (!userIds.isEmpty()) {
            jdbc.query("select id, member_name(?, id) as name from users where id = any(?)",
                    rs -> {
                        names.put(rs.getLong("id"), rs.getString("name"));
                    }, teamId, userIds.toArray(Long[]::new));
        }
        return names;
    }

    /**
     * since 이후의 활동 (시각 순). since 가 null 이면 전체.
     * withFiles 가 false 면(파일 검토 표가 없으면) 파일 기여는 빼요.
     */
    public List<ContributionDtos.Activity> activities(Long teamId, OffsetDateTime since, boolean withFiles) {
        String sql = "select * from (" + TASKS + (withFiles ? FILES.formatted(FileReviewRepository.effective(pinnedVersion.ready())) : "") + ") a"
                + " where a.user_id is not null and a.at is not null"
                + " and (cast(? as timestamptz) is null or a.at >= cast(? as timestamptz))"
                + " order by a.at, a.kind, a.task_id, a.file_id";
        Object[] args = withFiles
                ? new Object[] {teamId, teamId, teamId, teamId, MEETING_MIN_SECONDS, teamId, teamId, since, since}
                : new Object[] {teamId, teamId, teamId, teamId, MEETING_MIN_SECONDS, teamId, since, since};
        return jdbc.query(sql, (rs, i) -> new ContributionDtos.Activity(
                ContributionDtos.Kind.valueOf(rs.getString("kind")), rs.getLong("user_id"),
                rs.getObject("at", OffsetDateTime.class), rs.getObject("task_id", Long.class),
                rs.getObject("task_number", Integer.class), rs.getString("task_title"),
                rs.getObject("file_id", Long.class), rs.getString("file_name"),
                rs.getObject("counterpart_id", Long.class), rs.getObject("on_time", Boolean.class),
                rs.getObject("ref_id", Long.class), rs.getString("ref_title")), args);
    }
}

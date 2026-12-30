package com.orbit.market.contract;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.market.contract.DevlogDtos.CaseCard;
import com.orbit.market.contract.DevlogDtos.Devlog;
import com.orbit.market.contract.DevlogDtos.Link;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 진행 일지(market.devlogs)와 의뢰인 공개 동의(market.contracts.client_disclosure).
 * AI 초안에 넣을 자료(팀 공간의 할 일·커밋·사진·회의 요약)는 orbit 표에서 읽기만 해요.
 */
@Repository
public class DevlogRepository {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };
    private static final TypeReference<List<Link>> LINKS = new TypeReference<>() {
    };

    private static final String SELECT = """
            select d.*, coalesce(nullif(u.nickname, ''), u.name) as author_name
              from market.devlogs d
              left join orbit.users u on u.id = d.author_id
            """;

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public DevlogRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Fields(LocalDate periodStart, LocalDate periodEnd, String title, String body, String nextPlan,
                         String question, List<String> photos, List<Link> links) {
    }

    // ── 일지 ──────────────────────────────────────────────

    /** sharedOnly: 의뢰인에게는 공유한 것만. 최근 기간이 위로 */
    public List<Devlog> list(long contractId, boolean sharedOnly) {
        return jdbc.query(SELECT + " where d.contract_id = ?" + (sharedOnly ? " and d.status = 'SHARED'" : "")
                + " order by coalesce(d.period_end, d.created_at::date) desc, d.id desc", this::row, contractId);
    }

    public Optional<Devlog> find(long id) {
        return jdbc.query(SELECT + " where d.id = ?", this::row, id).stream().findFirst();
    }

    public long insert(long contractId, long authorId, Fields f, boolean aiDrafted, String aiModel) {
        return jdbc.queryForObject("""
                insert into market.devlogs (contract_id, author_id, period_start, period_end, title, body, next_plan,
                                            question, photos, links, ai_drafted, ai_model)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?) returning id
                """, Long.class, contractId, authorId, f.periodStart(), f.periodEnd(), f.title(), f.body(), f.nextPlan(),
                f.question(), json.writeValueAsString(f.photos()), json.writeValueAsString(f.links()), aiDrafted, aiModel);
    }

    /** 초안을 고쳐요 (올린 글은 updateShared). 고쳤으면 true */
    public boolean update(long id, Fields f) {
        return jdbc.update("""
                update market.devlogs
                   set period_start = ?, period_end = ?, title = ?, body = ?, next_plan = ?, question = ?,
                       photos = ?::jsonb, links = ?::jsonb, updated_at = now()
                 where id = ? and status = 'DRAFT'
                """, f.periodStart(), f.periodEnd(), f.title(), f.body(), f.nextPlan(), f.question(),
                json.writeValueAsString(f.photos()), json.writeValueAsString(f.links()), id) == 1;
    }

    /**
     * 올린 상황 고치기: 지금 단계에 마지막으로 올린 것만. 고치면 의뢰인에게 다시 안 읽은 것으로 보여요 (shared_at 은 그대로, updated_at 으로 "수정됨" 표시).
     * 더 새로 올린 것이 있거나 그 뒤로 단계가 확정됐으면 지난 기록이라 고치지 않아요. 예전 글의 질문은 그대로 둬요
     */
    public boolean updateShared(long id, Fields f) {
        return jdbc.update("""
                update market.devlogs d
                   set title = ?, body = ?, next_plan = ?, photos = ?::jsonb, links = ?::jsonb,
                       read_at = null, updated_at = now()
                 where d.id = ? and d.status = 'SHARED'
                   and not exists (select 1 from market.devlogs n where n.contract_id = d.contract_id and n.status = 'SHARED'
                                    and (n.shared_at, n.id) > (d.shared_at, d.id))
                   and not exists (select 1 from market.milestones m where m.contract_id = d.contract_id
                                    and m.status = 'APPROVED' and m.approved_at >= d.shared_at)
                """, f.title(), f.body(), f.nextPlan(), json.writeValueAsString(f.photos()),
                json.writeValueAsString(f.links()), id) == 1;
    }

    public boolean deleteDraft(long id) {
        return jdbc.update("delete from market.devlogs where id = ? and status = 'DRAFT'", id) == 1;
    }

    public boolean share(long id) {
        return jdbc.update("""
                update market.devlogs set status = 'SHARED', shared_at = now(), updated_at = now()
                 where id = ? and status = 'DRAFT'
                """, id) == 1;
    }

    public void markRead(long id) {
        jdbc.update("update market.devlogs set read_at = now() where id = ? and status = 'SHARED' and read_at is null", id);
    }

    public void answer(long id, String answer) {
        jdbc.update("update market.devlogs set answer = ?, answered_at = now() where id = ?", answer, id);
    }

    /** 마지막으로 쓴 일지의 기간 끝 (다음 초안 기간을 정할 때) */
    public Optional<LocalDate> lastPeriodEnd(long contractId) {
        return jdbc.queryForList("select max(period_end) from market.devlogs where contract_id = ?", LocalDate.class,
                contractId).stream().filter(java.util.Objects::nonNull).findFirst();
    }

    // ── 공개 동의 ──────────────────────────────────────────

    public record Disclosure(String value, OffsetDateTime at) {
    }

    public Disclosure disclosure(long contractId) {
        return jdbc.queryForObject("select client_disclosure, client_disclosure_at from market.contracts where id = ?",
                (rs, i) -> new Disclosure(rs.getString(1), rs.getObject(2, OffsetDateTime.class)), contractId);
    }

    public void setDisclosure(long contractId, String value) {
        jdbc.update("update market.contracts set client_disclosure = ?, client_disclosure_at = now(), updated_at = now() "
                + "where id = ?", value, contractId);
    }

    /** 마지막으로 의뢰인에게 공유한 일지 때 (없으면 null) */
    public OffsetDateTime lastSharedAt(long contractId) {
        return jdbc.queryForObject("select max(shared_at) from market.devlogs where contract_id = ? and status = 'SHARED'",
                OffsetDateTime.class, contractId);
    }

    // ── 끝난 외주 사례 ──────────────────────────────────────

    /** 공유한 진행 일지 수 (이 프로필로 맡은 외주 전체) */
    public int sharedCount(long profileId) {
        Integer n = jdbc.queryForObject("""
                select count(*) from market.devlogs d join market.contracts c on c.id = d.contract_id
                 where c.profile_id = ? and d.status = 'SHARED'
                """, Integer.class, profileId);
        return n == null ? 0 : n;
    }

    /** 의뢰인이 공개에 동의한 끝난 외주 (최근에 끝난 것부터) */
    public List<CaseCard> cases(long profileId) {
        return jdbc.query("""
                select c.id, c.title, c.client_disclosure, c.started_at, c.completed_at,
                       coalesce(r.category, s.category) as category,
                       (select count(*) from market.devlogs d where d.contract_id = c.id and d.status = 'SHARED') as logs,
                       (select v.rating from market.reviews v where v.contract_id = c.id and not v.hidden) as rating,
                       (select d.photos ->> 0 from market.devlogs d
                         where d.contract_id = c.id and d.status = 'SHARED' and jsonb_array_length(d.photos) > 0
                           and d.shared_at <= greatest(c.completed_at, c.client_disclosure_at)
                         order by d.shared_at desc, d.id desc limit 1) as cover
                  from market.contracts c
                  left join market.client_requests r on r.id = c.request_id
                  left join market.service_packages k on k.id = c.package_id
                  left join market.services s on s.id = k.service_id
                 where c.profile_id = ? and c.status = 'COMPLETED' and c.client_disclosure <> 'NONE'
                 order by c.completed_at desc nulls last, c.id desc
                 limit 30
                """, (rs, i) -> new CaseCard(rs.getLong("id"), rs.getString("title"), rs.getString("category"),
                rs.getString("client_disclosure"), date(rs, "started_at"), date(rs, "completed_at"), rs.getInt("logs"),
                (Integer) rs.getObject("rating"), rs.getString("cover")), profileId);
    }

    public record CaseRow(long contractId, long profileId, String title, String category, String disclosure,
                          String status, LocalDate startedOn, LocalDate completedOn, int stepsApproved, int stepsTotal) {
    }

    public Optional<CaseRow> caseRow(long contractId) {
        return jdbc.query("""
                select c.id, c.profile_id, c.title, c.client_disclosure, c.status, c.started_at, c.completed_at,
                       coalesce(r.category, s.category) as category,
                       (select count(*) from market.milestones m where m.contract_id = c.id and m.status = 'APPROVED') as ok,
                       (select count(*) from market.milestones m where m.contract_id = c.id) as steps
                  from market.contracts c
                  left join market.client_requests r on r.id = c.request_id
                  left join market.service_packages k on k.id = c.package_id
                  left join market.services s on s.id = k.service_id
                 where c.id = ?
                """, (rs, i) -> new CaseRow(rs.getLong("id"), rs.getLong("profile_id"), rs.getString("title"),
                rs.getString("category"), rs.getString("client_disclosure"), rs.getString("status"),
                date(rs, "started_at"), date(rs, "completed_at"), rs.getInt("ok"), rs.getInt("steps")), contractId)
                .stream().findFirst();
    }

    /**
     * 사례에 보일 사진: 마지막으로 올린 사진들 (6장까지).
     * 의뢰인이 허락한 뒤에 새로 올린 사진은 의뢰인이 보고 허락한 게 아니라서 넣지 않아요.
     */
    public List<String> casePhotos(long contractId) {
        return jdbc.query("""
                select d.photos from market.devlogs d join market.contracts c on c.id = d.contract_id
                 where d.contract_id = ? and d.status = 'SHARED' and jsonb_array_length(d.photos) > 0
                   and d.shared_at <= greatest(c.completed_at, c.client_disclosure_at)
                 order by d.shared_at desc, d.id desc limit 1
                """, (rs, i) -> strings(rs.getString("photos")), contractId)
                .stream().findFirst().orElse(List.of()).stream().limit(6).toList();
    }

    // ── AI 초안에 넣을 자료 (팀 공간, 읽기만) ─────────────────────

    /** 기간 안에 끝낸 할 일 카드 제목 */
    public List<String> doneTasks(long teamId, LocalDate from, LocalDate to) {
        return jdbc.queryForList("""
                select title from orbit.tasks
                 where team_id = ? and completed_at >= ?::date and completed_at < (?::date + 1)
                 order by completed_at limit 30
                """, String.class, teamId, from, to);
    }

    /** 아직 안 끝난 카드 (마감 가까운 것부터) */
    public List<String> openTasks(long teamId) {
        return jdbc.queryForList("""
                select title from orbit.tasks
                 where team_id = ? and completed_at is null
                 order by due_at nulls last, number limit 10
                """, String.class, teamId);
    }

    public int[] taskCounts(long teamId) {
        return jdbc.queryForObject("""
                select count(*), count(*) filter (where completed_at is not null) from orbit.tasks where team_id = ?
                """, (rs, i) -> new int[] {rs.getInt(1), rs.getInt(2)}, teamId);
    }

    /** 기간 안의 커밋 메시지 첫 줄 (근거로만 써요, 최대 50개) */
    public List<String> commits(long teamId, LocalDate from, LocalDate to) {
        return jdbc.queryForList("""
                select split_part(c.message, E'\\n', 1) from orbit.github_commits c
                  join orbit.github_repos r on r.id = c.repo_id
                 where r.team_id = ? and c.committed_at >= ?::date and c.committed_at < (?::date + 1)
                 order by c.committed_at desc limit 50
                """, String.class, teamId, from, to);
    }

    /** 기간 안에 팀 클라우드에 올린 그림 파일 이름 (화면 사진 후보) */
    public List<String> images(long teamId, LocalDate from, LocalDate to) {
        return jdbc.queryForList("""
                select name from orbit.files
                 where team_id = ? and deleted_at is null and created_at >= ?::date and created_at < (?::date + 1)
                   and lower(name) ~ '\\.(png|jpe?g|gif|webp|svg)$'
                 order by created_at desc limit 10
                """, String.class, teamId, from, to);
    }

    /** 기간 안의 회의록 요약 (원문은 넣지 않아요) */
    public List<String> minutes(long teamId, LocalDate from, LocalDate to) {
        return jdbc.queryForList("""
                select left(mm.summary::text, 1500) from orbit.meeting_minutes mm
                  join orbit.meetings m on m.id = mm.meeting_id
                 where m.team_id = ? and mm.summary is not null
                   and mm.created_at >= ?::date and mm.created_at < (?::date + 1)
                 order by mm.created_at desc limit 2
                """, String.class, teamId, from, to);
    }

    // ── 도우미 ──────────────────────────────────────────────

    private Devlog row(ResultSet rs, int i) throws SQLException {
        return new Devlog(rs.getLong("id"), rs.getLong("contract_id"), rs.getLong("author_id"), rs.getString("author_name"),
                rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
                rs.getString("title"), rs.getString("body"), rs.getString("next_plan"), rs.getString("question"),
                strings(rs.getString("photos")), links(rs.getString("links")), rs.getBoolean("ai_drafted"),
                rs.getString("status"), rs.getObject("shared_at", OffsetDateTime.class),
                rs.getObject("read_at", OffsetDateTime.class), rs.getString("answer"),
                rs.getObject("answered_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private List<String> strings(String raw) {
        return raw == null ? List.of() : json.readValue(raw, STRINGS);
    }

    private List<Link> links(String raw) {
        return raw == null ? List.of() : json.readValue(raw, LINKS);
    }

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.atZoneSameInstant(java.time.ZoneId.of("Asia/Seoul")).toLocalDate();
    }
}

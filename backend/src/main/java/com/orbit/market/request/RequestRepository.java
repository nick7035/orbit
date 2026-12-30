package com.orbit.market.request;

import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.orbit.market.common.MarketAccess;
import com.orbit.market.common.MarketAccess.ProfileBrief;
import com.orbit.market.common.MarketCodes;
import com.orbit.market.common.MilestonePlan;
import com.orbit.market.common.MilestonePlan.Step;
import com.orbit.market.request.RequestDtos.ApplicationView;
import com.orbit.market.request.RequestDtos.AttachmentView;
import com.orbit.market.request.RequestDtos.BriefItem;
import com.orbit.market.request.RequestDtos.InviteCandidate;
import com.orbit.market.request.RequestDtos.MyApplication;
import com.orbit.market.request.RequestDtos.ProfileStats;
import com.orbit.market.request.RequestDtos.RequestSummary;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** client_requests · request_attachments · request_invites · request_applications 읽고 쓰기 (V27) */
@Repository
public class RequestRepository {

    /** 의뢰 저장 값 (검사를 마친 뒤) */
    /** recruitUntil: 모집 마감일, recruitAuto: 의뢰인이 정하지 않아 알아서 잡은 날, workDays: 희망 작업 기간(일, null 이면 협의) */
    public record RequestValues(String category, String title, String description, LocalDate recruitUntil,
                                boolean recruitAuto, Integer workDays, String[] deliverables, String budgetType, Integer budgetMin,
                                Integer budgetMax, String scope, String coverUrl,
                                /** null 이면 고칠 때 전에 있던 것을 그대로 */ String briefJson, String[] skills) {
    }

    /** 의뢰 한 줄 (권한 확인·결정용) */
    public record RequestRow(long id, long clientId, String title, String description, String category,
                             Integer budgetMin, Integer budgetMax, LocalDate recruitUntil, boolean recruitAuto, Integer workDays,
                             String[] deliverables, String scope, String status) {
    }

    /** 지원 한 줄 (결정·취소용) */
    public record ApplicationRow(long id, long requestId, long profileId, int price, int days, int revisions,
                                 String milestonesJson, String status, String message) {
    }

    public record AttachmentRow(long id, long requestId, String name, String storageKey, long sizeBytes,
                                String mimeType) {
    }

    private static final String SUMMARY_SELECT = """
            select r.id, r.title, r.category, r.budget_type, r.budget_min, r.budget_max, r.scope, r.status,
                   r.recruit_until, r.recruit_auto, r.work_days, r.deliverables, r.created_at, coalesce(nullif(cu.nickname, ''), cu.name) as client_name,
                   -- 옛 외부 주소는 방문자 추적에 쓰일 수 있어서 빼요
                   case when cu.avatar_url like '/api/users/avatars/%' or cu.avatar_url like '/avatars/%' then cu.avatar_url end as client_avatar,
                   (select count(*) from request_applications a
                     where a.request_id = r.id and a.status <> 'WITHDRAWN')::int as application_count,
                   r.cover_url, r.view_count, r.brief::text as brief, r.skills,
                   -- 의뢰 화면의 외주 상태: 살아 있는(취소 아닌) 외주를 먼저 봐요 (contractOf 와 같은 외주를 가리키게)
                   (select c.status from contracts c where c.request_id = r.id
                     order by (c.status <> 'CANCELLED') desc, c.id desc limit 1) as contract_status,
                   -- 목록 카드의 한 줄 설명: AI 요약이 있으면 그 한 줄, 없으면 본문 앞부분
                   coalesce(nullif(r.ai_summary -> 'result' ->> 'oneLine', ''),
                            left(regexp_replace(r.description, '\s+', ' ', 'g'), 140)) as excerpt
              from client_requests r
              left join users cu on cu.id = r.client_id
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<BriefItem>> BRIEF = new TypeReference<>() {
    };

    private static final RowMapper<RequestSummary> SUMMARY = (rs, i) -> new RequestSummary(
            rs.getLong("id"), rs.getString("title"), rs.getString("category"), rs.getString("budget_type"),
            rs.getObject("budget_min", Integer.class), rs.getObject("budget_max", Integer.class),
            rs.getString("scope"), rs.getString("status"), rs.getObject("recruit_until", LocalDate.class),
            rs.getBoolean("recruit_auto"), rs.getObject("work_days", Integer.class), List.of(strings(rs, "deliverables")), rs.getInt("application_count"), rs.getString("client_name"),
            rs.getObject("created_at", OffsetDateTime.class), rs.getString("cover_url"), rs.getString("contract_status"),
            rs.getString("excerpt"), rs.getLong("view_count"), rs.getString("client_avatar"),
            JSON.readValue(rs.getString("brief"), BRIEF), List.of(strings(rs, "skills")));

    private static final RowMapper<RequestRow> ROW = (rs, i) -> new RequestRow(
            rs.getLong("id"), rs.getLong("client_id"), rs.getString("title"), rs.getString("description"),
            rs.getString("category"), rs.getObject("budget_min", Integer.class),
            rs.getObject("budget_max", Integer.class), rs.getObject("recruit_until", LocalDate.class),
            rs.getBoolean("recruit_auto"), rs.getObject("work_days", Integer.class), strings(rs, "deliverables"), rs.getString("scope"),
            rs.getString("status"));

    private static final RowMapper<ApplicationRow> APP_ROW = (rs, i) -> new ApplicationRow(
            rs.getLong("id"), rs.getLong("request_id"), rs.getLong("profile_id"), rs.getInt("price"),
            rs.getInt("days"), rs.getInt("revisions"), rs.getString("milestones"), rs.getString("status"),
            rs.getString("message"));

    private final JdbcTemplate jdbc;

    /** 외주가 이만큼 쌓여야 외주 금액으로 계산해요. 적으면 한두 건의 금액이 그대로 보여요 */
    private static final int HINT_CONTRACTS = 3;

    /**
     * 예산·기간 참고값. category 가 null 이면 '기타'(분야를 고르지 않은 것)예요. 금액은 1,000원 단위로 반올림해요.
     * 외주: 취소 빼고, 분야는 의뢰(client_requests) 또는 서비스(services) 에서. 기간은 고른 지원 · 상품의 일 수.
     * 서비스: 공개한 프로필이 판매 중인 서비스의 패키지 가격과 기간 (쉬는 사람 것은 빼요).
     */
    public RequestDtos.BudgetHint budgetHint(String category) {
        return jdbc.queryForObject("""
                with deals as (
                    select c.total_amount as amount, coalesce(ra.days, sp.days) as days
                      from contracts c
                      left join client_requests r on r.id = c.request_id
                      left join request_applications ra on ra.id = c.application_id
                      left join service_packages sp on sp.id = c.package_id
                      left join services s on s.id = sp.service_id
                     where c.status <> 'CANCELLED' and c.total_amount > 0
                       and nullif(coalesce(r.category, s.category), '') is not distinct from ?::text
                ), packs as (
                    select s.id as service_id, sp.price as amount, sp.days
                      from services s
                      join service_packages sp on sp.service_id = s.id
                      join market_profiles p on p.id = s.profile_id and p.is_public and p.available
                     where s.status = 'PUBLISHED' and sp.price > 0
                       and nullif(s.category, '') is not distinct from ?::text
                ), counts as (
                    select (select count(*) from deals) as deals, (select count(distinct service_id) from packs) as packs
                ), basis as (
                    select case when deals >= ? then 'CONTRACT' when packs > 0 then 'SERVICE' end as kind,
                           case when deals >= ? then deals else packs end as n
                      from counts
                ), used as (
                    select amount, days from deals where (select kind from basis) = 'CONTRACT'
                    union all
                    select amount, days from packs where (select kind from basis) = 'SERVICE'
                ), asks as (
                    select case when budget_type = 'FIXED' then budget_min
                                else (budget_min + coalesce(budget_max, budget_min)) / 2 end as budget,
                           work_days
                      from client_requests
                     where deleted_at is null and budget_type <> 'QUOTE' and budget_min is not null
                       and nullif(category, '') is not distinct from ?::text
                )
                select (select kind from basis) as basis, (select n from basis) as n,
                       (select round(percentile_cont(0.25) within group (order by amount) / 1000) * 1000 from used) as lo,
                       (select round(percentile_cont(0.5) within group (order by amount) / 1000) * 1000 from used) as mid,
                       (select round(percentile_cont(0.75) within group (order by amount) / 1000) * 1000 from used) as hi,
                       (select round(percentile_cont(0.5) within group (order by days)) from used where days is not null) as days,
                       (select count(*) from asks) as rn,
                       (select round(percentile_cont(0.5) within group (order by budget) / 1000) * 1000 from asks) as budget,
                       (select round(percentile_cont(0.5) within group (order by work_days)) from asks where work_days is not null) as wd
                """, (rs, i) -> new RequestDtos.BudgetHint(category, rs.getString("basis"), rs.getInt("n"),
                intOrNull(rs, "lo"), intOrNull(rs, "mid"), intOrNull(rs, "hi"), intOrNull(rs, "days"), rs.getInt("rn"),
                intOrNull(rs, "budget"), intOrNull(rs, "wd")),
                category, category, HINT_CONTRACTS, HINT_CONTRACTS, category);
    }

    private static Integer intOrNull(ResultSet rs, String col) throws SQLException {
        java.math.BigDecimal v = rs.getBigDecimal(col);
        return v == null ? null : v.intValue();
    }
    private final MilestonePlan plan;

    public RequestRepository(JdbcTemplate jdbc, MilestonePlan plan) {
        this.jdbc = jdbc;
        this.plan = plan;
    }

    // ── 의뢰 ─────────────────────────────────────────────

    public long insert(long clientId, RequestValues v) {
        return jdbc.queryForObject("""
                insert into client_requests (client_id, category, title, description, recruit_until, recruit_auto, work_days, deliverables,
                                             budget_type, budget_min, budget_max, scope, cover_url, brief, skills)
                values (?, ?, ?, ?, ?, ?, ?, ?::text[], ?, ?, ?, ?, ?, coalesce(?::jsonb, '[]'::jsonb), coalesce(?::varchar[], '{}'))
                returning id
                """, Long.class, clientId, v.category(), v.title(), v.description(), date(v.recruitUntil()),
                v.recruitAuto(), v.workDays(), v.deliverables(), v.budgetType(), v.budgetMin(), v.budgetMax(), v.scope(), v.coverUrl(),
                v.briefJson(), v.skills());
    }

    public void update(long requestId, RequestValues v) {
        jdbc.update("""
                update client_requests
                   set category = ?, title = ?, description = ?, recruit_until = ?, recruit_auto = ?, work_days = ?, deliverables = ?::text[],
                       budget_type = ?, budget_min = ?, budget_max = ?, scope = ?, cover_url = ?, updated_at = now(),
                       brief = coalesce(?::jsonb, brief), skills = coalesce(?::varchar[], skills),
                       recruit_notified_at = case when recruit_until is not distinct from ?::date then recruit_notified_at end,
                       recruit_remind_at = case when recruit_until is not distinct from ?::date then recruit_remind_at end
                 where id = ?
                """, v.category(), v.title(), v.description(), date(v.recruitUntil()), v.recruitAuto(), v.workDays(), v.deliverables(),
                v.budgetType(), v.budgetMin(), v.budgetMax(), v.scope(), v.coverUrl(), v.briefJson(), v.skills(), date(v.recruitUntil()),
                date(v.recruitUntil()), requestId);
    }

    /** 다시 모집: 모집 마감일이 지났으면 마감일 없는 의뢰로 바꿔 오늘부터 days 일 더 받아요 */
    public void extendRecruitIfEnded(long requestId, int days) {
        jdbc.update("""
                update client_requests
                   set recruit_until = current_date + ?, recruit_auto = true, recruit_notified_at = null, recruit_remind_at = null
                 where id = ? and (recruit_until is null or recruit_until < current_date)
                """, days, requestId);
    }

    /** 더 받기: 마감일을 정하지 않은 의뢰를 오늘부터 days 일 뒤까지 (여러 번 눌러도 그 이상 늘지 않아요) */
    public void extendRecruit(long requestId, int days) {
        jdbc.update("""
                update client_requests
                   set recruit_until = current_date + ?, recruit_notified_at = null, recruit_remind_at = null, updated_at = now()
                 where id = ? and recruit_auto
                """, days, requestId);
    }

    /** 마감일을 정하지 않은 의뢰 중 days 일 안에 알아서 끝나는데, 아직 미리 알리지 않은 의뢰 */
    public List<RequestRow> recruitEndingToRemind(int days, int limit) {
        return jdbc.query("""
                select * from client_requests r
                 where r.status = 'OPEN' and r.deleted_at is null and r.recruit_auto
                   and r.recruit_until between current_date and current_date + ? and r.recruit_remind_at is null
                 order by r.recruit_until, r.id
                 limit ?
                """, ROW, days, limit);
    }

    /** 미리 알렸다고 적어요. 다른 서버가 먼저 적었으면 false */
    public boolean markRecruitReminded(long requestId) {
        return jdbc.update("update client_requests set recruit_remind_at = now() where id = ? and recruit_remind_at is null",
                requestId) == 1;
    }

    /** 살아 있는 지원 수 (취소한 지원 빼고) */
    public int countApplications(long requestId) {
        Integer n = jdbc.queryForObject("select count(*) from request_applications where request_id = ? and status <> 'WITHDRAWN'",
                Integer.class, requestId);
        return n == null ? 0 : n;
    }

    /** 모집 마감일이 지났는데 아직 모집 중이고, 의뢰인에게 알리지 않은 의뢰 */
    public List<RequestRow> recruitEndedToNotify(int limit) {
        return jdbc.query("""
                select * from client_requests r
                 where r.status = 'OPEN' and r.deleted_at is null
                   and r.recruit_until < current_date and r.recruit_notified_at is null
                 order by r.recruit_until, r.id
                 limit ?
                """, ROW, limit);
    }

    /** 알렸다고 적어요. 다른 서버가 먼저 적었으면 false */
    public boolean markRecruitNotified(long requestId) {
        return jdbc.update("update client_requests set recruit_notified_at = now() where id = ? and recruit_notified_at is null",
                requestId) == 1;
    }

    /** 이 의뢰로 만든 외주 중 아직 살아 있는 것(취소 아님)이 있는지 */
    public boolean hasLiveContract(long requestId) {
        Boolean ok = jdbc.queryForObject(
                "select exists (select 1 from contracts where request_id = ? and status <> 'CANCELLED')",
                Boolean.class, requestId);
        return Boolean.TRUE.equals(ok);
    }

    /** 의뢰를 지우기 전에: 저장소에서도 지울 첨부 위치 */
    public List<String> attachmentKeys(long requestId) {
        return jdbc.queryForList("select storage_key from request_attachments where request_id = ?", String.class,
                requestId);
    }

    /** 아직 결과를 못 받은 지원(대기·보류)의 프로필 (의뢰를 지울 때 알려 줘요) */
    public List<Long> undecidedApplicants(long requestId) {
        return jdbc.queryForList("select profile_id from request_applications where request_id = ?"
                + " and status in ('PENDING', 'ON_HOLD')", Long.class, requestId);
    }

    /**
     * 의뢰 지우기. 지원·초대·첨부는 함께 지워지고, 대화방·의뢰함은 의뢰 칸만 비워져요.
     * 외주(계약, 취소된 것이라도)가 가리키는 의뢰는 지울 수 없어서(contracts_source_ref_check) 숨기기만 해요 (V40 deleted_at).
     */
    public void delete(long requestId) {
        jdbc.update("update studio_inbox set status = 'ARCHIVED', updated_at = now()"
                + " where request_id = ? and status <> 'ACCEPTED'", requestId);
        Boolean referenced = jdbc.queryForObject("select exists (select 1 from contracts where request_id = ?)",
                Boolean.class, requestId);
        if (Boolean.TRUE.equals(referenced)) {
            jdbc.update("delete from request_applications where request_id = ? and status in ('PENDING', 'ON_HOLD')",
                    requestId);
            jdbc.update("delete from request_attachments where request_id = ?", requestId);
            jdbc.update("update client_requests set deleted_at = now(), updated_at = now() where id = ?", requestId);
        } else {
            jdbc.update("delete from client_requests where id = ?", requestId);
        }
    }

    public Optional<RequestRow> find(long requestId) {
        return jdbc.query("select * from client_requests where id = ? and deleted_at is null", ROW, requestId).stream().findFirst();
    }

    /** 결정할 때 다른 사람이 동시에 바꾸지 못하게 잠가요 */
    public Optional<RequestRow> findForUpdate(long requestId) {
        return jdbc.query("select * from client_requests where id = ? and deleted_at is null for update", ROW, requestId)
                .stream().findFirst();
    }

    public Optional<RequestSummary> summary(long requestId) {
        return jdbc.query(SUMMARY_SELECT + " where r.id = ? and r.deleted_at is null", SUMMARY, requestId).stream().findFirst();
    }

    public void setStatus(long requestId, String status) {
        jdbc.update("""
                update client_requests set status = ?, updated_at = now(),
                       closed_at = case when ? = 'OPEN' then null else coalesce(closed_at, now()) end
                 where id = ?
                """, status, status, requestId);
    }

    /**
     * 공개 의뢰 목록: OPEN 만, 최신순. "초대한 팀만" 의뢰는 초대받은 프로필의 팀원에게만 보여요.
     */
    /**
     * 의뢰 찾기 거르기 (모두 선택, 비면 전부).
     *
     * @param budget LT50(50만 미만) · B50_200 · B200_500 · GT500(500만 이상) · QUOTE(견적 받기). 범위 예산은 위쪽 값으로 봐요
     * @param due    WEEK(7일 안 마감) · MONTH(30일 안)
     * @param scope  VERIFIED_ONLY(인증 팀·전문가만)
     * @param fresh  NEW(7일 안에 올라온 것) · NO_APPLY(아직 지원 없음)
     */
    public record OpenFilter(String category, String q, String budget, String due, String scope, String fresh) {
    }

    /** OPEN_WHERE 뒤에 붙는 거르기 조건과 값 */
    private static String extraWhere(OpenFilter f, List<Object> args) {
        StringBuilder sb = new StringBuilder();
        String upper = "coalesce(r.budget_max, r.budget_min)";
        switch (f.budget() == null ? "" : f.budget()) {
            case "LT50" -> sb.append(" and r.budget_type <> 'QUOTE' and ").append(upper).append(" < 500000");
            case "B50_200" -> sb.append(" and r.budget_type <> 'QUOTE' and ").append(upper).append(" between 500000 and 2000000");
            case "B200_500" -> sb.append(" and r.budget_type <> 'QUOTE' and ").append(upper).append(" > 2000000 and ").append(upper).append(" <= 5000000");
            case "GT500" -> sb.append(" and r.budget_type <> 'QUOTE' and ").append(upper).append(" > 5000000");
            case "QUOTE" -> sb.append(" and r.budget_type = 'QUOTE'");
            default -> { }
        }
        switch (f.due() == null ? "" : f.due()) {
            case "WEEK" -> sb.append(" and not r.recruit_auto and r.recruit_until between current_date and current_date + 7");
            case "MONTH" -> sb.append(" and not r.recruit_auto and r.recruit_until between current_date and current_date + 30");
            default -> { }
        }
        if ("VERIFIED_ONLY".equals(f.scope())) {
            sb.append(" and r.scope = 'VERIFIED_ONLY'");
        }
        switch (f.fresh() == null ? "" : f.fresh()) {
            case "NEW" -> sb.append(" and r.created_at >= now() - interval '7 days'");
            case "NO_APPLY" -> sb.append(" and not exists (select 1 from request_applications na where na.request_id = r.id and na.status <> 'WITHDRAWN')");
            default -> { }
        }
        return sb.toString();
    }

    public List<RequestSummary> listOpen(long userId, OpenFilter f, String sort, int limit, int offset) {
        List<Object> args = openArgs(userId, f);
        String extra = extraWhere(f, args);
        // 정렬: latest 최신 / due 마감 임박(마감일을 정하지 않은 건 뒤로) / budget 예산 높은 순(견적 받기는 뒤로)
        String order = switch (sort == null ? "" : sort) {
            case "due" -> " order by r.recruit_auto, r.recruit_until asc nulls last, r.created_at desc, r.id desc";
            case "budget" -> " order by coalesce(r.budget_max, r.budget_min) desc nulls last, r.created_at desc, r.id desc";
            default -> " order by r.created_at desc, r.id desc";
        };
        args.add(limit);
        args.add(offset);
        return jdbc.query(SUMMARY_SELECT + OPEN_WHERE + extra + order + " limit ? offset ?", SUMMARY, args.toArray());
    }

    /** 공개 의뢰 수 (listOpen 과 같은 조건, 페이지 번호용) */
    public long countOpen(long userId, OpenFilter f) {
        List<Object> args = openArgs(userId, f);
        String extra = extraWhere(f, args);
        Long n = jdbc.queryForObject("select count(*) from client_requests r " + OPEN_WHERE + extra, Long.class, args.toArray());
        return n == null ? 0 : n;
    }

    /** OPEN_WHERE 의 ? 자리에 순서대로 들어가는 값 */
    private static List<Object> openArgs(long userId, OpenFilter f) {
        String like = likeOf(f.q());
        String[] named = f.q() == null ? new String[0] : MarketCodes.Category.matching(f.q()); // 분야 이름으로도 찾아요
        return new java.util.ArrayList<>(java.util.Arrays.asList(
                new Object[] {f.category(), f.category(), like, like, like, named, userId, userId, userId}));
    }

    private static String likeOf(String q) {
        return q == null ? null : "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static final String OPEN_WHERE = """
                 where r.status = 'OPEN' and r.deleted_at is null
                   and (r.recruit_until is null or r.recruit_until >= current_date)
                   and (?::varchar is null or coalesce(r.category, 'NONE') = ?)
                   and (?::varchar is null or r.title ilike ? or r.description ilike ? or r.category = any (?::text[]))
                   and (r.scope <> 'INVITED_ONLY' or r.client_id = ? or exists (
                        select 1 from request_invites ri join market_profiles p on p.id = ri.profile_id
                         where ri.request_id = r.id and """ + MarketAccess.MEMBER_OF_PROFILE + "))";

    /** 이 번호들 중 이 사람이 볼 수 있는 의뢰 (찜 목록). RequestService.requireVisible 과 같은 기준이에요 */
    public List<RequestSummary> visibleByIds(long userId, List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query(SUMMARY_SELECT + """
                 where r.id = any (?::bigint[]) and r.deleted_at is null
                   and (r.client_id = ? or (r.status = 'OPEN' and r.scope <> 'INVITED_ONLY') or exists (
                        select 1 from market_profiles p
                         where (p.id in (select ri.profile_id from request_invites ri where ri.request_id = r.id)
                                or p.id in (select ra.profile_id from request_applications ra where ra.request_id = r.id))
                           and """ + MarketAccess.MEMBER_OF_PROFILE + "))",
                SUMMARY, ids.toArray(Long[]::new), userId, userId, userId);
    }

    public List<RequestSummary> listMine(long clientId) {
        return jdbc.query(SUMMARY_SELECT + " where r.client_id = ? and r.deleted_at is null order by r.created_at desc, r.id desc",
                SUMMARY, clientId);
    }

    /** 이 사람이 이 의뢰에 지원했거나 초대받은 프로필의 멤버인지 (모집이 끝나도 볼 수 있게) */
    public boolean isInvolved(long requestId, long userId) {
        Boolean ok = jdbc.queryForObject("""
                select exists (
                    select 1 from market_profiles p
                     where (p.id in (select profile_id from request_invites where request_id = ?)
                            or p.id in (select profile_id from request_applications where request_id = ?))
                       and """ + MarketAccess.MEMBER_OF_PROFILE + ")",
                Boolean.class, requestId, requestId, userId, userId);
        return Boolean.TRUE.equals(ok);
    }

    /** 이 의뢰로 만들어진 계약 (결정 뒤) */
    public Optional<Long> contractOf(long requestId) {
        return jdbc.queryForList("select id from contracts where request_id = ? and source = 'REQUEST' and status <> 'CANCELLED' order by id desc limit 1",
                Long.class, requestId).stream().findFirst();
    }

    // ── 첨부 ─────────────────────────────────────────────

    public long insertAttachment(long requestId, String name, String storageKey, long size, String mime) {
        return jdbc.queryForObject("""
                insert into request_attachments (request_id, name, storage_key, size_bytes, mime_type)
                values (?, ?, ?, ?, ?) returning id
                """, Long.class, requestId, name, storageKey, size, mime);
    }

    public List<AttachmentView> attachments(long requestId) {
        return jdbc.query("""
                select id, name, size_bytes, mime_type, created_at from request_attachments
                 where request_id = ? order by id
                """, (rs, i) -> new AttachmentView(rs.getLong("id"), rs.getString("name"), rs.getLong("size_bytes"),
                rs.getString("mime_type"), rs.getObject("created_at", OffsetDateTime.class)), requestId);
    }

    public Optional<AttachmentRow> attachment(long attachmentId) {
        return jdbc.query("select * from request_attachments where id = ?",
                (rs, i) -> new AttachmentRow(rs.getLong("id"), rs.getLong("request_id"), rs.getString("name"),
                        rs.getString("storage_key"), rs.getLong("size_bytes"), rs.getString("mime_type")),
                attachmentId).stream().findFirst();
    }

    public void deleteAttachment(long attachmentId) {
        jdbc.update("delete from request_attachments where id = ?", attachmentId);
    }

    // ── 초대 ─────────────────────────────────────────────

    /** 초대 대상을 이 목록으로 맞춰요. 새로 초대된 프로필 id 를 돌려줘요 */
    public List<Long> replaceInvites(long requestId, List<Long> profileIds) {
        List<Long> before = jdbc.queryForList("select profile_id from request_invites where request_id = ?",
                Long.class, requestId);
        jdbc.update("delete from request_invites where request_id = ? and not (profile_id = any (?::bigint[]))",
                requestId, profileIds.toArray(Long[]::new));
        for (Long id : profileIds) {
            jdbc.update("insert into request_invites (request_id, profile_id) values (?, ?) on conflict do nothing",
                    requestId, id);
        }
        return profileIds.stream().filter(id -> !before.contains(id)).toList();
    }

    public List<ProfileBrief> invites(long requestId) {
        return jdbc.query("select " + MarketAccess.PROFILE_SELECT + " from request_invites ri"
                        + " join market_profiles p on p.id = ri.profile_id " + MarketAccess.PROFILE_JOIN
                        + " where ri.request_id = ? order by ri.invited_at",
                MarketAccess.PROFILE_MAPPER, requestId);
    }

    /** 이메일 주인(가입한 사람)의 id. 대소문자는 가리지 않아요 */
    public Optional<Long> userIdByEmail(String email) {
        return jdbc.queryForList("select id from users where lower(email) = lower(?)", Long.class, email)
                .stream().findFirst();
    }

    /** 이 사람이 의뢰를 받을 프로필: 개인 프로필 먼저, 없으면 팀장으로 있는 팀 프로필 */
    public Optional<Long> inviteProfileOf(long userId) {
        return jdbc.queryForList("""
                select p.id from market_profiles p
                  left join team_members tm on tm.team_id = p.team_id and tm.user_id = ?
                 where p.user_id = ? or (p.owner_type = 'TEAM' and tm.role = 'LEADER')
                 order by (p.owner_type = 'USER') desc, p.id
                 limit 1
                """, Long.class, userId, userId).stream().findFirst();
    }

    /** 초대 한 곳 더하기 (이미 있으면 그대로). 새로 들어갔으면 true */
    public boolean addInvite(long requestId, long profileId) {
        return jdbc.update("insert into request_invites (request_id, profile_id) values (?, ?) on conflict do nothing",
                requestId, profileId) > 0;
    }

    public boolean isInvited(long requestId, long profileId) {
        Boolean ok = jdbc.queryForObject(
                "select exists (select 1 from request_invites where request_id = ? and profile_id = ?)",
                Boolean.class, requestId, profileId);
        return Boolean.TRUE.equals(ok);
    }

    /** 있는 프로필 id 만 골라요 */
    public List<Long> existingProfiles(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.queryForList("select id from market_profiles where id = any (?::bigint[])", Long.class,
                (Object) ids.toArray(Long[]::new));
    }

    /** 목록에서 골라 초대할 수 있는 프로필: 의뢰를 받는 공개 프로필이거나, 이 의뢰에 이미 초대해 둔 프로필 */
    public List<Long> invitableProfiles(List<Long> ids, long requestId) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.queryForList("select id from market_profiles where id = any (?::bigint[])"
                        + " and ((is_public and available) or id in (select profile_id from request_invites where request_id = ?))",
                Long.class, (Object) ids.toArray(Long[]::new), requestId);
    }

    /** 초대할 프로필 찾기: 의뢰를 받는 공개 프로필 중 이름에 q 가 들어간 것 */
    public List<InviteCandidate> searchProfiles(String q, int limit) {
        String like = "%" + (q == null ? "" : q.trim().replace("%", "\\%").replace("_", "\\_")) + "%";
        return jdbc.query("select " + MarketAccess.PROFILE_SELECT + ", coalesce(s.verified_projects, 0)::int as vp"
                        + " from market_profiles p " + MarketAccess.PROFILE_JOIN
                        + " left join market_profile_stats s on s.profile_id = p.id"
                        + " where p.is_public and p.available and (case when p.owner_type = 'TEAM' then pt.name else pu.name end) ilike ?"
                        + " order by vp desc, p.id limit ?",
                (rs, i) -> new InviteCandidate(MarketAccess.PROFILE_MAPPER.mapRow(rs, i), rs.getInt("vp")),
                like, limit);
    }

    // ── 지원 ─────────────────────────────────────────────

    public Optional<ApplicationRow> findApplication(long applicationId) {
        return jdbc.query("select * from request_applications where id = ?", APP_ROW, applicationId)
                .stream().findFirst();
    }

    public Optional<ApplicationRow> findApplication(long requestId, long profileId) {
        return jdbc.query("select * from request_applications where request_id = ? and profile_id = ?",
                APP_ROW, requestId, profileId).stream().findFirst();
    }

    public long insertApplication(long requestId, long profileId, Long applicantId, int price, int days,
                                  int revisions, String message, String milestonesJson) {
        return jdbc.queryForObject("""
                insert into request_applications (request_id, profile_id, applicant_id, price, days, revisions,
                                                  message, milestones)
                values (?, ?, ?, ?, ?, ?, ?, ?::jsonb) returning id
                """, Long.class, requestId, profileId, applicantId, price, days, revisions, message, milestonesJson);
    }

    /** 아직 결정 전인 지원의 조건만 바꿔요 (상태·지원한 때는 그대로) */
    public void updateTerms(long applicationId, Long applicantId, int price, int days, int revisions, String message,
                            String milestonesJson) {
        jdbc.update("""
                update request_applications
                   set applicant_id = ?, price = ?, days = ?, revisions = ?, message = ?, milestones = ?::jsonb,
                       updated_at = now()
                 where id = ?
                """, applicantId, price, days, revisions, message, milestonesJson, applicationId);
    }

    /** 취소했던 지원을 다시 (같은 의뢰에 한 줄만 있을 수 있어서 그 줄을 고쳐 써요) */
    public void reapply(long applicationId, Long applicantId, int price, int days, int revisions, String message,
                        String milestonesJson) {
        jdbc.update("""
                update request_applications
                   set applicant_id = ?, price = ?, days = ?, revisions = ?, message = ?, milestones = ?::jsonb,
                       status = 'PENDING', created_at = now(), updated_at = now()
                 where id = ?
                """, applicantId, price, days, revisions, message, milestonesJson, applicationId);
    }

    public void setApplicationStatus(long applicationId, String status) {
        jdbc.update("update request_applications set status = ?, updated_at = now() where id = ?", status, applicationId);
    }

    /** 결정 뒤: 고른 것 말고 아직 대기·보류인 지원은 모두 REJECTED. 거절된 프로필 id 목록 */
    public List<Long> rejectOthers(long requestId, long acceptedId) {
        return jdbc.queryForList("""
                update request_applications set status = 'REJECTED', updated_at = now()
                 where request_id = ? and id <> ? and status in ('PENDING', 'ON_HOLD')
                returning profile_id
                """, Long.class, requestId, acceptedId);
    }

    /** 지원 팀 비교: 인증 프로젝트 많은 순 → 먼저 지원한 순. 취소한 지원은 빼요 */
    public List<ApplicationView> applications(long requestId, long clientId) {
        return jdbc.query("select a.*, coalesce(nullif(au.nickname, ''), au.name) as applicant_name, " + MarketAccess.PROFILE_SELECT + """
                       , coalesce(s.verified_projects, 0)::int as s_verified,
                       coalesce(s.completed_contracts, 0)::int as s_completed,
                       coalesce(s.approved_milestones, 0)::int as s_approved,
                       coalesce(s.on_time_milestones, 0)::int as s_on_time,
                       coalesce(s.review_count, 0)::int as s_reviews, s.avg_rating as s_rating,
                       (select t.id from market_threads t
                         where t.client_id = ? and t.profile_id = a.profile_id and t.request_id = a.request_id
                         order by t.id limit 1) as thread_id
                  from request_applications a
                  join market_profiles p on p.id = a.profile_id
                """ + MarketAccess.PROFILE_JOIN + """
                  left join users au on au.id = a.applicant_id
                  left join market_profile_stats s on s.profile_id = a.profile_id
                 where a.request_id = ? and a.status <> 'WITHDRAWN'
                 order by (a.status = 'ACCEPTED') desc, s_verified desc, a.created_at, a.id
                """, (rs, i) -> new ApplicationView(
                rs.getLong("id"), rs.getLong("request_id"), MarketAccess.PROFILE_MAPPER.mapRow(rs, i),
                new ProfileStats(rs.getInt("s_verified"), rs.getInt("s_completed"), rs.getInt("s_approved"),
                        rs.getInt("s_on_time"), rs.getInt("s_reviews"), rs.getBigDecimal("s_rating")),
                rs.getInt("price"), rs.getInt("days"), rs.getInt("revisions"), rs.getString("message"),
                milestones(rs), rs.getString("status"), rs.getString("applicant_name"),
                rs.getObject("thread_id", Long.class), rs.getObject("created_at", OffsetDateTime.class)),
                clientId, requestId);
    }

    /** 내 프로필들이 지원한 것 (최신순) */
    public List<MyApplication> myApplications(long userId) {
        return jdbc.query("select a.*, r.title as r_title, r.status as r_status, " + MarketAccess.PROFILE_SELECT + """
                       , (select c.id from contracts c where c.application_id = a.id order by c.id desc limit 1) as contract_id
                  from request_applications a
                  join client_requests r on r.id = a.request_id
                  join market_profiles p on p.id = a.profile_id
                """ + MarketAccess.PROFILE_JOIN + " where r.deleted_at is null and " + MarketAccess.MEMBER_OF_PROFILE
                + " order by a.created_at desc, a.id desc",
                (rs, i) -> new MyApplication(rs.getLong("id"), rs.getLong("request_id"), rs.getString("r_title"),
                        rs.getString("r_status"), MarketAccess.PROFILE_MAPPER.mapRow(rs, i), rs.getInt("price"),
                        rs.getInt("days"), rs.getString("status"), rs.getObject("contract_id", Long.class),
                        rs.getObject("created_at", OffsetDateTime.class)),
                userId, userId);
    }

    // ── 도움 ─────────────────────────────────────────────

    private List<Step> milestones(ResultSet rs) throws SQLException {
        return plan.fromJson(rs.getString("milestones"));
    }

    static String[] strings(ResultSet rs, String column) throws SQLException {
        Array a = rs.getArray(column);
        if (a == null) {
            return new String[0];
        }
        Object v = a.getArray();
        return v instanceof String[] s ? s : new String[0];
    }

    private static Date date(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }
}

package com.orbit.market.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.market.admin.MarketAdminActions.Target;
import com.orbit.market.admin.MarketAdminDtos.ContractRow;
import com.orbit.market.admin.MarketAdminDtos.MemberRow;
import com.orbit.market.admin.MarketAdminDtos.Paged;
import com.orbit.market.admin.MarketAdminDtos.RequestRow;
import com.orbit.market.admin.MarketAdminDtos.ReviewRow;
import com.orbit.market.admin.MarketAdminDtos.ServiceRow;
import com.orbit.market.admin.MarketAdminDtos.Summary;
import com.orbit.market.admin.MarketAdminDtos.WithdrawalRow;
import com.orbit.market.contract.ContractRepository;
import com.orbit.market.inquiry.MarketInquiryRepository;

/** 관리자 페이지의 목록과 숫자. 권한은 서비스에서 먼저 확인해요 */
@Repository
public class MarketAdminRepository {

    static final int SIZE = 20;

    private static final String INQUIRIES = "market.market_inquiries";
    private static final String REPORTS = "market.market_reports";
    private static final String TERMS = "market.market_terms_agreements";
    private static final String TODAY = "(now() at time zone 'Asia/Seoul')::date";
    private static final String CLIENT = "coalesce(nullif(cu.nickname, ''), cu.name, '탈퇴한 회원')";
    private static final String WORKER = "coalesce(pt.name, nullif(pu.nickname, ''), pu.name, '탈퇴한 회원')";
    private static final String PROFILE_JOIN = """
             left join market.market_profiles p on p.id = %s
             left join orbit.users pu on pu.id = p.user_id
             left join orbit.teams pt on pt.id = p.team_id
            """;
    private static final String APPROVED = "(select count(*) from market.milestones m where m.contract_id = c.id and m.status = 'APPROVED')::int";
    private static final String STEPS = "(select count(*) from market.milestones m where m.contract_id = c.id)::int";
    /** 진행 중인데 아직 작업물을 안 보낸 단계의 마감이 지남 */
    private static final String LATE_STEP = "c.status = 'IN_PROGRESS' and m.status in ('WAITING', 'REVISION') and m.due_date < " + TODAY;
    private static final String WAITING = "(c.status = 'IN_PROGRESS' and c.accepted_at is null)";

    private static final String CONTRACT_SELECT = "select c.id, coalesce(c.title, '외주 #' || c.id) as title, c.status, c.source, "
            + WAITING + " as waiting_accept, exists (select 1 from market.disputes d where d.contract_id = c.id and d.status = 'OPEN') as disputed, "
            + CLIENT + " as client_name, " + WORKER + " as worker_name, c.total_amount, " + APPROVED + " as approved, " + STEPS
            + " as steps, exists (select 1 from market.milestones m where m.contract_id = c.id and " + LATE_STEP + ") as late, c.created_at";
    private static final String CONTRACT_FROM = " from market.contracts c left join orbit.users cu on cu.id = c.client_id"
            + PROFILE_JOIN.formatted("c.profile_id");

    private static final RowMapper<ContractRow> CONTRACT = (rs, i) -> new ContractRow(rs.getLong("id"), rs.getString("title"),
            rs.getString("status"), rs.getString("source"), rs.getBoolean("waiting_accept"), rs.getBoolean("disputed"),
            rs.getString("client_name"), rs.getString("worker_name"), rs.getInt("total_amount"), rs.getInt("approved"),
            rs.getInt("steps"), rs.getBoolean("late"), at(rs, "created_at"));

    /** 많이 신고된 것부터 */
    private static final String MOST_REPORTED = "coalesce(rp.n, 0) desc, ";

    private final JdbcTemplate jdbc;
    private final MarketAdminActions actions;

    public MarketAdminRepository(JdbcTemplate jdbc, MarketAdminActions actions) {
        this.jdbc = jdbc;
        this.actions = actions;
    }

    // ── 대시보드 ─────────────────────────────────────────

    Summary summary() {
        return new Summary(
                TableCheck.exists(jdbc, INQUIRIES) ? n("select count(*) from " + INQUIRIES + " q left join market.disputes d on d.id = q.dispute_id where " + MarketInquiryRepository.OPEN) : 0,
                TableCheck.exists(jdbc, REPORTS) ? n("select count(distinct (target_type, target_id)) from " + REPORTS + " where status = 'OPEN'") : 0,
                n("select count(*) from market.disputes where status = 'OPEN'"),
                n("select count(*) from orbit.users u where " + marketMember()),
                n("select count(*) from orbit.users u where u.created_at > now() - interval '7 days' and " + marketMember()),
                n("select count(*) from market.services where status = 'PUBLISHED'"),
                n("select count(*) from market.client_requests where status = 'OPEN' and deleted_at is null"),
                n("select count(*) from market.contracts c where c.status = 'IN_PROGRESS' and c.accepted_at is not null"));
    }

    // ── 회원 ─────────────────────────────────────────────

    /** Orbit 회원 가운데 마켓을 쓴 사람만: 약관에 동의했거나, 프로필·팀 프로필·의뢰·외주가 있는 사람 ({@code u} = users) */
    private String marketMember() {
        return "(exists (select 1 from market.market_profiles x where x.user_id = u.id)"
                + " or exists (select 1 from market.market_profiles x join orbit.team_members tm on tm.team_id = x.team_id where tm.user_id = u.id)"
                + " or exists (select 1 from market.client_requests x where x.client_id = u.id)"
                + " or exists (select 1 from market.contracts x where x.client_id = u.id)"
                + (TableCheck.exists(jdbc, TERMS) ? " or exists (select 1 from " + TERMS + " x where x.user_id = u.id)" : "") + ")";
    }

    Paged<MemberRow> members(String q, String role, int page) {
        Where w = new Where(marketMember());
        w.like(q, "u.name", "u.nickname", "u.email");
        switch (role) {
            case "WORKER" -> w.and("(p.id is not null or exists (select 1 from market.market_profiles x join orbit.team_members tm on tm.team_id = x.team_id where tm.user_id = u.id))");
            case "CLIENT" -> w.and("(exists (select 1 from market.client_requests x where x.client_id = u.id) or exists (select 1 from market.contracts x where x.client_id = u.id))");
            default -> { }
        }
        String from = " from orbit.users u left join market.market_profiles p on p.user_id = u.id";
        return paged("""
                select u.id, coalesce(nullif(u.nickname, ''), u.name) as name, u.email, u.created_at, p.id as profile_id,
                       coalesce(p.is_public, false) as is_public,
                       (select count(*) from market.market_profiles x join orbit.team_members tm on tm.team_id = x.team_id where tm.user_id = u.id)::int as teams,
                       (select count(*) from market.client_requests x where x.client_id = u.id and x.deleted_at is null)::int as requests,
                       (select count(*) from market.contracts x where x.client_id = u.id)::int as client_contracts,
                       (select count(*) from market.contracts x join market.market_profiles xp on xp.id = x.profile_id
                         where xp.user_id = u.id or exists (select 1 from orbit.team_members tm where tm.team_id = xp.team_id and tm.user_id = u.id))::int as worker_contracts,
                       (select coalesce(sum(y.amount - y.refunded_amount), 0) from market.payments y join market.contracts x on x.id = y.contract_id
                         where x.client_id = u.id and y.status in ('PAID', 'PARTIAL_REFUNDED', 'REFUNDED')) as paid
                """, from, w, "u.id desc", page, (rs, i) -> new MemberRow(rs.getLong("id"), rs.getString("name"), rs.getString("email"),
                at(rs, "created_at"), rs.getObject("profile_id", Long.class), rs.getBoolean("is_public"), rs.getInt("teams"),
                rs.getInt("requests"), rs.getInt("client_contracts"), rs.getInt("worker_contracts"), rs.getLong("paid")));
    }

    // ── 서비스 · 의뢰 ─────────────────────────────────────

    Paged<ServiceRow> services(String q, String status, int page) {
        String stopped = actions.stoppedSql(Target.SERVICE, "s.id");
        Where w = new Where("s.status not in ('DRAFT', 'DELETED')"); // 작성 중인 것은 아직 마켓에 없고, 지운 것은 처리 기록에 있어요
        w.like(q, "s.title", WORKER);
        switch (status) {
            case "" -> { }
            case "STOPPED" -> w.and(stopped);
            default -> w.and("s.status = ?", status);
        }
        return paged("select s.id, s.title, s.category, s.status, " + stopped + " as stopped, s.profile_id, " + WORKER + """
                 as profile_name, p.owner_type, s.view_count, s.created_at,
                       (select min(k.price) from market.service_packages k where k.service_id = s.id) as min_price, coalesce(rp.n, 0)::int as reports, rp.reasons,
                       (select count(*) from market.contracts c join market.service_packages k on k.id = c.package_id
                         where k.service_id = s.id and c.status <> 'CANCELLED')::int as orders
                """, " from market.services s" + PROFILE_JOIN.formatted("s.profile_id") + reportJoin(Target.SERVICE, "s.id"), w, MOST_REPORTED + "s.id desc", page,
                (rs, i) -> new ServiceRow(rs.getLong("id"), rs.getString("title"), rs.getString("category"), rs.getString("status"),
                        rs.getBoolean("stopped"), rs.getLong("profile_id"), rs.getString("profile_name"), rs.getString("owner_type"),
                        rs.getObject("min_price", Integer.class), rs.getInt("orders"), rs.getLong("view_count"), at(rs, "created_at"),
                        rs.getInt("reports"), reasons(rs)));
    }

    Paged<RequestRow> requests(String q, String status, int page) {
        String stopped = actions.stoppedSql(Target.REQUEST, "r.id");
        Where w = new Where("r.deleted_at is null");
        w.like(q, "r.title", CLIENT);
        switch (status) {
            case "" -> { }
            case "STOPPED" -> w.and(stopped);
            default -> w.and("r.status = ?", status);
        }
        return paged("select r.id, r.title, r.category, r.status, " + stopped + " as stopped, " + CLIENT + """
                 as client_name, coalesce(rp.n, 0)::int as reports, rp.reasons, r.scope, r.budget_type, r.budget_min, r.budget_max, r.created_at,
                       (select c.status from market.contracts c where c.request_id = r.id
                         order by (c.status <> 'CANCELLED') desc, c.id desc limit 1) as contract_status,
                       (select count(*) from market.request_applications a where a.request_id = r.id and a.status <> 'WITHDRAWN')::int as quotes
                """, " from market.client_requests r left join orbit.users cu on cu.id = r.client_id" + reportJoin(Target.REQUEST, "r.id"), w,
                MOST_REPORTED + "r.id desc", page,
                (rs, i) -> new RequestRow(rs.getLong("id"), rs.getString("title"), rs.getString("category"), rs.getString("status"),
                        rs.getString("contract_status"), rs.getBoolean("stopped"), rs.getString("client_name"),
                        rs.getString("scope"), rs.getString("budget_type"), rs.getObject("budget_min", Integer.class),
                        rs.getObject("budget_max", Integer.class), rs.getInt("quotes"), at(rs, "created_at"),
                        rs.getInt("reports"), reasons(rs)));
    }

    // ── 외주 · 분쟁 · 리뷰 · 출금 ──────────────────────────

    Paged<ContractRow> contracts(String q, String status, int page) {
        Where w = new Where("true");
        w.like(q, "c.title", CLIENT, WORKER);
        switch (status) {
            case "" -> { }
            case "WAITING" -> w.and(WAITING);
            case "LATE" -> w.and("exists (select 1 from market.milestones m where m.contract_id = c.id and " + LATE_STEP + ")");
            default -> w.and("c.status = ?", status);
        }
        return paged(CONTRACT_SELECT, CONTRACT_FROM, w, "c.id desc", page, CONTRACT);
    }

    Paged<ReviewRow> reviews(String q, String filter, int page) {
        Where w = new Where(actions.notDeletedSql(Target.REVIEW, "v.id"));
        w.like(q, "v.content", CLIENT, WORKER);
        switch (filter) {
            case "HIDDEN" -> w.and("v.hidden");
            case "LOW" -> w.and("v.rating <= 2 and not v.hidden");
            default -> { }
        }
        return paged("select v.id, v.contract_id, coalesce(c.title, '외주 #' || c.id) as title, " + CLIENT + " as client_name, " + WORKER
                        + " as worker_name, v.rating, v.content, v.reply, v.hidden, v.created_at,"
                        + " coalesce(rp.n, 0)::int as reports, rp.reasons",
                " from market.reviews v join market.contracts c on c.id = v.contract_id left join orbit.users cu on cu.id = v.client_id"
                        + PROFILE_JOIN.formatted("v.profile_id") + reportJoin(Target.REVIEW, "v.id"), w, MOST_REPORTED + "v.id desc", page,
                (rs, i) -> new ReviewRow(rs.getLong("id"), rs.getLong("contract_id"), rs.getString("title"), rs.getString("client_name"),
                        rs.getString("worker_name"), rs.getInt("rating"), rs.getString("content"), rs.getString("reply"),
                        rs.getBoolean("hidden"), at(rs, "created_at"), rs.getInt("reports"), reasons(rs)));
    }

    Paged<WithdrawalRow> withdrawals(int page) {
        return paged("select w.id, coalesce(nullif(u.nickname, ''), u.name, '탈퇴한 회원') as name, w.amount, w.bank,"
                        + " right(w.account_no, 4) as tail, w.status, w.requested_at",
                " from market.withdrawals w left join orbit.users u on u.id = w.user_id", new Where("true"), "w.id desc", page,
                (rs, i) -> new WithdrawalRow(rs.getLong("id"), rs.getString("name"), rs.getInt("amount"), rs.getString("bank"),
                        "****" + rs.getString("tail"), rs.getString("status"), at(rs, "requested_at")));
    }

    // ── 처리하기 (모두 그 줄을 잠그고 읽어요) ─────────────────

    /** 처리할 대상. ownerId 는 서비스·리뷰면 마켓 프로필, 의뢰면 의뢰인 */
    record Item(long id, String title, String status, long ownerId) {
    }

    record DisputeItem(long id, long contractId, String title, String status, long clientId, long profileId) {
    }

    record ReviewItem(long id, String title, boolean hidden, long clientId) {
    }

    Optional<Item> lockService(long id) {
        return jdbc.query("select id, title, status, profile_id from market.services where id = ? and status <> 'DELETED' for update",
                (rs, i) -> new Item(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)), id).stream().findFirst();
    }

    Optional<Item> lockRequest(long id) {
        return jdbc.query("select id, title, status, client_id from market.client_requests where id = ? and deleted_at is null for update",
                (rs, i) -> new Item(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)), id).stream().findFirst();
    }

    Optional<ReviewItem> lockReview(long id) {
        return jdbc.query("select v.id, coalesce(c.title, '외주 #' || c.id), v.hidden, v.client_id from market.reviews v"
                        + " join market.contracts c on c.id = v.contract_id where v.id = ? for update of v",
                (rs, i) -> new ReviewItem(rs.getLong(1), rs.getString(2), rs.getBoolean(3), rs.getLong(4)), id).stream().findFirst();
    }

    Optional<DisputeItem> lockDispute(long id) {
        return jdbc.query("select d.id, c.id, coalesce(c.title, '외주 #' || c.id), d.status, c.client_id, c.profile_id from market.disputes d"
                        + " join market.contracts c on c.id = d.contract_id where d.id = ? for update of d",
                (rs, i) -> new DisputeItem(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getLong(6)),
                id).stream().findFirst();
    }

    void pauseService(long id) {
        jdbc.update("update market.services set status = 'PAUSED', updated_at = now() where id = ? and status = 'PUBLISHED'", id);
    }

    void deleteService(long id) {
        jdbc.update("update market.services set status = 'DELETED', updated_at = now() where id = ?", id);
    }

    void closeRequest(long id) {
        jdbc.update("update market.client_requests set status = 'CLOSED', closed_at = coalesce(closed_at, now()), updated_at = now()"
                + " where id = ? and status = 'OPEN'", id);
    }

    void setReviewHidden(long id, boolean hidden) {
        jdbc.update("update market.reviews set hidden = ? where id = ?", hidden, id);
    }

    void resolveDispute(DisputeItem d, long adminId, String resolution) {
        jdbc.update("update market.disputes set status = 'RESOLVED', resolution = ?, resolved_at = now() where id = ?", resolution, d.id());
        jdbc.update("update " + INQUIRIES + " set answer = ?, answered_by = ?, answered_at = now() where dispute_id = ? and answered_at is null",
                resolution, adminId, d.id());
        jdbc.update(ContractRepository.KEEP_A_DAY, d.contractId());
    }

    // ── 도움 ─────────────────────────────────────────────

    /** 조건을 하나씩 더해요. 사용자가 적은 값은 모두 ? 로 넣어요 */
    private static final class Where {
        private final StringBuilder sql;
        private final List<Object> args = new ArrayList<>();

        Where(String first) {
            sql = new StringBuilder(first);
        }

        void and(String condition, Object... values) {
            sql.append(" and ").append(condition);
            args.addAll(List.of(values));
        }

        void like(String q, String... columns) {
            if (q.isEmpty()) {
                return;
            }
            String pattern = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            sql.append(" and (").append(String.join(" ilike ? or ", columns)).append(" ilike ?)");
            for (int i = 0; i < columns.length; i++) {
                args.add(pattern);
            }
        }
    }

    private <T> Paged<T> paged(String select, String from, Where w, String order, int page, RowMapper<T> mapper) {
        String tail = from + " where " + w.sql;
        Long total = jdbc.queryForObject("select count(*)" + tail, Long.class, w.args.toArray());
        List<Object> args = new ArrayList<>(w.args);
        args.add(SIZE);
        args.add((page - 1L) * SIZE);
        return new Paged<>(jdbc.query(select + tail + " order by " + order + " limit ? offset ?", mapper, args.toArray()),
                total == null ? 0 : total, page, SIZE);
    }

    /** 신고 횟수(rp.n)와 사유(rp.reasons, 많은 것부터). '문제 없음'으로 끝난 신고는 세지 않고, 신고 표(V113)가 없으면 모두 0 이에요 */
    private String reportJoin(Target target, String id) {
        if (!TableCheck.exists(jdbc, REPORTS)) {
            return " left join (select null::bigint as target_id, 0 as n, null::text as reasons) rp on false";
        }
        return """
                 left join (select x.target_id, sum(x.n) as n, string_agg(x.reason, ',' order by x.n desc, x.reason) as reasons
                              from (select target_id, reason, count(*) as n from %s
                                     where target_type = '%s' and status <> 'DISMISSED' group by target_id, reason) x
                             group by x.target_id) rp on rp.target_id = %s
                """.formatted(REPORTS, target, id);
    }

    private static List<String> reasons(ResultSet rs) throws SQLException {
        String s = rs.getString("reasons");
        return s == null ? List.of() : List.of(s.split(","));
    }

    private long n(String sql) {
        Long v = jdbc.queryForObject(sql, Long.class);
        return v == null ? 0 : v;
    }

    private static OffsetDateTime at(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class);
    }
}

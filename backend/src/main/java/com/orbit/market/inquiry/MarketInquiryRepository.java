package com.orbit.market.inquiry;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.market.inquiry.MarketInquiryDtos.FromContract;
import com.orbit.market.inquiry.MarketInquiryDtos.InquiryRow;
import com.orbit.market.inquiry.MarketInquiryDtos.MyInquiry;

/** 마켓 문의 사항 읽고 쓰기 (market_inquiries, V114 · 외주에서 보낸 문의 V118) */
@Repository
public class MarketInquiryRepository {

    static final int SIZE = 20;
    private static final String TABLE = "market.market_inquiries";
    /** 관리자가 할 일이 남은 문의: 자동 확정을 멈춰 둔 것이거나, 멈춘 적 없는 답변 전 문의 (멈췄다가 스스로 해결한 것은 빼요) */
    public static final String OPEN = "(d.status = 'OPEN' or (q.answered_at is null and q.dispute_id is null))";
    private static final String FROM = " from " + TABLE + " q left join market.contracts c on c.id = q.contract_id left join market.disputes d on d.id = q.dispute_id";
    private static final String CONTRACT = "coalesce(c.title, '외주 #' || c.id) as contract_title, d.status as hold_status";

    private final JdbcTemplate jdbc;
    private final TableCheck tables;

    public MarketInquiryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.tables = new TableCheck(TABLE, "마켓 문의 사항", () -> TableCheck.exists(jdbc, TABLE), Clock.systemDefaultZone());
    }

    /** 문의 표가 있는 DB 인지 (V114 전이면 문의를 받을 수 없어요) */
    boolean ready() {
        return tables.ready();
    }

    int countToday(long userId) {
        return jdbc.queryForObject("select count(*)::int from " + TABLE + " where user_id = ? and created_at > now() - interval '1 day'",
                Integer.class, userId);
    }

    long insert(long userId, String role, String category, String title, String body, List<String> images) {
        return jdbc.queryForObject("insert into " + TABLE + " (user_id, role, category, title, body, images) values (?, ?, ?, ?, ?, ?) returning id",
                Long.class, userId, role, category, title, body, images.toArray(String[]::new));
    }

    long insertHelp(long userId, String role, String title, String body, List<String> images, long contractId, String step, Long disputeId) {
        return jdbc.queryForObject("insert into " + TABLE + " (user_id, role, category, title, body, images, contract_id, step, dispute_id)"
                        + " values (?, ?, 'CONTRACT', ?, ?, ?, ?, left(?, 200), ?) returning id",
                Long.class, userId, role, title, body, images.toArray(String[]::new), contractId, step, disputeId);
    }

    List<MyInquiry> mine(long userId) {
        return jdbc.query("select q.*, " + CONTRACT + FROM + " where q.user_id = ? order by q.id desc limit 100",
                (rs, i) -> new MyInquiry(rs.getLong("id"), rs.getString("category"), rs.getString("title"), rs.getString("body"), images(rs),
                        rs.getString("answer"), at(rs, "answered_at"), rs.getObject("answered_at") != null && rs.getObject("read_at") == null,
                        at(rs, "created_at"), contract(rs)), userId);
    }

    long countUnread(long userId) {
        return jdbc.queryForObject("select count(*) from " + TABLE + " where user_id = ? and answered_at is not null and read_at is null",
                Long.class, userId);
    }

    void read(long userId, long id) {
        jdbc.update("update " + TABLE + " set read_at = now() where id = ? and user_id = ? and answered_at is not null and read_at is null", id, userId);
    }

    // ── 관리자 ───────────────────────────────────────────

    private static final String LIST = FROM + " join orbit.users u on u.id = q.user_id left join orbit.users a on a.id = q.answered_by"
            + " where case ? when 'OPEN' then " + OPEN + " when 'HELD' then coalesce(d.status = 'OPEN', false) when 'ANSWERED' then not coalesce(" + OPEN + ", false) else true end"
            + " and (? = '' or q.title ilike ? or q.body ilike ? or u.name ilike ? or u.nickname ilike ? or u.email ilike ? or c.title ilike ?)";

    private static Object[] args(String status, String q, Object... more) {
        String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<Object> out = new java.util.ArrayList<>(List.of(status, q, like, like, like, like, like, like));
        out.addAll(List.of(more));
        return out.toArray();
    }

    long count(String status, String q) {
        return jdbc.queryForObject("select count(*)" + LIST, Long.class, args(status, q));
    }

    /** 돈이 멈춘 것이 맨 위, 그다음 답변 전 (둘 다 오래 기다린 것부터), 끝난 것 (최근 것부터) */
    List<InquiryRow> list(String status, String q, int page) {
        return jdbc.query("select q.*, coalesce(nullif(u.nickname, ''), u.name) as user_name, u.email, coalesce(nullif(a.nickname, ''), a.name) as admin_name, " + CONTRACT
                        + LIST + " order by coalesce(d.status = 'OPEN', false) desc, coalesce(" + OPEN + ", false) desc, case when " + OPEN + " then q.id end, coalesce(q.answered_at, d.resolved_at) desc, q.id desc limit ? offset ?",
                (rs, i) -> new InquiryRow(rs.getLong("id"), rs.getString("user_name"), rs.getString("email"), rs.getString("role"),
                        rs.getString("category"), rs.getString("title"), rs.getString("body"), images(rs), rs.getString("answer"),
                        rs.getString("admin_name"), at(rs, "answered_at"), at(rs, "created_at"), contract(rs)),
                args(status, q, SIZE, (page - 1L) * SIZE));
    }

    record Asked(long userId, String role, String title) {
    }

    Optional<Asked> find(long id) {
        return jdbc.query("select user_id, role, title from " + TABLE + " where id = ?",
                (rs, i) -> new Asked(rs.getLong(1), rs.getString(2), rs.getString(3)), id).stream().findFirst();
    }

    /** 이미 다른 관리자가 답했으면 false */
    boolean answer(long id, long adminId, String answer) {
        return jdbc.update("update " + TABLE + " set answer = ?, answered_by = ?, answered_at = now() where id = ? and answered_at is null",
                answer, adminId, id) > 0;
    }

    private static FromContract contract(ResultSet rs) throws SQLException {
        Long id = rs.getObject("contract_id", Long.class);
        String hold = rs.getString("hold_status");
        return id == null ? null : new FromContract(id, rs.getString("contract_title"), rs.getString("step"),
                rs.getObject("dispute_id", Long.class), "OPEN".equals(hold), hold != null && !"OPEN".equals(hold));
    }

    private static List<String> images(ResultSet rs) throws SQLException {
        Array a = rs.getArray("images");
        return a == null ? List.of() : List.of((String[]) a.getArray());
    }

    private static OffsetDateTime at(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class);
    }
}

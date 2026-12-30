package com.orbit.market.contract;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.admin.MarketAdmins;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 운영자용 수수료·돈 흐름 요약 (안전결제). 운영자 = orbit.market.admin-emails 에 적힌 이메일 */
@Tag(name = "마켓 운영", description = "수수료 수입·보관금·환불·출금 합계 (운영자만)")
@RestController
@RequestMapping("/api/market/admin")
public class AdminFeeController {

    public record Totals(long paidIn, long refunded, long held, long released, long fee, long paidToWorkers, long withdrawn) {
    }

    public record Month(String month, long gross, long fee, int count) {
    }

    public record Recent(long contractId, String title, int gross, int fee, OffsetDateTime paidAt) {
    }

    public record FeeSummary(int feePct, Totals totals, List<Month> monthly, List<Recent> recent) {
    }

    private final JdbcTemplate jdbc;
    private final MarketAdmins admins;
    private final int feePct;

    public AdminFeeController(JdbcTemplate jdbc, MarketAdmins admins,
                              @Value("${orbit.market.fee-pct:10}") int feePct) {
        this.jdbc = jdbc;
        this.admins = admins;
        this.feePct = feePct;
    }

    @Operation(summary = "수수료·돈 흐름 요약", description = "결제 들어온 돈, 환불, 보관 중, 지급, 수수료 수입, 출금. 월별 수수료와 최근 지급")
    @GetMapping("/fees")
    public ApiResponse<FeeSummary> fees(@LoginUser Long userId) {
        admins.requireAdmin(userId);
        long paidIn = n("select coalesce(sum(p.amount),0) from payments p join contracts c on c.id=p.contract_id where c.pay_mode='ESCROW' and p.status in ('PAID','REFUNDED','PARTIAL_REFUNDED')");
        long refunded = n("select coalesce(sum(p.refunded_amount),0) from payments p join contracts c on c.id=p.contract_id where c.pay_mode='ESCROW'");
        long released = n("select coalesce(sum(s.gross),0) from settlements s join contracts c on c.id=s.contract_id where c.pay_mode='ESCROW' and s.status='PAID'");
        long fee = n("select coalesce(sum(s.fee),0) from settlements s join contracts c on c.id=s.contract_id where c.pay_mode='ESCROW' and s.status='PAID'");
        long withdrawn = n("select coalesce(sum(amount),0) from withdrawals where status <> 'REJECTED'");
        Totals t = new Totals(paidIn, refunded, Math.max(0, paidIn - refunded - released), released, fee, released - fee, withdrawn);
        List<Month> monthly = jdbc.query("""
                select to_char(date_trunc('month', coalesce(s.paid_at, s.settled_at)), 'YYYY-MM') m,
                       sum(s.gross), sum(s.fee), count(*)
                  from settlements s join contracts c on c.id = s.contract_id
                 where c.pay_mode = 'ESCROW' and s.status = 'PAID'
                 group by 1 order by 1 desc limit 12
                """, (rs, i) -> new Month(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getInt(4)));
        List<Recent> recent = jdbc.query("""
                select c.id, c.title, s.gross, s.fee, coalesce(s.paid_at, s.settled_at)
                  from settlements s join contracts c on c.id = s.contract_id
                 where c.pay_mode = 'ESCROW' and s.status = 'PAID'
                 order by s.id desc limit 20
                """, (rs, i) -> new Recent(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getObject(5, OffsetDateTime.class)));
        return ApiResponse.ok(new FeeSummary(feePct, t, monthly, recent));
    }

    private long n(String sql) {
        Long v = jdbc.queryForObject(sql, Long.class);
        return v == null ? 0 : v;
    }
}

package com.orbit.market.contract;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 수익금 출금 (V57). 돈 계산은 모두 DB 합계로 해요 */
@Repository
public class WithdrawalRepository {

    record AccountRow(String bank, String accountNo, String holder) {
    }

    record WithdrawalRow(long id, int amount, String bank, String accountNo, String holder, String status,
                         OffsetDateTime requestedAt, OffsetDateTime paidAt) {
    }

    /** 한 달 수익. month 는 "2026-12" (한국 시각), count 는 그 달에 승인된 단계 수 */
    public record MonthRow(String month, long amount, int count) {
    }

    private final JdbcTemplate jdbc;

    public WithdrawalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 같은 사람의 출금이 동시에 들어와도 한 줄씩 처리해요 (트랜잭션이 끝나면 풀려요) */
    public void lockUser(long userId) {
        jdbc.queryForList("select pg_advisory_xact_lock(?)", 7_000_000_000L + userId);
    }

    /** 안전결제 외주에서 내가 받은 돈 (승인된 단계 몫, 수수료 제외) */
    public long totalEarned(long userId) {
        Long v = jdbc.queryForObject("""
                select coalesce(sum(r.amount), 0)
                  from revenue_shares r
                  join settlements s on s.id = r.settlement_id
                  join contracts c on c.id = s.contract_id
                 where r.user_id = ? and s.status = 'PAID' and c.pay_mode = 'ESCROW'
                """, Long.class, userId);
        return v == null ? 0 : v;
    }

    /** totalEarned 를 받은 달로 나눈 것 (받은 돈이 있는 달만, 오래된 달부터). 다 더하면 totalEarned 와 같아요 */
    public List<MonthRow> monthlyEarned(long userId) {
        return jdbc.query("""
                select to_char(coalesce(s.paid_at, s.settled_at) at time zone 'Asia/Seoul', 'YYYY-MM') as month,
                       sum(r.amount), count(*)
                  from revenue_shares r
                  join settlements s on s.id = r.settlement_id
                  join contracts c on c.id = s.contract_id
                 where r.user_id = ? and s.status = 'PAID' and c.pay_mode = 'ESCROW'
                   and coalesce(s.paid_at, s.settled_at) is not null
                 group by month
                 order by month
                """, (rs, i) -> new MonthRow(rs.getString(1), rs.getLong(2), rs.getInt(3)), userId);
    }

    /** 출금 신청한 돈 (반려는 빼요) */
    public long totalWithdrawn(long userId) {
        Long v = jdbc.queryForObject(
                "select coalesce(sum(amount), 0) from withdrawals where user_id = ? and status <> 'REJECTED'",
                Long.class, userId);
        return v == null ? 0 : v;
    }

    public Optional<AccountRow> findAccount(long userId) {
        return jdbc.query("select bank, account_no, holder from withdrawal_accounts where user_id = ?",
                (rs, i) -> new AccountRow(rs.getString(1), rs.getString(2), rs.getString(3)), userId).stream().findFirst();
    }

    public void saveAccount(long userId, String bank, String accountNo, String holder) {
        jdbc.update("""
                insert into withdrawal_accounts (user_id, bank, account_no, holder) values (?, ?, ?, ?)
                on conflict (user_id) do update set bank = excluded.bank, account_no = excluded.account_no,
                                                    holder = excluded.holder, updated_at = now()
                """, userId, bank, accountNo, holder);
    }

    /** 모의 출금: 신청하면 바로 지급 완료로 적어요 */
    public long insertPaid(long userId, int amount, AccountRow a) {
        return jdbc.queryForObject("""
                insert into withdrawals (user_id, amount, bank, account_no, holder, status, paid_at)
                values (?, ?, ?, ?, ?, 'PAID', now()) returning id
                """, Long.class, userId, amount, a.bank(), a.accountNo(), a.holder());
    }

    public List<WithdrawalRow> list(long userId) {
        return jdbc.query("""
                select id, amount, bank, account_no, holder, status, requested_at, paid_at
                  from withdrawals where user_id = ? order by id desc limit 50
                """, (rs, i) -> new WithdrawalRow(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getObject(7, OffsetDateTime.class), rs.getObject(8, OffsetDateTime.class)),
                userId);
    }
}

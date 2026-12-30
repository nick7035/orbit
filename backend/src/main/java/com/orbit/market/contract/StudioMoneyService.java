package com.orbit.market.contract;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 외주 스튜디오 (작업자 쪽 한곳): 메뉴 숫자와 정산.
 * "내가 맡은 외주" = 내 개인 프로필로 받았거나, 내가 팀원인 팀 프로필로 받은 외주 (내가 의뢰인인 건 빼요).
 */
@Service
public class StudioMoneyService {

    /** 메뉴 숫자: 새 의뢰(수락을 기다리는 서비스 주문도) · 수락해서 진행 중인 외주 · 내 차례(받은 돈 확인 등) */
    public record Summary(int newInbox, int working, int moneyToConfirm) {
    }

    /** 외주 한 건의 돈 흐름 (총액 · 받음 · 확인할 것 · 아직 안 온 것) */
    public record ContractMoney(long contractId, String title, String status, String clientName, int total,
                                int received, int toConfirm, int remaining, int myReceived,
                                List<MoneyRow> rows) {
    }

    /** 돈 한 줄 (계약금 또는 단계 잔금) */
    public record MoneyRow(String kind, String milestoneTitle, int amount, String status,
                           OffsetDateTime sentAt, OffsetDateTime paidAt) {
    }

    public record Money(long received, long toConfirm, long remaining, long myReceived, List<ContractMoney> contracts) {
    }

    private static final String MY_WORK = """
            from contracts c
            join market_profiles p on p.id = c.profile_id
            where c.client_id <> ?
              and (p.user_id = ? or exists (select 1 from team_members tm where tm.team_id = p.team_id and tm.user_id = ?))
            """;

    private final JdbcTemplate jdbc;

    public StudioMoneyService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Summary summary(long userId) {
        Integer inbox = jdbc.queryForObject("""
                select count(*) from studio_inbox i join market_profiles p on p.id = i.profile_id
                 where i.status = 'NEW' and i.seen_at is null and i.source <> 'EXTERNAL'
                   and (p.user_id = ? or exists (select 1 from team_members tm where tm.team_id = p.team_id and tm.user_id = ?))
                   -- 내가(우리 팀이) 의뢰인인 항목은 빼요. 팀 프로필은 user_id 가 비어 있어서 null 비교가 되지 않게 써요
                   and not (i.client_id is not null and (p.user_id is not distinct from i.client_id or exists (select 1 from team_members ctm
                            where ctm.team_id = p.team_id and ctm.user_id = i.client_id)))
                """, Integer.class, userId, userId);
        Integer working = jdbc.queryForObject("select count(*) " + MY_WORK + " and c.status = 'IN_PROGRESS' and c.accepted_at is not null",
                Integer.class, userId, userId, userId);
        // 결제까지 끝난 서비스 주문은 수락하거나 거절할 때까지 의뢰함에 있어요
        Integer orders = jdbc.queryForObject("select count(*) " + MY_WORK + " and c.status = 'IN_PROGRESS' and c.accepted_at is null",
                Integer.class, userId, userId, userId);
        Integer confirm = jdbc.queryForObject("""
                select (select count(*) from payments x where x.contract_id in (select c.id %1$s) and x.status = 'SENT')
                     + (select count(*) from settlements x where x.contract_id in (select c.id %1$s)
                         and x.kind = 'MILESTONE' and x.status = 'SENT')
                """.formatted(MY_WORK), Integer.class, userId, userId, userId, userId, userId, userId);
        return new Summary(n(inbox) + n(orders), n(working), n(confirm));
    }

    /** 정산: 진행 중·끝난 외주의 돈 흐름 (계약금 대기는 빼고, 취소는 정산된 돈이 있을 때만) */
    @Transactional(readOnly = true)
    public Money money(long userId) {
        Map<Long, ContractMoney> byId = new LinkedHashMap<>();
        jdbc.query("""
                select c.id, coalesce(c.title, '외주 #' || c.id) as title, c.status, c.total_amount,
                       coalesce(nullif(cu.nickname, ''), cu.name) as client_name,
                       coalesce((select sum(r.amount) from revenue_shares r join settlements st on st.id = r.settlement_id
                                  where st.contract_id = c.id and r.user_id = ?), 0) as my_received
                """ + MY_WORK.replace("from contracts c", "from contracts c join users cu on cu.id = c.client_id") + """
                   and (c.status in ('IN_PROGRESS', 'COMPLETED')
                        -- 중간에 취소됐어도 이미 정산된 단계가 있으면 그 돈은 보여요
                        or (c.status = 'CANCELLED' and exists (select 1 from settlements st
                                                                where st.contract_id = c.id and st.status = 'PAID')))
                 order by (c.status = 'IN_PROGRESS') desc, coalesce(c.started_at, c.created_at) desc
                 limit 100
                """, rs -> {
            long id = rs.getLong("id");
            byId.put(id, new ContractMoney(id, rs.getString("title"), rs.getString("status"),
                    rs.getString("client_name"), rs.getInt("total_amount"), 0, 0, 0,
                    rs.getInt("my_received"), new ArrayList<>()));
        }, userId, userId, userId, userId);
        if (byId.isEmpty()) {
            return new Money(0, 0, 0, 0, List.of());
        }
        Long[] ids = byId.keySet().toArray(Long[]::new);
        jdbc.query("""
                select x.contract_id, x.kind, m.title as milestone_title, coalesce(x.gross, x.amount + x.fee) as gross,
                       x.status, x.sent_at, x.paid_at
                  from settlements x left join milestones m on m.id = x.milestone_id
                 where x.contract_id = any (?::bigint[])
                 order by x.contract_id, (x.kind = 'DEPOSIT') desc, m.sort_order, x.id
                """, rs -> {
            byId.get(rs.getLong("contract_id")).rows().add(new MoneyRow(rs.getString("kind"),
                    rs.getString("milestone_title"), rs.getInt("gross"), rs.getString("status"),
                    rs.getObject("sent_at", OffsetDateTime.class), rs.getObject("paid_at", OffsetDateTime.class)));
        }, (Object) ids);

        List<ContractMoney> out = new ArrayList<>();
        long received = 0;
        long toConfirm = 0;
        long remaining = 0;
        long mine = 0;
        for (ContractMoney c : byId.values()) {
            int got = c.rows().stream().filter(r -> "PAID".equals(r.status())).mapToInt(MoneyRow::amount).sum();
            int sent = c.rows().stream().filter(r -> "SENT".equals(r.status())).mapToInt(MoneyRow::amount).sum();
            int left = "CANCELLED".equals(c.status()) ? 0 : Math.max(0, c.total() - got);
            out.add(new ContractMoney(c.contractId(), c.title(), c.status(), c.clientName(), c.total(), got, sent, left,
                    c.myReceived(), c.rows()));
            received += got;
            toConfirm += sent;
            remaining += left;
            mine += c.myReceived();
        }
        return new Money(received, toConfirm, remaining, mine, out);
    }

    private static int n(Integer v) {
        return v == null ? 0 : v;
    }
}

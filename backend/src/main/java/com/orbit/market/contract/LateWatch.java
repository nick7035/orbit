package com.orbit.market.contract;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.market.common.MarketNotifier;
import com.orbit.notification.NotificationType;

/**
 * 늦으면 알림 (12/17 의뢰인 기능). 외주 정기 검사(AutoApproveScheduler)가 10분마다 불러요.
 * 진행 중 외주에서 차례가 온 단계(앞 단계가 모두 승인됨)의 마감일이 지났는데 납품이 없으면
 * 작업자(크루면 크루원 모두)와 의뢰인에게 한 번 알려요 (milestones.late_notified_at, V82).
 * 날짜는 모두 한국 날짜로 세요. 알림을 먼저 "보냈다" 고 적고 보내서, 서버가 여러 대여도 두 번 가지 않아요.
 */
@Component
public class LateWatch {

    private final JdbcTemplate jdbc;
    private final MarketNotifier notifier;

    public LateWatch(JdbcTemplate jdbc, MarketNotifier notifier) {
        this.jdbc = jdbc;
        this.notifier = notifier;
    }

    record LateStep(long milestoneId, String step, long contractId, String title, long clientId, long profileId, int days) {
    }

    /** 마감이 지난 단계를 알리고 알린 개수를 돌려줘요 */
    @Transactional
    public int notifyLateSteps() {
        List<LateStep> rows = jdbc.query("""
                select m.id, m.title as step, c.id as cid, c.title, c.client_id, c.profile_id,
                       (now() at time zone 'Asia/Seoul')::date - m.due_date as days
                  from milestones m
                  join contracts c on c.id = m.contract_id
                 where c.status = 'IN_PROGRESS' and c.accepted_at is not null
                   and m.status in ('WAITING', 'REVISION') and m.late_notified_at is null
                   and m.due_date < (now() at time zone 'Asia/Seoul')::date
                   and not exists (select 1 from milestones m2 where m2.contract_id = m.contract_id
                                     and m2.sort_order < m.sort_order and m2.status <> 'APPROVED')
                 order by m.due_date
                 limit 100
                """, (rs, i) -> new LateStep(rs.getLong("id"), rs.getString("step"), rs.getLong("cid"), rs.getString("title"),
                rs.getLong("client_id"), rs.getLong("profile_id"), rs.getInt("days")));
        int sent = 0;
        for (LateStep r : rows) {
            if (jdbc.update("update milestones set late_notified_at = now() where id = ? and late_notified_at is null",
                    r.milestoneId()) == 0) {
                continue;
            }
            String link = "/contracts/" + r.contractId() + "?tab=steps";
            notifier.toProfile(NotificationType.MARKET, r.profileId(), "'" + r.title() + "' " + r.step() + " 단계 마감이 " + r.days() + "일 지났어요",
                    "작업물을 보내거나, 일정이 바뀌었다면 의뢰인과 메시지로 새 날짜를 맞춰 주세요", link, null);
            notifier.toUsers(NotificationType.MARKET, List.of(r.clientId()), "'" + r.title() + "' " + r.step() + " 단계가 마감일을 " + r.days() + "일 넘겼어요",
                    "전문가에게도 알렸어요. 채팅으로 물어볼 수 있어요", link, null);
            sent++;
        }
        return sent;
    }
}

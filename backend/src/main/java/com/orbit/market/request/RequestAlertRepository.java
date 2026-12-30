package com.orbit.market.request;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 새 의뢰 알림: 누구에게 보낼지 · 켜고 끈 기록 (notification_settings 의 MARKET_REQUEST) · 알린 시각 (client_requests.alerted_at) */
@Repository
public class RequestAlertRepository {

    /** 새 의뢰를 알려 줄 사람: 개인 프로필은 본인, 팀 프로필은 팀장·관리자 (칸: user_id, profile_id) */
    private static final String PROFILE_PEOPLE = """
            (select p.user_id, p.id as profile_id from market_profiles p where p.owner_type = 'USER'
              union all
             select tm.user_id, p.id from market_profiles p join team_members tm on tm.team_id = p.team_id
              where p.owner_type = 'TEAM' and tm.role in ('LEADER', 'MANAGER'))
            """;

    private final JdbcTemplate jdbc;

    public RequestAlertRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 처음 알리는 의뢰면 알린 시각을 적고 true. 두 번 알리지 않게 먼저 적어요 */
    public boolean markAlerted(long requestId) {
        return jdbc.update("update client_requests set alerted_at = now() where id = ? and alerted_at is null", requestId) > 0;
    }

    /**
     * 이 분야의 일을 받는 중인 전문가들. 의뢰인 본인, 알림을 끈 사람, 이미 초대 알림을 받은 사람은 빼요.
     *
     * @param verifiedOnly 인증 전문가만 견적을 보낼 수 있는 의뢰면 true
     */
    public List<Long> recipients(long requestId, long clientId, String category, boolean verifiedOnly) {
        return jdbc.queryForList("""
                select distinct w.user_id
                  from %1$s w
                  join market_profiles p on p.id = w.profile_id
                  left join market_profile_stats st on st.profile_id = p.id
                 where p.available and ? = any (p.categories)
                   and (not ? or coalesce(st.verified_projects, 0) > 0)
                   and w.user_id <> ?
                   and not exists (select 1 from notification_settings s
                                    where s.user_id = w.user_id and s.type = 'MARKET_REQUEST' and not s.site)
                   and not exists (
                        select 1 from request_invites ri join market_profiles ip on ip.id = ri.profile_id
                         where ri.request_id = ?
                           and (ip.user_id = w.user_id or exists (select 1 from team_members im
                                 where im.team_id = ip.team_id and im.user_id = w.user_id)))
                """.formatted(PROFILE_PEOPLE), Long.class, category, verifiedOnly, clientId, requestId);
    }

    public boolean enabled(long userId) {
        return jdbc.queryForList("select site from notification_settings where user_id = ? and type = 'MARKET_REQUEST'", Boolean.class, userId)
                .stream().findFirst().orElse(true);
    }

    public void setEnabled(long userId, boolean enabled) {
        jdbc.update("""
                insert into notification_settings (user_id, type, site) values (?, 'MARKET_REQUEST', ?)
                on conflict (user_id, type) do update set site = excluded.site
                """, userId, enabled);
    }

    /** 내가 알림을 받는 분야 (의뢰를 받는 중인 내 프로필들의 분야를 모은 것) */
    public List<String> categories(long userId) {
        return jdbc.queryForList("""
                select distinct c.category
                  from %1$s w
                  join market_profiles p on p.id = w.profile_id and p.available
                  cross join lateral unnest(p.categories) as c(category)
                 where w.user_id = ? order by 1
                """.formatted(PROFILE_PEOPLE), String.class, userId);
    }
}

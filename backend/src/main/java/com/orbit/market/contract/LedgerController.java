package com.orbit.market.contract;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 마켓 첫 화면의 "최근 Orbit 에서 승인된 외주" 장부. 로그인 없이 볼 수 있어요.
 * Orbit 안에서 실제로 단계가 승인된(돈이 지급된) 외주만 나와요.
 * 의뢰인이 공개에 동의하지 않은 외주는 제목 대신 분야만 보여요 (title = null, 화면이 "앱 개발 외주" 처럼 써요).
 * 의뢰인 이름·금액은 내보내지 않아요. 비공개 프로필의 외주도 빼요.
 */
@Tag(name = "마켓 장부", description = "최근 승인·완료된 외주 (첫 화면)")
@RestController
@RequestMapping("/api/market")
public class LedgerController {

    /**
     * @param title      의뢰인이 공개에 동의했으면 외주 제목, 아니면 null
     * @param category   분야 (서비스·의뢰의 분야, 없으면 null)
     * @param approved   승인된 단계 수
     * @param steps      전체 단계 수
     * @param completed  외주가 끝났는지 (모든 단계 승인)
     * @param rating     이 외주의 후기 별점 (없으면 null)
     * @param at         마지막으로 승인된 때
     */
    public record LedgerItem(long contractId, String title, String category, long profileId, String profileName,
                             String ownerType, int approved, int steps, boolean completed, Integer rating,
                             OffsetDateTime at) {
    }

    private final JdbcTemplate jdbc;

    public LedgerController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Operation(summary = "최근 승인된 외주 장부", description = "마지막 단계 승인이 최근인 순. limit 최대 10")
    @GetMapping("/ledger")
    public ApiResponse<List<LedgerItem>> ledger(@RequestParam(defaultValue = "4") int limit) {
        int n = Math.max(1, Math.min(10, limit));
        List<LedgerItem> rows = jdbc.query("""
                select c.id, c.status, c.client_disclosure, c.title,
                       coalesce(s.category, r.category) as category,
                       p.id as profile_id, coalesce(t.name, nullif(u.nickname, ''), u.name) as profile_name, p.owner_type,
                       m.approved, m.steps, m.last_at, v.rating
                  from market.contracts c
                  join market.market_profiles p on p.id = c.profile_id and p.is_public
                  left join orbit.users u on u.id = p.user_id
                  left join orbit.teams t on t.id = p.team_id
                  join lateral (
                        select count(*) filter (where status = 'APPROVED')::int as approved,
                               count(*)::int as steps,
                               max(approved_at) as last_at
                          from market.milestones where contract_id = c.id
                       ) m on true
                  left join market.service_packages k on k.id = c.package_id
                  left join market.services s on s.id = k.service_id
                  left join market.client_requests r on r.id = c.request_id
                  left join market.reviews v on v.contract_id = c.id and not v.hidden
                 where c.status in ('IN_PROGRESS', 'COMPLETED') and m.approved > 0 and m.last_at is not null
                 order by m.last_at desc, c.id desc
                 limit ?
                """, (rs, i) -> new LedgerItem(
                rs.getLong("id"),
                "NONE".equals(rs.getString("client_disclosure")) ? null : rs.getString("title"),
                rs.getString("category"),
                rs.getLong("profile_id"), rs.getString("profile_name"), rs.getString("owner_type"),
                rs.getInt("approved"), rs.getInt("steps"),
                "COMPLETED".equals(rs.getString("status")),
                (Integer) rs.getObject("rating"),
                rs.getObject("last_at", OffsetDateTime.class)), n);
        return ApiResponse.ok(rows);
    }
}

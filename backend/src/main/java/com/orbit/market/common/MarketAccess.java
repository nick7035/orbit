package com.orbit.market.common;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 마켓 권한 확인 (공통). "이 사람이 이 마켓 프로필로 활동할 수 있나" 를 한곳에서 봐요.
 *
 * <ul>
 *   <li>개인 프로필(USER): 그 사람 본인</li>
 *   <li>팀 프로필(TEAM): 그 팀의 팀원 (지원·견적·메시지). 프로필 수정은 팀 관리자만 — A 쪽에서 따로 확인해요</li>
 * </ul>
 */
@Component
public class MarketAccess {

    /** 프로필 이름: 팀이면 팀 이름, 개인이면 사람 이름. {@code p} = market_profiles, {@code pt} = teams, {@code pu} = users */
    public static final String PROFILE_SELECT = """
            p.id as p_id, p.owner_type as p_owner_type, p.team_id as p_team_id, p.user_id as p_user_id,
            case when p.owner_type = 'TEAM' then pt.name else coalesce(nullif(pu.nickname, ''), pu.name) end as p_name, p.headline as p_headline
            """;
    public static final String PROFILE_JOIN = """
            left join teams pt on pt.id = p.team_id
            left join users pu on pu.id = p.user_id
            """;
    /** 이 사용자가 활동할 수 있는 프로필인지 (파라미터 2개: userId, userId) */
    public static final String MEMBER_OF_PROFILE = """
            (p.user_id = ? or exists (select 1 from team_members tm where tm.team_id = p.team_id and tm.user_id = ?))
            """;

    public static final RowMapper<ProfileBrief> PROFILE_MAPPER = (rs, i) -> new ProfileBrief(
            rs.getLong("p_id"), rs.getString("p_owner_type"), rs.getString("p_name"), rs.getString("p_headline"),
            rs.getObject("p_team_id", Long.class), rs.getObject("p_user_id", Long.class));

    /** 마켓 프로필 요약 (팀 또는 개인) */
    public record ProfileBrief(long id, String ownerType, String name, String headline, Long teamId, Long userId) {
    }

    private final JdbcTemplate jdbc;

    public MarketAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isProfileMember(long profileId, long userId) {
        Boolean ok = jdbc.queryForObject("select exists (select 1 from market_profiles p where p.id = ? and "
                + MEMBER_OF_PROFILE + ")", Boolean.class, profileId, userId, userId);
        return Boolean.TRUE.equals(ok);
    }

    /** 이 프로필로 활동할 수 없으면 403 */
    public void requireProfileMember(long profileId, long userId) {
        if (!isProfileMember(profileId, userId)) {
            throw new BusinessException(ErrorCode.NOT_PROFILE_MEMBER);
        }
    }

    public Optional<ProfileBrief> profile(long profileId) {
        return jdbc.query("select " + PROFILE_SELECT + " from market_profiles p " + PROFILE_JOIN + " where p.id = ?",
                PROFILE_MAPPER, profileId).stream().findFirst();
    }

    /** 내가 활동할 수 있는 프로필 (개인 먼저, 그다음 팀) */
    public List<ProfileBrief> myProfiles(long userId) {
        return jdbc.query("select " + PROFILE_SELECT + " from market_profiles p " + PROFILE_JOIN
                        + " where " + MEMBER_OF_PROFILE
                        + " and not exists (select 1 from contracts wc where p.team_id is not null and wc.workspace_team_id = p.team_id)"
                        + " order by (p.owner_type = 'TEAM'), p_name",
                PROFILE_MAPPER, userId, userId);
    }

    /** 이 프로필로 들어온 일을 받을 사람들 (개인이면 본인, 팀이면 팀원 모두). 알림·실시간용 */
    public List<Long> profileUserIds(long profileId) {
        return jdbc.queryForList("""
                select p.user_id from market_profiles p where p.id = ? and p.user_id is not null
                union
                select tm.user_id from market_profiles p join team_members tm on tm.team_id = p.team_id where p.id = ?
                """, Long.class, profileId, profileId);
    }

    /** 인증 프로젝트 수 (market_profile_stats.verified_projects) */
    public int verifiedProjects(long profileId) {
        Integer n = jdbc.queryForObject(
                "select coalesce((select verified_projects from market_profile_stats where profile_id = ?), 0)::int",
                Integer.class, profileId);
        return n == null ? 0 : n;
    }
}

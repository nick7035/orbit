package com.orbit.common;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.user.avatar.UserAvatars;

/**
 * 팀원 여부 확인과 사용자 이름 조회 (채팅·클라우드·투표용, SQL 로만 읽어요).
 * 팀 기능 쪽 권한 검사는 com.orbit.team.TeamAccess 를 써요. 이름이 같으면 서버가 안 떠서 이름을 나눴어요.
 *
 * <p>users / teams / team_members 엔티티는 인증·팀 담당이 만들 예정이라, 겹치지 않게 SQL 로만 읽어요.
 */
@Component
public class TeamLookup {

    public record UserBrief(long id, String name, String avatarUrl) {
    }

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TableCheck personalColumn;

    public TeamLookup(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
        this.personalColumn = new TableCheck("teams.personal", "개인 공간",
                () -> TableCheck.hasColumn(jdbc, "teams", "personal"), Clock.systemUTC());
    }

    /** 팀원이 아니면 403 */
    public void requireMember(long teamId, long userId) {
        if (!isMember(teamId, userId)) {
            throw ApiException.forbidden("이 팀의 팀원만 볼 수 있어요.");
        }
    }

    public boolean isMember(long teamId, long userId) {
        Integer n = jdbc.queryForObject(
                "select count(*) from team_members where team_id = ? and user_id = ?", Integer.class, teamId, userId);
        return n != null && n > 0;
    }

    /** 개인 공간(혼자 쓰는 팀)인지. 없는 팀이면 false */
    public boolean isPersonal(long teamId) {
        return personalColumn.ready() && Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from teams where id = ? and personal)", Boolean.class, teamId));
    }

    public boolean isLeader(long teamId, long userId) {
        Integer n = jdbc.queryForObject(
                "select count(*) from team_members where team_id = ? and user_id = ? and role = 'LEADER'",
                Integer.class, teamId, userId);
        return n != null && n > 0;
    }

    /** 팀장 또는 관리자인지 */
    public boolean canManage(long teamId, long userId) {
        Integer n = jdbc.queryForObject(
                "select count(*) from team_members where team_id = ? and user_id = ? and role in ('LEADER', 'MANAGER')",
                Integer.class, teamId, userId);
        return n != null && n > 0;
    }

    public List<UserBrief> members(long teamId) {
        return jdbc.query("""
                select u.id, member_name(m.team_id, u.id) as shown_name, member_avatar(m.team_id, u.id) as avatar_url
                  from team_members m join users u on u.id = m.user_id
                 where m.team_id = ? order by shown_name""",
                (rs, i) -> new UserBrief(rs.getLong(1), rs.getString(2), UserAvatars.shown(rs.getString(3))), teamId);
    }

    /** 여러 사용자의 이 팀에서 보일 이름·사진을 한 번에 (N+1 방지). 팀을 나간 사람도 돼요 */
    public Map<Long, UserBrief> users(long teamId, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return named.query("select id, member_name(:team, id), member_avatar(:team, id) from users where id in (:ids)",
                new MapSqlParameterSource("ids", ids).addValue("team", teamId),
                (rs, i) -> new UserBrief(rs.getLong(1), rs.getString(2), UserAvatars.shown(rs.getString(3))))
                .stream().collect(Collectors.toMap(UserBrief::id, Function.identity()));
    }

    public UserBrief user(long teamId, long id) {
        UserBrief u = users(teamId, List.of(id)).get(id);
        if (u == null) {
            throw ApiException.notFound("사용자");
        }
        return u;
    }
}

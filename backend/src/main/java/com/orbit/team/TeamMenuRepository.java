package com.orbit.team;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 사이드바 메뉴 읽고 쓰기 (teams.features 의 menus, team_members.hidden_menus, templates.default_menus) */
@Repository
public class TeamMenuRepository {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public TeamMenuRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<TeamMenus.Menu> findTeamMenus(Long teamId) {
        String kind = findMenuKind(teamId);
        return parseMenus(jdbc.queryForObject(
                "select features -> 'menus' from teams where id = ?", String.class, teamId), kind);
    }

    /**
     * 팀의 메뉴 종류: 개인 공간이면 {@link TeamMenus#PERSONAL_KIND}, 아니면 템플릿 코드 (여행 팀 · 개인 공간은 메뉴 키가 달라요).
     * personal 칸(V77)이 없는 DB 에서도 돌게 칸 이름 대신 행 JSON 에서 읽어요 (없으면 보통 팀)
     */
    public String findMenuKind(Long teamId) {
        return jdbc.queryForObject("""
                select case when (to_jsonb(t) ->> 'personal') = 'true' then '%s' else t.template end
                  from teams t where t.id = ?
                """.formatted(TeamMenus.PERSONAL_KIND), String.class, teamId);
    }

    /** features 의 다른 키(aiFileSummary 등)는 그대로 두고 menus 만 바꿔요 */
    public void saveTeamMenus(Long teamId, List<TeamMenus.Menu> menus) {
        jdbc.update("update teams set features = jsonb_set(coalesce(features, '{}'::jsonb), '{menus}', ?::jsonb) "
                + "where id = ?", json.writeValueAsString(menus), teamId);
    }

    public List<String> findHidden(Long teamId, Long userId) {
        return parseHidden(jdbc.queryForObject(
                "select hidden_menus from team_members where team_id = ? and user_id = ?",
                String.class, teamId, userId), findMenuKind(teamId));
    }

    public void saveHidden(Long teamId, Long userId, List<String> hidden) {
        jdbc.update("update team_members set hidden_menus = ?::jsonb where team_id = ? and user_id = ?",
                json.writeValueAsString(hidden), teamId, userId);
    }

    /** 템플릿으로 팀을 만들 때 켜는 메뉴 키 */
    public List<String> findTemplateDefaultMenus(String templateCode) {
        return parseKeys(jdbc.queryForObject(
                "select default_menus from templates where code = ?", String.class, templateCode));
    }

    /** features -> 'menus' 글자를 읽어 정리해요 (null 이면 전부 켜진 기본값) */
    List<TeamMenus.Menu> parseMenus(String value) {
        return parseMenus(value, null);
    }

    /** 템플릿에 맞춰 정리해요 (여행 팀이면 여행 메뉴 키 기준) */
    List<TeamMenus.Menu> parseMenus(String value, String template) {
        return TeamMenus.normalize(value == null ? null
                : json.readValue(value, new TypeReference<List<TeamMenus.Menu>>() {
                }), template);
    }

    List<String> parseHidden(String value) {
        return parseHidden(value, null);
    }

    List<String> parseHidden(String value, String template) {
        return TeamMenus.normalizeHidden(parseKeys(value), template);
    }

    /** JSON 글자 배열 → 목록 */
    public List<String> parseKeys(String value) {
        return value == null ? List.of() : json.readValue(value, new TypeReference<List<String>>() {
        });
    }
}

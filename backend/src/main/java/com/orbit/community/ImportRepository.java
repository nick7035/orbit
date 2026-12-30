package com.orbit.community;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.stereotype.Repository;

import com.orbit.community.CommunityDtos.ImportCard;
import com.orbit.community.CommunityDtos.ImportMilestone;
import com.orbit.community.CommunityDtos.ImportPeriod;
import com.orbit.community.CommunityDtos.ImportRepo;
import com.orbit.community.CommunityDtos.ImportTeam;

/** 가져오기가 읽는 Orbit 표 (읽기만 해요). 표는 구역 없이 써요 */
@Repository
public class ImportRepository {

    private static final Pattern SKIPPED_PROMPT = Pattern.compile("프롬프트 [1-9][0-9]*: "
            + Pattern.quote(FollowSafe.SKIPPED_PROMPT));

    private final JdbcTemplate jdbc;

    public ImportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 내가 멤버인 팀 (여행 팀 빼고). 사용 중 → 보관, 그 안에서 들어온 순서. 쿼리는 3번이에요 */
    public List<ImportTeam> teams(long userId) {
        record Team(long id, String name, boolean archived) {
        }
        List<Team> teams = jdbc.query("""
                select t.id, t.name, t.archived_at is not null as archived
                  from team_members m
                  join teams t on t.id = m.team_id
                 where m.user_id = ? and t.template <> 'TRAVEL'
                 order by archived, m.joined_at, t.id
                """, (rs, i) -> new Team(rs.getLong("id"), rs.getString("name"), rs.getBoolean("archived")), userId);
        if (teams.isEmpty()) {
            return List.of();
        }
        Long[] ids = teams.stream().map(Team::id).toArray(Long[]::new);
        Map<Long, List<ImportMilestone>> milestones = new LinkedHashMap<>();
        jdbc.query("""
                select id, team_id, title, start_date, end_date from task_milestones
                 where team_id = any(?) order by start_date, position, id
                """, array(ids), rs -> {
            milestones.computeIfAbsent(rs.getLong("team_id"), k -> new ArrayList<>()).add(new ImportMilestone(
                    rs.getLong("id"), rs.getString("title"), rs.getObject("start_date", LocalDate.class),
                    rs.getObject("end_date", LocalDate.class)));
        });
        Map<Long, List<ImportRepo>> repos = new LinkedHashMap<>();
        jdbc.query("select id, team_id, owner, name from github_repos where team_id = any(?) order by sort_order, id",
                array(ids), rs -> {
                    repos.computeIfAbsent(rs.getLong("team_id"), k -> new ArrayList<>())
                            .add(new ImportRepo(rs.getLong("id"), rs.getString("owner") + "/" + rs.getString("name")));
                });
        return teams.stream().map(t -> new ImportTeam(t.id(), t.name(), t.archived(),
                milestones.getOrDefault(t.id(), List.of()), repos.getOrDefault(t.id(), List.of()))).toList();
    }

    private static PreparedStatementSetter array(Long[] ids) {
        return ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", ids));
    }

    /** 팀의 템플릿. 팀이 없으면 비어 있어요 */
    public Optional<String> template(long teamId) {
        return jdbc.queryForList("select template from teams where id = ?", String.class, teamId).stream().findFirst();
    }

    public boolean hasMilestone(long teamId, long milestoneId) {
        return !jdbc.queryForList("select id from task_milestones where id = ? and team_id = ?", Long.class,
                milestoneId, teamId).isEmpty();
    }

    /** 끝낸 카드: 끝낸 순서대로 100개까지. milestoneId 가 null 이면 팀 전체 */
    public List<ImportCard> doneCards(long teamId, Long milestoneId) {
        Map<Long, List<String>> steps = new LinkedHashMap<>();
        List<ImportCard> cards = jdbc.query("""
                select id, number, title, completed_at from tasks where team_id = ? and completed_at is not null"""
                        + filter(milestoneId) + " order by completed_at, number limit 100",
                (rs, i) -> {
                    List<String> items = new ArrayList<>();
                    steps.put(rs.getLong("id"), items);
                    return new ImportCard(rs.getInt("number"), rs.getString("title"),
                            rs.getObject("completed_at", OffsetDateTime.class).toInstant(), items);
                }, args(teamId, milestoneId));
        if (cards.isEmpty()) {
            return cards;
        }
        jdbc.query("""
                select t.id as task_id, c.title from unnest(?) as t(id)
                  cross join lateral (select title, position, id from task_checklist_items
                                       where task_id = t.id order by position, id limit 100) c
                 order by t.id, c.position, c.id
                """, array(steps.keySet().toArray(Long[]::new)), rs -> {
            String title = rs.getString("title").strip();
            if (!title.isEmpty() && !title.equals(FollowCards.SETUP_TITLE) && !title.equals(FollowSafe.SKIPPED_STEP)
                    && !SKIPPED_PROMPT.matcher(title).matches()) {
                steps.get(rs.getLong("task_id")).add(title);
            }
        });
        return cards;
    }

    /** 가장 먼저 만든 카드의 날 ~ 가장 늦게 끝낸 날 (서울 날짜). 끝낸 카드가 없으면 null */
    public ImportPeriod period(long teamId, Long milestoneId) {
        return jdbc.query("""
                select (min(created_at) at time zone 'Asia/Seoul')::date as from_day,
                       (max(completed_at) at time zone 'Asia/Seoul')::date as to_day
                  from tasks where team_id = ?""" + filter(milestoneId), rs -> {
            rs.next();
            LocalDate to = rs.getObject("to_day", LocalDate.class);
            if (to == null) {
                return null;
            }
            LocalDate from = rs.getObject("from_day", LocalDate.class);
            if (from.isAfter(to)) {
                from = to;
            }
            return new ImportPeriod(from, to, Math.max(1, ChronoUnit.DAYS.between(from, to) + 1));
        }, args(teamId, milestoneId));
    }

    private static String filter(Long milestoneId) {
        return milestoneId == null ? "" : " and milestone_id = ?";
    }

    private static Object[] args(long teamId, Long milestoneId) {
        return milestoneId == null ? new Object[] {teamId} : new Object[] {teamId, milestoneId};
    }
}

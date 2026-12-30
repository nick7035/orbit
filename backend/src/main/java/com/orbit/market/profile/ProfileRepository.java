package com.orbit.market.profile;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 마켓 프로필 · 포트폴리오 · 인증 지표 · 후기 (market_profiles, portfolios, market_profile_stats, reviews).
 * 배열 칸(categories, skills)은 글자 31번(눈에 안 보이는 구분자)으로 이어 붙여 넘기고 DB 에서 나눠요.
 */
@Repository
public class ProfileRepository {

    static final String SEP = "\u001f";

    /** 프로필 + 이름 (개인이면 회원 이름, 팀이면 팀 이름) */
    static final String PROFILE_SELECT = """
            select p.id, p.owner_type, p.user_id, p.team_id, coalesce(t.name, nullif(u.nickname, ''), u.name) as name, p.headline, p.bio,
                   p.categories, p.skills, p.available, p.is_public, p.created_at, p.avatar_url
              from market_profiles p
              left join users u on u.id = p.user_id
              left join teams t on t.id = p.team_id
            """;

    /** 팀(프로젝트)에서 바로 세는 숫자 */
    private static final String FACTS = """
            t.project_name, t.final_deadline, t.created_at as started_at,
            (select count(*) from team_members m where m.team_id = t.id) as member_count,
            (select count(*) from tasks k where k.team_id = t.id and k.completed_at is not null) as done_tasks,
            (select count(*) from tasks k where k.team_id = t.id) as total_tasks,
            (select count(*) from files f2 where f2.team_id = t.id and f2.deleted_at is null) as file_count
            """;

    private final JdbcTemplate jdbc;

    public ProfileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── 프로필 ──────────────────────────────────────────

    public Optional<ProfileDtos.Profile> find(Long id) {
        return jdbc.query(PROFILE_SELECT + " where p.id = ?", ProfileRepository::profile, id).stream().findFirst();
    }

    public Optional<ProfileDtos.Profile> findByUser(Long userId) {
        return jdbc.query(PROFILE_SELECT + " where p.user_id = ?", ProfileRepository::profile, userId).stream().findFirst();
    }

    public Optional<ProfileDtos.Profile> findByTeam(Long teamId) {
        return jdbc.query(PROFILE_SELECT + " where p.team_id = ?", ProfileRepository::profile, teamId).stream().findFirst();
    }

    /**
     * 내가 속한 팀 (팀 프로필 칸을 보여 주려고).
     * 외주를 진행하려고 자동으로 만든 팀 공간([외주] …)은 빼요. 마켓에서 활동하는 팀이 아니에요
     */
    public List<MyTeam> myTeams(Long userId) {
        return jdbc.query("""
                select t.id, t.name, m.role from team_members m join teams t on t.id = m.team_id
                 where m.user_id = ? and not exists (select 1 from contracts c where c.workspace_team_id = t.id)
                 order by m.joined_at
                """, (rs, i) -> new MyTeam(rs.getLong("id"), rs.getString("name"), rs.getString("role")), userId);
    }

    /** 내가 속한 팀 전부 (외주 팀 공간 포함 — 포트폴리오 후보용) */
    public List<MyTeam> allMyTeams(Long userId) {
        return jdbc.query("""
                select t.id, t.name, m.role from team_members m join teams t on t.id = m.team_id
                 where m.user_id = ? order by m.joined_at
                """, (rs, i) -> new MyTeam(rs.getLong("id"), rs.getString("name"), rs.getString("role")), userId);
    }

    /** 외주 진행용 팀 공간인지 */
    public boolean isContractWorkspace(Long teamId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from contracts where workspace_team_id = ?)", Boolean.class, teamId));
    }

    public record MyTeam(Long teamId, String teamName, String role) {
        public boolean canManage() {
            return "LEADER".equals(role) || "MANAGER".equals(role);
        }
    }

    public Long insert(String ownerType, Long userId, Long teamId, Fields f) {
        return jdbc.queryForObject("""
                insert into market_profiles (owner_type, user_id, team_id, headline, bio, categories, skills, available, is_public,
                                             avatar_url)
                values (?, ?, ?, ?, ?, string_to_array(?, chr(31)), string_to_array(?, chr(31)), ?, ?, ?)
                returning id
                """, Long.class, ownerType, userId, teamId, f.headline(), f.bio(),
                String.join(SEP, f.categories()), String.join(SEP, f.skills()), f.available(), f.isPublic(), f.avatarUrl());
    }

    public void update(Long id, Fields f) {
        jdbc.update("""
                update market_profiles
                   set headline = ?, bio = ?, categories = string_to_array(?, chr(31)), skills = string_to_array(?, chr(31)),
                       available = ?, is_public = ?, avatar_url = ?, updated_at = now()
                 where id = ?
                """, f.headline(), f.bio(), String.join(SEP, f.categories()), String.join(SEP, f.skills()),
                f.available(), f.isPublic(), f.avatarUrl(), id);
    }

    /** 검사를 마친 프로필 값 */
    public record Fields(String headline, String bio, List<String> categories, List<String> skills,
                         boolean available, boolean isPublic, String avatarUrl) {}

    // ── 포트폴리오 ──────────────────────────────────────

    public List<ProfileDtos.Portfolio> portfolios(Long profileId, boolean publicOnly) {
        return jdbc.query("""
                select f.*, t.name as team_name, %s
                  from portfolios f join teams t on t.id = f.team_id
                 where f.profile_id = ? %s
                 order by f.sort_order, f.created_at
                """.formatted(FACTS, publicOnly ? "and f.is_public" : ""), ProfileRepository::portfolio, profileId);
    }

    public Optional<ProfileDtos.Portfolio> portfolio(Long portfolioId) {
        return jdbc.query("""
                select f.*, t.name as team_name, %s
                  from portfolios f join teams t on t.id = f.team_id where f.id = ?
                """.formatted(FACTS), ProfileRepository::portfolio, portfolioId).stream().findFirst();
    }

    /** 포트폴리오로 고를 수 있는 팀들 (프로젝트 숫자 포함) */
    public List<ProjectRow> projects(List<Long> teamIds) {
        if (teamIds.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", teamIds.stream().map(x -> "?").toList());
        return jdbc.query("select t.id, t.name, %s from teams t where t.id in (%s) order by t.created_at desc"
                .formatted(FACTS, in), (rs, i) -> new ProjectRow(rs.getLong("id"), rs.getString("name"), facts(rs)),
                teamIds.toArray());
    }

    public record ProjectRow(Long teamId, String teamName, ProfileDtos.ProjectFacts facts) {}

    /** 같은 프로필·팀이면 고쳐 쓰기 */
    public Long upsertPortfolio(Long profileId, Long teamId, PortfolioFields f) {
        return jdbc.queryForObject("""
                insert into portfolios (profile_id, team_id, title, summary, visibility, is_assignment, is_public,
                                        consent_at, consent_by, sort_order, cover_url)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (profile_id, team_id) do update
                   set title = excluded.title, summary = excluded.summary, visibility = excluded.visibility,
                       is_assignment = excluded.is_assignment, is_public = excluded.is_public,
                       consent_at = excluded.consent_at, consent_by = excluded.consent_by, sort_order = excluded.sort_order,
                       cover_url = excluded.cover_url
                returning id
                """, Long.class, profileId, teamId, f.title(), f.summary(), f.visibility(), f.isAssignment(),
                f.isPublic(), f.consentAt(), f.consentBy(), f.sortOrder(), f.coverUrl());
    }

    public Optional<ExistingPortfolio> existingPortfolio(Long profileId, Long teamId) {
        return jdbc.query("select consent_at, consent_by, cover_url from portfolios where profile_id = ? and team_id = ?",
                (rs, i) -> new ExistingPortfolio(rs.getObject("consent_at", OffsetDateTime.class),
                        (Long) rs.getObject("consent_by"), rs.getString("cover_url")), profileId, teamId).stream().findFirst();
    }

    public record ExistingPortfolio(OffsetDateTime consentAt, Long consentBy, String coverUrl) {}

    public record PortfolioFields(String title, String summary, String visibility, boolean isAssignment,
                                  boolean isPublic, OffsetDateTime consentAt, Long consentBy, int sortOrder,
                                  String coverUrl) {}

    public void deletePortfolio(Long portfolioId) {
        jdbc.update("delete from portfolios where id = ?", portfolioId);
    }

    // ── 인증 지표 · 후기 ─────────────────────────────────

    public ProfileDtos.Stats stats(Long profileId) {
        return jdbc.query("select * from market_profile_stats where profile_id = ?", (rs, i) -> new ProfileDtos.Stats(
                rs.getInt("verified_projects"), rs.getInt("completed_contracts"), rs.getInt("approved_milestones"),
                rs.getInt("on_time_milestones"), rs.getInt("revision_requests"), rs.getInt("repeat_clients"),
                rs.getInt("review_count"), dbl(rs, "avg_rating"), dbl(rs, "first_reply_minutes")), profileId)
                .stream().findFirst().orElse(ProfileDtos.Stats.EMPTY);
    }

    /** 크루원: 크루장 → 매니저 → 크루원, 들어온 순 */
    public List<ProfileDtos.Member> crewMembers(Long teamId) {
        return jdbc.query("""
                select u.id, coalesce(nullif(u.nickname, ''), u.name) as name, u.avatar_url, m.role
                  from team_members m join users u on u.id = m.user_id
                 where m.team_id = ?
                 order by case m.role when 'LEADER' then 0 when 'MANAGER' then 1 else 2 end, m.joined_at
                """, (rs, i) -> new ProfileDtos.Member(rs.getLong("id"), rs.getString("name"),
                rs.getString("avatar_url"), rs.getString("role")), teamId);
    }

    public List<ProfileDtos.Review> reviews(Long profileId) {
        return jdbc.query("""
                select v.id, coalesce(nullif(u.nickname, ''), u.name) as client_name, v.rating, v.content, v.reply, v.created_at, v.replied_at
                  from reviews v left join users u on u.id = v.client_id
                 where v.profile_id = ? and not v.hidden
                 order by v.created_at desc limit 50
                """, (rs, i) -> new ProfileDtos.Review(rs.getLong("id"), rs.getString("client_name"), rs.getInt("rating"),
                rs.getString("content"), rs.getString("reply"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("replied_at", OffsetDateTime.class)), profileId);
    }

    // ── 행 → 모양 ───────────────────────────────────────

    static ProfileDtos.Profile profile(ResultSet rs, int i) throws SQLException {
        return new ProfileDtos.Profile(rs.getLong("id"), rs.getString("owner_type"), (Long) rs.getObject("user_id"),
                (Long) rs.getObject("team_id"), rs.getString("name"), rs.getString("headline"), rs.getString("bio"),
                strings(rs.getArray("categories")), strings(rs.getArray("skills")), rs.getBoolean("available"),
                rs.getBoolean("is_public"), rs.getObject("created_at", OffsetDateTime.class), rs.getString("avatar_url"));
    }

    private static ProfileDtos.Portfolio portfolio(ResultSet rs, int i) throws SQLException {
        return new ProfileDtos.Portfolio(rs.getLong("id"), rs.getLong("profile_id"), rs.getLong("team_id"),
                rs.getString("team_name"), rs.getString("title"), rs.getString("summary"), rs.getString("visibility"),
                rs.getBoolean("is_assignment"), rs.getBoolean("is_public"), rs.getObject("consent_at", OffsetDateTime.class),
                rs.getInt("sort_order"), rs.getString("cover_url"), facts(rs));
    }

    private static ProfileDtos.ProjectFacts facts(ResultSet rs) throws SQLException {
        return new ProfileDtos.ProjectFacts(rs.getString("project_name"), rs.getInt("member_count"),
                rs.getInt("done_tasks"), rs.getInt("total_tasks"), rs.getInt("file_count"),
                rs.getObject("final_deadline", LocalDate.class), rs.getObject("started_at", OffsetDateTime.class));
    }

    public static List<String> strings(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        return Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
    }

    public static Double dbl(ResultSet rs, String col) throws SQLException {
        Object v = rs.getObject(col);
        return v == null ? null : ((Number) v).doubleValue();
    }
}

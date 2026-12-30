package com.orbit.community;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.community.CommunityDtos.AdminContest;
import com.orbit.community.CommunityDtos.AdminEntry;
import com.orbit.community.CommunityDtos.AwardBadge;
import com.orbit.community.CommunityDtos.ContestBadge;
import com.orbit.community.CommunityDtos.ContestSummary;
import com.orbit.community.CommunityDtos.RecipeContest;
import com.orbit.community.CommunityDtos.Author;

/** 콘테스트 · 참가 (V76) · 투표 (V79). 상태는 DB 시각(now())으로 정해요 */
@Repository
public class ContestRepository {

    /** 상태 계산 (c = contests). 발표가 가장 먼저예요 */
    static final String STATUS = "case when c.announced_at is not null then 'ANNOUNCED'"
            + " when now() < c.starts_at then 'UPCOMING'"
            + " when now() < c.ends_at then 'OPEN'"
            + " when c.vote_ends_at is not null and now() < c.vote_ends_at then 'VOTING' else 'JUDGING' end";

    /** 숨기지 않은 참가작 수 (c = contests) */
    private static final String ENTRY_COUNT = "(select count(*) from community.contest_entries e"
            + " join community.recipes r on r.id = e.recipe_id and r.hidden_at is null"
            + " where e.contest_id = c.id)";

    public static final String UPCOMING = "UPCOMING";
    public static final String OPEN = "OPEN";
    public static final String VOTING = "VOTING";
    public static final String JUDGING = "JUDGING";
    public static final String ANNOUNCED = "ANNOUNCED";

    /** 서비스가 규칙을 볼 때 쓰는 줄. 응답으로 내보내지 않아요 */
    public record Head(long id, String title, String description, Instant startsAt, Instant endsAt,
                       Instant announcedAt, String status, long entryCount, Instant voteEndsAt) {
    }

    /** 레시피의 참가 한 줄 (다시 내기 검사) */
    public record EntryRow(long contestId, String status, String award) {
    }

    /** 카드 표시 묶음 */
    public record Badges(ContestBadge latest, List<AwardBadge> awards) {
    }

    private final JdbcTemplate jdbc;

    public ContestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── 읽기 ──

    /** 최근에 시작한 순, 100개까지 */
    public List<ContestSummary> list() {
        return jdbc.query("select c.id, c.title, c.starts_at, c.ends_at, c.vote_ends_at, " + STATUS + " as status, "
                        + ENTRY_COUNT + " as entries from community.contests c"
                        + " order by c.starts_at desc, c.id desc limit 100",
                (rs, i) -> new ContestSummary(rs.getLong("id"), rs.getString("title"), instant(rs, "starts_at"),
                        instant(rs, "ends_at"), rs.getString("status"), rs.getLong("entries"),
                        nullableInstant(rs, "vote_ends_at")));
    }

    /** lock 이 true 면 줄을 잠가요 (for update: 내기 · 마감 · 발표가 서로 기다려요) */
    public Optional<Head> find(long id, boolean lock) {
        return find(id, lock ? " for update of c" : "");
    }

    public Optional<Head> findForVote(long id) {
        return find(id, " for share of c");
    }

    private Optional<Head> find(long id, String lockSql) {
        return jdbc.query("select c.id, c.title, c.description, c.starts_at, c.ends_at, c.announced_at, "
                        + "c.vote_ends_at, "
                        + STATUS + " as status, " + ENTRY_COUNT + " as entries from community.contests c where c.id = ?"
                        + lockSql,
                (rs, i) -> new Head(rs.getLong("id"), rs.getString("title"), rs.getString("description"),
                        instant(rs, "starts_at"), instant(rs, "ends_at"), nullableInstant(rs, "announced_at"),
                        rs.getString("status"), rs.getLong("entries"), nullableInstant(rs, "vote_ends_at")), id)
                .stream().findFirst();
    }

    /** 운영자 목록 */
    public List<AdminContest> adminList() {
        return jdbc.query("select c.id, c.title, c.description, c.starts_at, c.ends_at, c.announced_at, "
                        + "c.vote_ends_at, "
                        + STATUS + " as status, " + ENTRY_COUNT + " as entries, "
                        + "not exists (select 1 from community.contest_entries where contest_id = c.id) as deletable, "
                        + "(select count(*) " + VISIBLE_AWARDS + " and e.contest_id = c.id) as awards, "
                        + "(select count(*) from community.contest_votes v join community.recipes r on r.id = v.recipe_id"
                        + " and r.hidden_at is null where v.contest_id = c.id) as votes"
                        + " from community.contests c order by c.starts_at desc, c.id desc limit 200",
                (rs, i) -> new AdminContest(rs.getLong("id"), rs.getString("title"), rs.getString("description"),
                        instant(rs, "starts_at"), instant(rs, "ends_at"), rs.getString("status"),
                        nullableInstant(rs, "announced_at"), rs.getLong("entries"), rs.getLong("awards"),
                        nullableInstant(rs, "vote_ends_at"), rs.getLong("votes"), rs.getBoolean("deletable")));
    }

    /** 운영자: 참가작 (숨긴 것도). 투표하는 콘테스트는 표 많은 순 먼저, 그다음 상 순 → 낸 순. 500개까지. 표 수는 숨긴 작품이면 0 */
    public List<AdminEntry> adminEntries(long contestId) {
        return jdbc.query("""
                select * from (
                select r.id, r.title, a.nickname, a.avatar, r.hidden_at is not null as hidden, e.award, e.award_order,
                       e.created_at, r.updated_at > c.ends_at as edited, c.vote_ends_at is not null as voting,
                       case when r.hidden_at is null then
                           (select count(*) from community.contest_votes v
                             where v.contest_id = e.contest_id and v.recipe_id = e.recipe_id)
                       else 0 end as wins
                  from community.contest_entries e
                  join community.contests c on c.id = e.contest_id
                  join community.recipes r on r.id = e.recipe_id
                  join community.community_profiles a on a.user_id = r.author_id
                 where e.contest_id = ?) x
                 order by case when voting then wins end desc nulls last, award_order nulls last, created_at desc, id desc
                 limit 500
                """, (rs, i) -> new AdminEntry(rs.getLong("id"), rs.getString("title"),
                new Author(rs.getString("nickname"), rs.getString("avatar")), rs.getBoolean("hidden"), rs.getString("award"),
                rs.getObject("award_order", Integer.class), instant(rs, "created_at"), rs.getBoolean("edited"),
                rs.getLong("wins")), contestId);
    }

    /** 숨기지 않은 참가작의 표 수 (recipe id → 표 수). 표가 없는 작품은 빠져요 */
    public Map<Long, Long> wins(long contestId) {
        Map<Long, Long> out = new HashMap<>();
        jdbc.query("select v.recipe_id, count(*) from community.contest_votes v"
                        + " join community.recipes r on r.id = v.recipe_id and r.hidden_at is null"
                        + " where v.contest_id = ? group by v.recipe_id",
                (ResultSet rs) -> {
                    out.put(rs.getLong(1), rs.getLong(2));
                }, contestId);
        return out;
    }

    // ── 투표 (V79) ──

    public Optional<Long> votableAuthor(long contestId, long recipeId) {
        return jdbc.queryForList("""
                select r.author_id from community.contest_entries e
                  join community.recipes r on r.id = e.recipe_id and r.hidden_at is null
                 where e.contest_id = ? and e.recipe_id = ?
                """, Long.class, contestId, recipeId).stream().findFirst();
    }

    /** 내 표 저장 (있으면 덮어써요) */
    public void vote(long contestId, long userId, long recipeId) {
        jdbc.update("""
                insert into community.contest_votes (contest_id, user_id, recipe_id) values (?, ?, ?)
                on conflict (contest_id, user_id) do update set recipe_id = excluded.recipe_id, voted_at = now()
                """, contestId, userId, recipeId);
    }

    public record Vote(long recipeId, String title) {
    }

    public Optional<Vote> voteOf(long contestId, long userId) {
        return jdbc.query("""
                select v.recipe_id, case when r.hidden_at is null then r.title end
                  from community.contest_votes v join community.recipes r on r.id = v.recipe_id
                 where v.contest_id = ? and v.user_id = ?
                """, (rs, i) -> new Vote(rs.getLong(1), rs.getString(2)), contestId, userId).stream().findFirst();
    }

    public boolean inUnannouncedVote(long recipeId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from community.contest_entries e
                                 join community.contests c on c.id = e.contest_id
                                where e.recipe_id = ? and c.vote_ends_at is not null and c.announced_at is null)
                """, Boolean.class, recipeId));
    }

    /** 투표 중일 때만 투표를 지금 끝내요. 바뀐 줄이 없으면 false */
    public boolean closeVoteNow(long id) {
        return jdbc.update("update community.contests set vote_ends_at = now(), updated_at = now()"
                + " where id = ? and ends_at <= now() and vote_ends_at > now() and announced_at is null", id) == 1;
    }

    /** 이 회차의 상 (recipe id → 상 이름), 보여 줄 순서대로 */
    public Map<Long, String> awards(long contestId) {
        Map<Long, String> out = new LinkedHashMap<>();
        jdbc.query("select recipe_id, award from community.contest_entries where contest_id = ? and award is not null"
                        + " order by award_order, recipe_id",
                (ResultSet rs) -> {
                    out.put(rs.getLong(1), rs.getString(2));
                }, contestId);
        return out;
    }

    /** 이 사람이 이 회차에 낸 레시피 */
    public Optional<Long> entryOf(long contestId, long authorId) {
        return jdbc.queryForList("select recipe_id from community.contest_entries where contest_id = ? and author_id = ?",
                Long.class, contestId, authorId).stream().findFirst();
    }

    /** 레시피가 나간 회차들 (다시 내기 검사) */
    public List<EntryRow> entriesOf(long recipeId) {
        return jdbc.query("select c.id, " + STATUS + " as status, e.award from community.contest_entries e"
                        + " join community.contests c on c.id = e.contest_id where e.recipe_id = ?",
                (rs, i) -> new EntryRow(rs.getLong(1), rs.getString(2), rs.getString(3)), recipeId);
    }

    /** 상세의 나간 회차들, 최근 순. 상은 발표 뒤에만 */
    public List<RecipeContest> ofRecipe(long recipeId) {
        return jdbc.query("select c.id, c.title, " + STATUS + " as status,"
                        + " case when c.announced_at is not null then e.award end as award,"
                        + " r.updated_at > c.ends_at as edited"
                        + " from community.contest_entries e"
                        + " join community.contests c on c.id = e.contest_id"
                        + " join community.recipes r on r.id = e.recipe_id"
                        + " where e.recipe_id = ? order by c.starts_at desc, c.id desc",
                (rs, i) -> new RecipeContest(rs.getLong("id"), rs.getString("title"), rs.getString("status"),
                        rs.getString("award"), rs.getBoolean("edited")), recipeId);
    }

    /** 카드들의 콘테스트 표시를 한 번에 읽어요 */
    public Map<Long, Badges> badges(Collection<Long> recipeIds) {
        Map<Long, Badges> out = new HashMap<>();
        if (recipeIds.isEmpty()) {
            return out;
        }
        Map<Long, ContestBadge> latest = new HashMap<>();
        Map<Long, List<AwardBadge>> awards = new HashMap<>();
        jdbc.query(con -> {
            var ps = con.prepareStatement("select e.recipe_id, c.id, c.title,"
                    + " case when c.announced_at is not null then e.award end as award"
                    + " from community.contest_entries e join community.contests c on c.id = e.contest_id"
                    + " where e.recipe_id = any(?) order by e.recipe_id, c.starts_at desc, c.id desc");
            ps.setArray(1, con.createArrayOf("bigint", recipeIds.toArray()));
            return ps;
        }, (ResultSet rs) -> {
            long recipeId = rs.getLong(1);
            long contestId = rs.getLong(2);
            String title = rs.getString(3);
            String award = rs.getString(4);
            latest.putIfAbsent(recipeId, new ContestBadge(contestId, title, award));
            if (award != null) {
                awards.computeIfAbsent(recipeId, k -> new ArrayList<>()).add(new AwardBadge(contestId, title, award));
            }
        });
        for (Long id : recipeIds) {
            out.put(id, new Badges(latest.get(id), List.copyOf(awards.getOrDefault(id, List.of()))));
        }
        return out;
    }

    // ── 쓰기 (운영자) ──

    public long insert(String title, String description, Instant startsAt, Instant endsAt,
                       Instant voteEndsAt, long adminId) {
        return jdbc.queryForObject("insert into community.contests (title, description, starts_at, ends_at,"
                        + " judging, vote_ends_at, created_by)"
                        + " values (?, ?, ?, ?, 'USER', ?, ?) returning id", Long.class,
                title, description, ts(startsAt), ts(endsAt), nullableTs(voteEndsAt), adminId);
    }

    public void update(long id, String title, String description, Instant startsAt, Instant endsAt,
                       Instant voteEndsAt) {
        jdbc.update("update community.contests set title = ?, description = ?, starts_at = ?, ends_at = ?,"
                        + " vote_ends_at = ?, updated_at = now() where id = ?",
                title, description, ts(startsAt), ts(endsAt), nullableTs(voteEndsAt), id);
    }

    /** 진행 중일 때만 지금으로 마감. 바뀐 줄이 없으면 false */
    public boolean closeNow(long id) {
        return jdbc.update("update community.contests set ends_at = now(), updated_at = now()"
                + " where id = ? and starts_at < now() and ends_at > now() and announced_at is null", id) == 1;
    }

    public void delete(long id) {
        jdbc.update("delete from community.contests where id = ?", id);
    }

    public boolean hasEntries(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from community.contest_entries where contest_id = ?)", Boolean.class, id));
    }

    private static final String VISIBLE_AWARDS = "from community.contest_entries e"
            + " join community.recipes r on r.id = e.recipe_id where r.hidden_at is null and e.award is not null";

    public boolean hasAwards(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 " + VISIBLE_AWARDS
                + " and e.contest_id = ?)", Boolean.class, id));
    }

    public void announce(long id, boolean on) {
        jdbc.update("update community.contests set announced_at = "
                + (on ? "greatest(now(), coalesce(vote_ends_at, ends_at))" : "null")
                + ", updated_at = now() where id = ?", id);
    }

    /** 참가작인데 설계도가 숨겨져 있으면 true (발표해도 수상작에 안 보여서 상을 못 줘요) */
    public boolean isHiddenEntry(long contestId, long recipeId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from community.contest_entries e
                                 join community.recipes r on r.id = e.recipe_id and r.hidden_at is not null
                                where e.contest_id = ? and e.recipe_id = ?)
                """, Boolean.class, contestId, recipeId));
    }

    /** 다른 작품이 이미 이 상을 받았는지 (숨긴 작품도 봐요. 되살리면 다시 보이니까요) */
    public boolean hasOtherAward(long contestId, long recipeId, String award) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from community.contest_entries"
                + " where contest_id = ? and recipe_id <> ? and award = ?)", Boolean.class, contestId, recipeId, award));
    }

    /** 참가작이 아니면 false */
    public boolean setAward(long contestId, long recipeId, String award, Integer order) {
        return jdbc.update("update community.contest_entries set award = ?, award_order = ?"
                + " where contest_id = ? and recipe_id = ?", award, order, contestId, recipeId) == 1;
    }

    // ── 쓰기 (참가) ──

    public void enter(long contestId, long recipeId, long authorId) {
        jdbc.update("insert into community.contest_entries (contest_id, recipe_id, author_id) values (?, ?, ?)",
                contestId, recipeId, authorId);
    }

    public void withdraw(long contestId, long recipeId) {
        jdbc.update("delete from community.contest_entries where contest_id = ? and recipe_id = ?", contestId, recipeId);
    }

    // ── 도우미 ──

    private static Timestamp ts(Instant at) {
        return Timestamp.from(at);
    }

    private static Timestamp nullableTs(Instant at) {
        return at == null ? null : Timestamp.from(at);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static Instant nullableInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}

package com.orbit.community;

import java.sql.Array;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.support.AbstractSqlTypeValue;
import org.springframework.stereotype.Repository;

import com.orbit.community.CommunityDtos.Author;
import com.orbit.community.CommunityDtos.Card;
import com.orbit.community.CommunityDtos.Prompt;
import com.orbit.community.CommunityDtos.RecipeForm;
import com.orbit.community.CommunityDtos.Role;
import com.orbit.community.CommunityDtos.SetupReviewItem;

/** 레시피·프롬프트·설정·좋아요·저장 (V73). orbit.users 는 읽지 않아요 */
@Repository
public class RecipeRepository {

    /**
     * 보이는지 규칙은 여기 한 곳이에요. 숨긴 글은 쓴 사람만 봐요.
     * 물음표에 로그인 안 한 사람(null)이 들어가면 숨기지 않은 글만 남아요.
     */
    private static final String VISIBLE = "(r.hidden_at is null or r.author_id = ?)";

    /** 목록에는 숨긴 글이 쓴 사람에게도 안 나와요 */
    private static final String LISTED = "r.hidden_at is null";

    /** 잠그는 방법: 고치기·지우기는 UPDATE, 질문 달기는 COMMENT (좋아요는 막지 않아요) */
    public enum Lock {
        NONE(""), UPDATE(" for update"), COMMENT(" for no key update"), SHARE(" for share");

        private final String sql;

        Lock(String sql) {
            this.sql = sql;
        }
    }

    /** 권한 확인에 쓰는 줄. 응답으로 내보내지 않아요 */
    public record Head(long id, long authorId, boolean hidden, String siteUrl, Instant updatedAt) {
    }

    /** 상세의 재료. 응답으로 내보내지 않아요 */
    public record Row(long authorId, String nickname, String avatar, String title, String category, String siteUrl, String repoUrl,
                      List<String> tools, List<String> models, List<String> stacks, String effort, String plan,
                      String costNote, String durationNote, Integer promptCount, String experience, String workflow,
                      String deployNote, String envNames, String stuckNote, String stuckBad, String stuckFixed,
                      boolean hidden, Instant createdAt, Instant updatedAt, long likeCount, long saveCount,
                      long commentCount, boolean liked, boolean saved) {
    }

    /** 링크 미리보기에 쓰는 것만. 응답으로 내보내지 않아요 */
    public record OgRow(long id, String title, String nickname, List<String> tools, List<String> models,
                        int promptCount, String cover) {
    }

    /** 상세의 설정 한 줄. 지문은 읽지 않아요. review 는 대상이면 PENDING · APPROVED · REJECTED, 아니면 null */
    public record SetupRow(String kind, String name, String note, String content, String url, String source,
                           String review, String reason) {
    }

    public record SetupReviewListing(List<SetupReviewItem> items, boolean hasNext) {
    }

    /** 운영자 확인 대상 칸: MCP · SKILL · PLUGIN · RULE_FILE · SUBAGENT 에 내용이나 링크가 있는 것 (s = recipe_setups) */
    static final String SETUP_TARGET =
            "s.kind in ('MCP','SKILL','PLUGIN','RULE_FILE','SUBAGENT') and (s.content is not null or s.url is not null)";

    /** 설정 줄의 확인 결과를 붙이는 join. 지문은 DB 함수에서만 만들어요 (sr = recipe_setup_reviews) */
    private static final String SETUP_REVIEW_JOIN = " left join community.recipe_setup_reviews sr"
            + " on sr.recipe_id = s.recipe_id and sr.review_key = community.setup_review_key(s.kind, s.content, s.url)";

    public record Listing(List<Card> items, boolean hasNext) {
    }

    static final int PAGE_SIZE = 24;

    private final JdbcTemplate jdbc;
    private final ContestRepository contests;

    public RecipeRepository(JdbcTemplate jdbc, ContestRepository contests) {
        this.jdbc = jdbc;
        this.contests = contests;
    }

    /** userId 가 볼 수 있는 레시피. 없으면 empty */
    public Optional<Head> visible(long recipeId, Long userId, Lock lock) {
        return visible(recipeId, userId, false, lock);
    }

    /** admin 이면 숨긴 글도 읽을 수 있어요 (운영자의 읽기 전용) */
    public Optional<Head> visible(long recipeId, Long userId, boolean admin, Lock lock) {
        return jdbc.query("select r.id, r.author_id, r.hidden_at is not null, r.site_url, r.updated_at "
                        + "from community.recipes r "
                        + "where r.id = ? and (" + (admin ? "true or " : "") + VISIBLE + ")" + lock.sql,
                (rs, i) -> new Head(rs.getLong(1), rs.getLong(2), rs.getBoolean(3), rs.getString(4),
                        instant(rs, "updated_at")), recipeId, userId)
                .stream().findFirst();
    }

    /** 링크 미리보기용: 숨기지 않은 글만 한 번의 쿼리로 읽어요. 숨김 · 삭제 · 없음은 모두 empty */
    public Optional<OgRow> findOg(long id) {
        return jdbc.query("""
                select r.id, r.title, a.nickname, r.tools, r.models,
                       (select count(*) from community.recipe_prompts x where x.recipe_id = r.id) as prompt_items,
                       (select i.token from community.recipe_images i
                         where i.recipe_id = r.id order by i.position, i.id limit 1) as cover
                  from community.recipes r join community.community_profiles a on a.user_id = r.author_id
                 where r.id = ? and r.hidden_at is null
                """, (rs, i) -> new OgRow(rs.getLong("id"), rs.getString("title"), rs.getString("nickname"),
                strings(rs, "tools"), strings(rs, "models"), rs.getInt("prompt_items"), rs.getString("cover")), id)
                .stream().findFirst();
    }

    // ── 목록 ──

    public Listing list(Long userId, String q, String tool, String category, String sort, boolean multi, int page) {
        List<Object> args = new ArrayList<>();
        String from = "community.recipes r";
        String key = "r.id";
        String key2 = "0";
        boolean weekly = "weekly".equals(sort);
        if ("popular".equals(sort)) {
            from += " left join (select recipe_id, count(*) as n from community.recipe_likes group by recipe_id) l"
                    + " on l.recipe_id = r.id";
            key = "coalesce(l.n, 0)";
        } else if (weekly) {
            // 이번 주 점수 = 최근 7일 좋아요 + 최근 7일 남의 발사(사람 수) × 2, 같으면 전체 좋아요 순
            from += " left join (select recipe_id, count(*) as total,"
                    + " count(*) filter (where created_at >= now() - interval '7 days') as week"
                    + " from community.recipe_likes group by recipe_id) lk on lk.recipe_id = r.id"
                    + " left join (select f.recipe_id, count(distinct f.user_id) as n"
                    + " from community.recipe_follows f join community.recipes fr on fr.id = f.recipe_id"
                    + " where f.created_at >= now() - interval '7 days' and f.user_id <> fr.author_id"
                    + " group by f.recipe_id) wf on wf.recipe_id = r.id";
            key = "coalesce(lk.week, 0) + 2 * coalesce(wf.n, 0)";
            key2 = "coalesce(lk.total, 0)";
        }
        StringBuilder where = new StringBuilder(LISTED);
        if (weekly) {
            // 활동이 있는 설계도만
            where.append(" and (coalesce(lk.week, 0) > 0 or coalesce(wf.n, 0) > 0 or coalesce(lk.total, 0) > 0)");
        }
        if (tool != null) {
            where.append(" and r.tools @> array[?]::text[]");
            args.add(tool);
        }
        if (category != null) {
            where.append(" and r.category = ?");
            args.add(category);
        }
        if (multi) {
            // 역할 줄은 늘 1번부터 빈틈없이 있어서 2번이 있으면 2줄 이상이에요
            where.append(" and exists (select 1 from community.recipe_roles x where x.recipe_id = r.id"
                    + " and x.position = 2)");
        }
        if (q != null) {
            // \ 를 가장 먼저 바꿔야 % 와 _ 앞에 붙인 \ 가 다시 바뀌지 않아요
            String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            where.append(" and (r.title ilike ?"
                    + " or exists (select 1 from unnest(r.tools || r.models || r.stacks) as word where word ilike ?)"
                    + " or exists (select 1 from community.recipe_setups s where s.recipe_id = r.id and s.name ilike ?))");
            args.add(like);
            args.add(like);
            args.add(like);
        }
        return cards(userId, from, where.toString(), key, key2, args, page);
    }

    public Listing byAuthor(long authorId, Long userId, String sort, int page) {
        List<Object> args = new ArrayList<>();
        args.add(authorId);
        String key = "popular".equals(sort)
                ? "(select count(*) from community.recipe_likes l where l.recipe_id = r.id)" : "r.id";
        return cards(userId, "community.recipes r", LISTED + " and r.author_id = ?", key, "0", args, page);
    }

    public Listing mine(long userId, int page) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        // 내가 올린 글은 숨겨져도 찾을 수 있게 이 목록에서만 LISTED를 쓰지 않아요.
        return cards(userId, "community.recipes r", "r.author_id = ?", "r.id", "0", args, page);
    }

    /** 저장한 레시피, 최근에 저장한 순 */
    public Listing saved(long userId, int page) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        return cards(userId, "community.recipes r join community.recipe_saves sv on sv.recipe_id = r.id"
                + " and sv.user_id = ?", LISTED, "sv.created_at", "0", args, page);
    }

    /** 콘테스트 참가작은 투표 중에만 사람마다 순서를 섞어요. 숨긴 글은 빠져요 */
    public Listing contestEntries(long contestId, Long userId, int page, boolean voting) {
        List<Object> args = new ArrayList<>();
        String order = "ce.created_at";
        if (voting) {
            // 정렬 값이 SQL 에서 콘테스트 번호보다 앞에 나와서 먼저 넣어요
            order = "md5(r.id::text || ?::text)";
            args.add(":" + contestId + ":" + (userId == null ? 0 : userId));
        }
        args.add(contestId);
        return cards(userId, "community.recipes r join community.contest_entries ce on ce.recipe_id = r.id"
                + " and ce.contest_id = ?", LISTED, order, "0", args, page);
    }

    /** 콘테스트 수상작, 보여 줄 순서대로 (24개까지). 숨긴 글은 빠져요 */
    public List<Card> contestWinners(long contestId, Long userId) {
        List<Object> args = new ArrayList<>();
        args.add(contestId);
        // 큰 값이 앞에 오는 정렬이라 순서에 - 를 붙여요
        return cards(userId, "community.recipes r join community.contest_entries ce on ce.recipe_id = r.id"
                + " and ce.contest_id = ? and ce.award is not null", LISTED, "-ce.award_order", "0", args, 0).items();
    }

    /** 먼저 한 쪽을 고르고, 고른 줄에만 개수와 첫 사진을 붙여요 */
    private Listing cards(Long userId, String from, String where, String key, String key2, List<Object> args, int page) {
        args.add(PAGE_SIZE + 1);
        args.add((long) page * PAGE_SIZE);
        args.add(userId);
        args.add(userId);
        String sql = """
                with picked as (
                    select r.id, r.author_id, r.title, r.category, r.tools, r.models, r.created_at,
                           r.hidden_at is not null as hidden, %s as sort_key, %s as sort_key2
                      from %s
                     where %s
                     order by sort_key desc, sort_key2 desc, r.id desc
                     limit ? offset ?)
                select p.id, p.title, p.category, p.tools, p.models, p.created_at, p.hidden, a.nickname, a.avatar,
                       (select i.token from community.recipe_images i
                         where i.recipe_id = p.id order by i.position, i.id limit 1) as cover,
                       (select count(*) from community.recipe_prompts x where x.recipe_id = p.id) as prompt_items,
                       (select count(*) from community.recipe_setups x
                         where x.recipe_id = p.id and x.kind = 'MCP') as mcp,
                       (select count(*) from community.recipe_setups x
                         where x.recipe_id = p.id and x.kind = 'SKILL') as skill,
                       (select count(*) from community.recipe_roles x where x.recipe_id = p.id) as roles,
                       (select count(*) from community.recipe_likes x where x.recipe_id = p.id) as likes,
                       (select count(*) from community.recipe_saves x where x.recipe_id = p.id) as saves,
                       (select count(*) from community.recipe_comments x
                         where x.recipe_id = p.id and x.deleted_at is null and x.hidden_at is null) as comments,
                       (select count(distinct x.user_id) from community.recipe_follows x
                         where x.recipe_id = p.id) as followers,
                       exists (select 1 from community.recipe_likes x
                                where x.recipe_id = p.id and x.user_id = ?) as liked,
                       exists (select 1 from community.recipe_saves x
                                where x.recipe_id = p.id and x.user_id = ?) as saved
                  from picked p join community.community_profiles a on a.user_id = p.author_id
                 order by p.sort_key desc, p.sort_key2 desc, p.id desc
                """.formatted(key, key2, from, where);
        List<Card> items = jdbc.query(sql, (rs, i) -> {
            boolean hidden = rs.getBoolean("hidden");
            String cover = hidden ? null : rs.getString("cover");
            return new Card(rs.getLong("id"), rs.getString("title"), rs.getString("category"),
                    cover == null ? null : ImageRepository.url(cover), new Author(rs.getString("nickname"), rs.getString("avatar")),
                    strings(rs, "tools"), strings(rs, "models"), rs.getInt("prompt_items"), rs.getInt("mcp"),
                    rs.getInt("skill"), rs.getInt("roles"), rs.getLong("likes"), rs.getLong("saves"), rs.getLong("comments"),
                    rs.getLong("followers"), instant(rs, "created_at"), rs.getBoolean("liked"), rs.getBoolean("saved"),
                    hidden, null, List.of());
        }, args.toArray());
        boolean hasNext = items.size() > PAGE_SIZE;
        List<Card> page1 = hasNext ? items.subList(0, PAGE_SIZE) : items;
        // 콘테스트 표시(V76)는 고른 카드에만 한 번에 붙여요
        var badges = contests.badges(page1.stream().map(Card::id).toList());
        List<Card> shown = page1.stream().map(c -> {
            var b = badges.get(c.id());
            return b == null ? c : c.withContest(b.latest(), b.awards());
        }).toList();
        return new Listing(shown, hasNext);
    }

    // ── 상세 ──

    /** visible 을 먼저 통과한 레시피만 읽어요. 그 사이 지워졌으면 empty */
    public Optional<Row> find(long id, Long userId) {
        return jdbc.query("""
                select r.*, a.nickname, a.avatar,
                       (select count(*) from community.recipe_likes x where x.recipe_id = r.id) as likes,
                       (select count(*) from community.recipe_saves x where x.recipe_id = r.id) as saves,
                       (select count(*) from community.recipe_comments x
                         where x.recipe_id = r.id and x.deleted_at is null and x.hidden_at is null) as comments,
                       exists (select 1 from community.recipe_likes x
                                where x.recipe_id = r.id and x.user_id = ?) as liked,
                       exists (select 1 from community.recipe_saves x
                                where x.recipe_id = r.id and x.user_id = ?) as saved
                  from community.recipes r join community.community_profiles a on a.user_id = r.author_id
                 where r.id = ?
                """, (rs, i) -> new Row(rs.getLong("author_id"), rs.getString("nickname"), rs.getString("avatar"), rs.getString("title"),
                rs.getString("category"), rs.getString("site_url"), rs.getString("repo_url"), strings(rs, "tools"), strings(rs, "models"),
                strings(rs, "stacks"), rs.getString("effort"), rs.getString("plan"), rs.getString("cost_note"),
                rs.getString("duration_note"), rs.getObject("prompt_count", Integer.class),
                rs.getString("experience"), rs.getString("workflow"), rs.getString("deploy_note"),
                rs.getString("env_names"), rs.getString("stuck_note"), rs.getString("stuck_bad"),
                rs.getString("stuck_fixed"), rs.getObject("hidden_at") != null, instant(rs, "created_at"),
                instant(rs, "updated_at"), rs.getLong("likes"), rs.getLong("saves"), rs.getLong("comments"),
                rs.getBoolean("liked"), rs.getBoolean("saved")), userId, userId, id)
                .stream().findFirst();
    }

    public List<Prompt> prompts(long recipeId) {
        return jdbc.query("select body, result_note from community.recipe_prompts where recipe_id = ? order by position",
                (rs, i) -> new Prompt(rs.getString(1), rs.getString(2)), recipeId);
    }

    /** 역할 줄, 순서대로 */
    public List<Role> roles(long recipeId) {
        return jdbc.query("select role, tool, model, effort, note from community.recipe_roles "
                        + "where recipe_id = ? order by position",
                (rs, i) -> new Role(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)), recipeId);
    }

    public List<SetupRow> setups(long recipeId) {
        return jdbc.query("select s.kind, s.name, s.note, s.content, s.url, s.source, "
                        + "case when " + SETUP_TARGET + " then coalesce(sr.status, 'PENDING') end, "
                        + "case when sr.status = 'REJECTED' then sr.reason end "
                        + "from community.recipe_setups s" + SETUP_REVIEW_JOIN
                        + " where s.recipe_id = ? order by s.position",
                (rs, i) -> new SetupRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8)), recipeId);
    }

    // ── 설정 확인 (운영자) ──

    /** 숨기지 않은 레시피 줄을 잠가요(수정 · 삭제 · 숨김과 같은 잠금). 쓴 사람 번호, 없거나 숨겼으면 비어요 */
    public java.util.Optional<Long> lockVisibleRecipe(long id) {
        return jdbc.queryForList("select author_id from community.recipes where id = ? and hidden_at is null for update",
                Long.class, id).stream().findFirst();
    }

    /** 확인 대상 칸의 이름과 내용 */
    public record KeySetup(String name, String content) {
    }

    /** 같은 지문의 칸이 여럿이면 첫 칸 */
    public java.util.Optional<KeySetup> setupByKey(long recipeId, String reviewKey) {
        return jdbc.query("select s.name, s.content from community.recipe_setups s where s.recipe_id = ? and "
                        + SETUP_TARGET + " and community.setup_review_key(s.kind, s.content, s.url) = ? "
                        + "order by s.position limit 1",
                (rs, i) -> new KeySetup(rs.getString("name"), rs.getString("content")), recipeId, reviewKey)
                .stream().findFirst();
    }

    /** 지금 저장된 확인 결과 (APPROVED | REJECTED). 대기면 비어요 */
    public java.util.Optional<String> setupReviewStatus(long recipeId, String reviewKey) {
        return jdbc.queryForList("select status from community.recipe_setup_reviews where recipe_id = ? "
                + "and review_key = ?", String.class, recipeId, reviewKey).stream().findFirst();
    }

    /** 지문이 같아도 이름·메모가 다른 칸이 있어 position도 함께 봐요 */
    public java.util.Optional<CommunityDtos.SetupForm> setupForOpinion(long recipeId, int position, String key) {
        return jdbc.query("""
                select s.kind, s.name, s.note, s.content, s.url, s.source
                  from community.recipe_setups s
                  join community.recipes r on r.id = s.recipe_id and r.hidden_at is null
                 where s.recipe_id = ? and s.position = ? and community.setup_review_key(s.kind, s.content, s.url) = ?
                """ + " and " + SETUP_TARGET, (rs, i) -> new CommunityDtos.SetupForm(rs.getString("kind"),
                rs.getString("name"), rs.getString("note"), rs.getString("content"), rs.getString("url"),
                rs.getString("source")), recipeId, position, key).stream().findFirst();
    }

    /** 같은 요청을 다시 보내도 같은 결과예요. reason 은 거절일 때만 */
    public void saveSetupReview(long recipeId, String reviewKey, String status, String reason, long adminId) {
        jdbc.update("insert into community.recipe_setup_reviews (recipe_id, review_key, status, reason, reviewed_by) "
                + "values (?, ?, ?, ?, ?) on conflict (recipe_id, review_key) do update set status = excluded.status, "
                + "reason = excluded.reason, reviewed_by = excluded.reviewed_by, reviewed_at = now()",
                recipeId, reviewKey, status, reason, adminId);
    }

    /** status: PENDING | APPROVED | REJECTED. 숨기지 않은 레시피의 대상 칸만 */
    public SetupReviewListing setupReviews(String status, int page) {
        boolean pending = "PENDING".equals(status);
        String order = pending ? "r.id desc, s.position" : "sr.reviewed_at desc, r.id desc, s.position";
        String sql = """
                select r.id, r.title, a.nickname, a.avatar, s.position, s.kind, s.name, s.note, s.content, s.url, s.source,
                       community.setup_review_key(s.kind, s.content, s.url) as review_key,
                       coalesce(sr.status, 'PENDING') as status, sr.reason, sr.reviewed_at
                  from community.recipe_setups s
                  join community.recipes r on r.id = s.recipe_id and r.hidden_at is null
                  join community.community_profiles a on a.user_id = r.author_id
                """ + SETUP_REVIEW_JOIN + " where " + SETUP_TARGET
                + (pending ? " and sr.status is null" : " and sr.status = ?")
                + " order by " + order + " limit ? offset ?";
        List<Object> args = new ArrayList<>();
        if (!pending) {
            args.add(status);
        }
        args.add(PAGE_SIZE + 1);
        args.add((long) page * PAGE_SIZE);
        List<SetupReviewItem> found = jdbc.query(sql, (rs, i) -> {
            OffsetDateTime at = rs.getObject("reviewed_at", OffsetDateTime.class);
            return new SetupReviewItem(rs.getLong("id"), rs.getString("title"), new Author(rs.getString("nickname"), rs.getString("avatar")),
                    rs.getInt("position"), rs.getString("kind"), rs.getString("name"), rs.getString("note"),
                    rs.getString("content"), rs.getString("url"), rs.getString("source"), rs.getString("review_key"),
                    rs.getString("status"), rs.getString("reason"), at == null ? null : at.toInstant(),
                    i < PAGE_SIZE ? SetupRisk.scan(rs.getString("name"), rs.getString("note"), rs.getString("content"),
                            rs.getString("url"), rs.getString("source")) : List.of());
        }, args.toArray());
        boolean hasNext = found.size() > PAGE_SIZE;
        return new SetupReviewListing(hasNext ? List.copyOf(found.subList(0, PAGE_SIZE)) : found, hasNext);
    }

    // ── 쓰기 (트랜잭션 안에서) ──

    public long insert(long authorId, RecipeForm f) {
        return jdbc.queryForObject("""
                insert into community.recipes (author_id, title, category, site_url, repo_url, tools, models, stacks, effort,
                        plan, cost_note, duration_note, prompt_count, experience, workflow, deploy_note, env_names,
                        stuck_note, stuck_bad, stuck_fixed)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                returning id""", Long.class,
                authorId, f.title(), f.category(), f.siteUrl(), f.repoUrl(), array(f.tools()), array(f.models()), array(f.stacks()),
                f.effort(), f.plan(), f.costNote(), f.durationNote(), f.promptCount(), f.experience(), f.workflow(),
                f.deployNote(), f.envNames(), f.stuckNote(), f.stuckBad(), f.stuckFixed());
    }

    /** 숨김(hidden_at)은 고쳐도 그대로예요 */
    public void update(long id, RecipeForm f) {
        jdbc.update("""
                update community.recipes set title = ?, category = coalesce(?, category), site_url = ?, repo_url = ?, tools = ?, models = ?, stacks = ?,
                       effort = ?, plan = ?, cost_note = ?, duration_note = ?, prompt_count = ?, experience = ?,
                       workflow = ?, deploy_note = ?, env_names = ?, stuck_note = ?, stuck_bad = ?, stuck_fixed = ?,
                       updated_at = now()
                 where id = ?""",
                f.title(), f.category(), f.siteUrl(), f.repoUrl(), array(f.tools()), array(f.models()), array(f.stacks()),
                f.effort(), f.plan(), f.costNote(), f.durationNote(), f.promptCount(), f.experience(), f.workflow(),
                f.deployNote(), f.envNames(), f.stuckNote(), f.stuckBad(), f.stuckFixed(), id);
    }

    /** 프롬프트·설정·역할 목록을 통째로 바꿔요 */
    public void replaceItems(long recipeId, RecipeForm f) {
        jdbc.update("delete from community.recipe_prompts where recipe_id = ?", recipeId);
        jdbc.update("delete from community.recipe_setups where recipe_id = ?", recipeId);
        jdbc.update("delete from community.recipe_roles where recipe_id = ?", recipeId);
        List<Object[]> prompts = new ArrayList<>();
        for (int i = 0; i < f.prompts().size(); i++) {
            var p = f.prompts().get(i);
            prompts.add(new Object[] {recipeId, i + 1, p.body(), p.resultNote()});
        }
        jdbc.batchUpdate("insert into community.recipe_prompts (recipe_id, position, body, result_note) "
                + "values (?, ?, ?, ?)", prompts);
        List<Object[]> setups = new ArrayList<>();
        for (int i = 0; i < f.setups().size(); i++) {
            var s = f.setups().get(i);
            setups.add(new Object[] {recipeId, i + 1, s.kind(), s.name(), s.note(), s.content(), s.url(), s.source()});
        }
        jdbc.batchUpdate("insert into community.recipe_setups (recipe_id, position, kind, name, note, content, url, "
                + "source) values (?, ?, ?, ?, ?, ?, ?, ?)", setups);
        List<Object[]> roles = new ArrayList<>();
        for (int i = 0; i < f.roles().size(); i++) {
            var r = f.roles().get(i);
            roles.add(new Object[] {recipeId, i + 1, r.role(), r.tool(), r.model(), r.effort(), r.note()});
        }
        jdbc.batchUpdate("insert into community.recipe_roles (recipe_id, position, role, tool, model, effort, note) "
                + "values (?, ?, ?, ?, ?, ?, ?)", roles);
    }

    public void delete(long id) {
        jdbc.update("delete from community.recipes where id = ?", id);
    }

    // ── 좋아요·저장 ──

    public void like(long recipeId, long userId, boolean on) {
        toggle("community.recipe_likes", recipeId, userId, on);
    }

    public void save(long recipeId, long userId, boolean on) {
        toggle("community.recipe_saves", recipeId, userId, on);
    }

    public long likeCount(long recipeId) {
        return jdbc.queryForObject("select count(*) from community.recipe_likes where recipe_id = ?", Long.class,
                recipeId);
    }

    public long saveCount(long recipeId) {
        return jdbc.queryForObject("select count(*) from community.recipe_saves where recipe_id = ?", Long.class,
                recipeId);
    }

    /** table 은 위의 두 상수뿐이에요. 두 번 눌러도 같은 결과 */
    private void toggle(String table, long recipeId, long userId, boolean on) {
        String sql = on
                ? "insert into " + table + " (recipe_id, user_id) values (?, ?) on conflict do nothing"
                : "delete from " + table + " where recipe_id = ? and user_id = ?";
        jdbc.update(sql, recipeId, userId);
    }

    // ── 도우미 ──

    static Object array(List<String> values) {
        return new AbstractSqlTypeValue() {
            @Override
            protected Object createTypeValue(Connection connection, int sqlType, String typeName) throws SQLException {
                return connection.createArrayOf("text", values.toArray());
            }
        };
    }

    static List<String> strings(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return List.of((String[]) array.getArray());
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}

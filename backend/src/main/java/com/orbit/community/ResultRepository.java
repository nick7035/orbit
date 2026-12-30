package com.orbit.community;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** "이 설계도로 만들었어요" 결과물 (community.recipe_results) */
@Repository
public class ResultRepository {

    static final int PAGE_SIZE = 12;

    /** DB 줄. 응답으로 내보내지 않아요 */
    public record Row(long id, long recipeId, long authorId, String nickname, String avatar, String siteUrl, String note,
                      List<String> tools, List<String> models, String effort, Instant createdAt, Instant updatedAt,
                      boolean hidden, boolean deleted) {
    }

    private static final String SELECT = "select x.id, x.recipe_id, x.author_id, p.nickname, p.avatar, x.site_url, x.note, "
            + "x.tools, x.models, x.effort, "
            + "x.created_at, x.updated_at, x.hidden_at is not null as hidden, x.deleted_at is not null as deleted "
            + "from community.recipe_results x join community.community_profiles p on p.user_id = x.author_id ";

    /** 목록에 보일 줄: 지운 것은 누구에게도, 숨긴 것은 운영자에게만 */
    private static String shown(boolean admin) {
        return "x.recipe_id = ? and x.deleted_at is null" + (admin ? "" : " and x.hidden_at is null");
    }

    private final JdbcTemplate jdbc;

    public ResultRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private List<Row> rows(String where, Object... args) {
        return jdbc.query(SELECT + where, (rs, i) -> new Row(rs.getLong("id"), rs.getLong("recipe_id"),
                rs.getLong("author_id"), rs.getString("nickname"), rs.getString("avatar"), rs.getString("site_url"), rs.getString("note"),
                RecipeRepository.strings(rs, "tools"), RecipeRepository.strings(rs, "models"), rs.getString("effort"),
                RecipeRepository.instant(rs, "created_at"), RecipeRepository.instant(rs, "updated_at"),
                rs.getBoolean("hidden"), rs.getBoolean("deleted")), args);
    }

    /** 최신 순 한 쪽. hasNext 를 알려고 하나 더 읽어요 */
    public List<Row> page(long recipeId, boolean admin, int page) {
        return rows("where " + shown(admin) + " order by x.id desc limit ? offset ?",
                recipeId, PAGE_SIZE + 1, page * PAGE_SIZE);
    }

    public long total(long recipeId, boolean admin) {
        Long n = jdbc.queryForObject("select count(*) from community.recipe_results x where " + shown(admin),
                Long.class, recipeId);
        return n == null ? 0 : n;
    }

    public Optional<Row> find(long id) {
        return rows("where x.id = ?", id).stream().findFirst();
    }

    /** 이 설계도의 내 줄 (숨긴 것 · 지운 것도) */
    public Optional<Row> findMine(long recipeId, long userId) {
        return rows("where x.recipe_id = ? and x.author_id = ?", recipeId, userId).stream().findFirst();
    }

    /** 숨기거나 지운 줄도 잠근 뒤 확인해요 */
    public Optional<Row> lockForSave(long recipeId, long userId) {
        return rows("where x.recipe_id = ? and x.author_id = ? for update of x", recipeId, userId)
                .stream().findFirst();
    }

    /** 이 설계도를 발사한 기록이 있는지 */
    public boolean followed(long recipeId, long userId) {
        return !jdbc.queryForList("select 1 from community.recipe_follows where recipe_id = ? and user_id = ? limit 1",
                Integer.class, recipeId, userId).isEmpty();
    }

    /**
     * 없으면 만들고 있으면 고쳐요. 두 번 눌러도 한 줄이에요.
     * 숨긴 줄 · 지운 줄은 고치지 않아요: 그때는 empty
     */
    public Optional<Long> upsert(long recipeId, long authorId, String siteUrl, String note, List<String> tools,
                                 List<String> models, String effort) {
        return jdbc.queryForList("""
                insert into community.recipe_results (recipe_id, author_id, site_url, note, tools, models, effort)
                values (?, ?, ?, ?, ?, ?, ?)
                on conflict (recipe_id, author_id) do update
                   set site_url = excluded.site_url, note = excluded.note, updated_at = now(),
                       tools = excluded.tools, models = excluded.models, effort = excluded.effort
                 where community.recipe_results.hidden_at is null and community.recipe_results.deleted_at is null
                returning id
                """, Long.class, recipeId, authorId, siteUrl, note, RecipeRepository.array(tools),
                RecipeRepository.array(models), effort).stream().findFirst();
    }

    /** 내 줄을 잠가요 (지우는 동안 운영자가 숨기지 않게) */
    public Optional<Row> lockMine(long recipeId, long userId) {
        List<Long> ids = jdbc.queryForList("select id from community.recipe_results where recipe_id = ? "
                + "and author_id = ? and deleted_at is null for update", Long.class, recipeId, userId);
        return ids.isEmpty() ? Optional.empty() : find(ids.get(0));
    }

    /** 안 숨긴 것은 줄을 지워요 (신고도 같이 지워져요) */
    public void delete(long id) {
        jdbc.update("delete from community.recipe_results where id = ?", id);
    }

    /** 숨긴 것은 지운 때만 남겨요: 다시 올려서 숨김을 피하지 못하게 */
    public void markDeleted(long id) {
        jdbc.update("update community.recipe_results set deleted_at = coalesce(deleted_at, now()) where id = ?", id);
    }

    // ── 운영자 (호출하는 쪽이 트랜잭션을 열어요) ──

    /** 지우지 않은 결과물 줄을 잠그고 있는지 봐요 */
    public boolean lockLive(long id) {
        return !jdbc.queryForList("select id from community.recipe_results where id = ? and deleted_at is null "
                + "for update", Long.class, id).isEmpty();
    }

    public boolean exists(long id) {
        return !jdbc.queryForList("select id from community.recipe_results where id = ?", Long.class, id).isEmpty();
    }

    /** updated_at 은 안 바꿔요 */
    public void setHidden(long id, boolean hidden) {
        jdbc.update("update community.recipe_results set hidden_at = "
                + (hidden ? "coalesce(hidden_at, now())" : "null") + " where id = ?", id);
    }
}

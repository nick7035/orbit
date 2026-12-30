package com.orbit.community;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 질문과 답글 (community.recipe_comments) */
@Repository("communityCommentRepository")
public class CommentRepository {

    /** DB 줄. 응답으로 내보내지 않아요 */
    public record Row(long id, long recipeId, Long parentId, long authorId, String nickname, String avatar, String body,
                      Instant createdAt, boolean deleted, boolean hidden) {
    }

    private static final String SELECT = "select c.id, c.recipe_id, c.parent_id, c.author_id, p.nickname, p.avatar, c.body, "
            + "c.created_at, c.deleted_at is not null as deleted, c.hidden_at is not null as hidden from community.recipe_comments c "
            + "join community.community_profiles p on p.user_id = c.author_id ";

    private final JdbcTemplate jdbc;

    public CommentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private List<Row> rows(String where, Object... args) {
        return jdbc.query(SELECT + where, (rs, i) -> new Row(rs.getLong("id"), rs.getLong("recipe_id"),
                rs.getObject("parent_id", Long.class), rs.getLong("author_id"), rs.getString("nickname"), rs.getString("avatar"),
                rs.getString("body"), RecipeRepository.instant(rs, "created_at"), rs.getBoolean("deleted"), rs.getBoolean("hidden")), args);
    }

    /** 화면에 보일 줄만, 오래된 순. 지운 것은 답글이 남은 질문만 */
    public List<Row> shown(long recipeId) {
        return rows("where c.recipe_id = ? and (c.deleted_at is null or (c.parent_id is null and exists "
                + "(select 1 from community.recipe_comments x where x.parent_id = c.id and x.deleted_at is null))) "
                + "order by c.id", recipeId);
    }

    public Optional<Row> find(long id) {
        return rows("where c.id = ?", id).stream().findFirst();
    }

    /** 답글을 달 질문을 잠가요 (다는 동안 지워지지 않게). 이 레시피의 지우지 않고 숨기지 않은 질문이면 쓴 사람 번호 */
    public Optional<Long> lockQuestion(long id, long recipeId) {
        return jdbc.queryForList("select author_id from community.recipe_comments where id = ? and recipe_id = ? "
                + "and parent_id is null and deleted_at is null and hidden_at is null for share", Long.class, id, recipeId)
                .stream().findFirst();
    }

    public long count(long recipeId) {
        return jdbc.queryForObject("select count(*) from community.recipe_comments "
                + "where recipe_id = ? and deleted_at is null", Long.class, recipeId);
    }

    public long insert(long recipeId, Long parentId, long authorId, String body) {
        return jdbc.queryForObject("insert into community.recipe_comments (recipe_id, parent_id, author_id, body) "
                + "values (?, ?, ?, ?) returning id", Long.class, recipeId, parentId, authorId, body);
    }

    /** 줄은 남기고 내용만 비워요. 이미 지운 것은 그대로 */
    public void erase(long id) {
        jdbc.update("update community.recipe_comments set deleted_at = now(), body = '' "
                + "where id = ? and deleted_at is null", id);
    }
}

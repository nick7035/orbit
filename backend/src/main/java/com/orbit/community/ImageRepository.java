package com.orbit.community;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.community.CommunityDtos.Image;

/** 레시피 사진 (community.recipe_images) */
@Repository("communityImageRepository")
public class ImageRepository {

    public static final String PREFIX = "/api/community/images/";

    /** 사진을 열 때 필요한 것. recipeId 가 null 이면 아직 안 붙은 사진 */
    public record Stored(Long recipeId, String storageKey, String mimeType) {
    }

    private final JdbcTemplate jdbc;

    public ImageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static String url(String token) {
        return PREFIX + token;
    }

    public void insert(String token, long userId, String storageKey, String mime, long sizeBytes) {
        jdbc.update("insert into community.recipe_images (token, uploaded_by, storage_key, mime_type, size_bytes) "
                + "values (?, ?, ?, ?, ?)", token, userId, storageKey, mime, sizeBytes);
    }

    public Optional<Stored> find(String token) {
        return jdbc.query("select recipe_id, storage_key, mime_type from community.recipe_images where token = ?",
                (rs, i) -> new Stored(rs.getObject(1, Long.class), rs.getString(2), rs.getString(3)), token)
                .stream().findFirst();
    }

    public List<Image> of(long recipeId) {
        return jdbc.query("select token from community.recipe_images where recipe_id = ? order by position, id",
                (rs, i) -> new Image(rs.getString(1), url(rs.getString(1))), recipeId);
    }

    public List<String> tokensOf(long recipeId) {
        return jdbc.queryForList("select token from community.recipe_images where recipe_id = ?", String.class, recipeId);
    }

    public List<String> storageKeysOf(long recipeId) {
        return jdbc.queryForList("select storage_key from community.recipe_images where recipe_id = ?", String.class,
                recipeId);
    }

    /** 이 레시피에서 뺀 사진 줄을 지우고 저장 위치를 돌려줘요 */
    public List<String> remove(long recipeId, String token) {
        return jdbc.queryForList("delete from community.recipe_images where recipe_id = ? and token = ? "
                + "returning storage_key", String.class, recipeId, token);
    }

    /** 내가 올렸고, 아직 안 쓰였거나 이 레시피에 이미 붙은 사진만 붙여요. 붙였으면 true */
    public boolean attach(long recipeId, int position, String token, long userId) {
        return jdbc.update("update community.recipe_images set recipe_id = ?, position = ? "
                        + "where token = ? and uploaded_by = ? and (recipe_id is null or recipe_id = ?)",
                recipeId, position, token, userId, recipeId) == 1;
    }

    /** 24시간 넘게 안 쓰인 내 사진 줄을 지우고 저장 위치를 돌려줘요 */
    public List<String> removeUnused(long userId) {
        return jdbc.queryForList("delete from community.recipe_images where uploaded_by = ? and recipe_id is null "
                + "and created_at < now() - interval '24 hours' returning storage_key", String.class, userId);
    }
}

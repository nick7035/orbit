package com.orbit.community;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.community.CommunityDtos.Image;

/** 결과물 사진 (community.recipe_result_images). 여는 주소는 설계도 사진과 같아요 */
@Repository
public class ResultImageRepository {

    /** 사진을 열 때 필요한 것 */
    public record Stored(long recipeId, String storageKey, String mimeType) {
    }

    private final JdbcTemplate jdbc;

    public ResultImageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String token, long userId, String storageKey, String mime, long sizeBytes) {
        jdbc.update("insert into community.recipe_result_images (token, uploaded_by, storage_key, mime_type, size_bytes) "
                + "values (?, ?, ?, ?, ?)", token, userId, storageKey, mime, sizeBytes);
    }

    /** 보이는 결과물에 붙은 사진만. 숨긴 것 · 지운 것의 사진은 없는 것으로 봐요 */
    public Optional<Stored> findShown(String token) {
        return jdbc.query("select x.recipe_id, i.storage_key, i.mime_type from community.recipe_result_images i "
                        + "join community.recipe_results x on x.id = i.result_id "
                        + "where i.token = ? and x.hidden_at is null and x.deleted_at is null",
                (rs, i) -> new Stored(rs.getLong(1), rs.getString(2), rs.getString(3)), token).stream().findFirst();
    }

    /** 결과물마다 사진 (순서대로). 사진이 없는 결과물은 안 담겨요 */
    public Map<Long, List<Image>> of(Collection<Long> resultIds) {
        Map<Long, List<Image>> out = new HashMap<>();
        if (resultIds.isEmpty()) {
            return out;
        }
        jdbc.query("select result_id, token from community.recipe_result_images where result_id = any (?) "
                + "order by result_id, position, id", rs -> {
                    String token = rs.getString(2);
                    out.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                            .add(new Image(token, ImageRepository.url(token)));
                }, (Object) resultIds.toArray(Long[]::new));
        return out;
    }

    /** 이 결과물에서 keep 에 없는 사진 줄을 지우고 저장 위치를 돌려줘요 */
    public List<String> removeExcept(long resultId, List<String> keep) {
        return jdbc.queryForList("delete from community.recipe_result_images where result_id = ? "
                + "and token <> all (?) returning storage_key", String.class, resultId, keep.toArray(String[]::new));
    }

    /** 설계도를 지우면 결과물 줄도 같이 지워져요. 그 전에 파일 위치를 모아 둬요 */
    public List<String> storageKeysOfRecipe(long recipeId) {
        return jdbc.queryForList("select i.storage_key from community.recipe_result_images i "
                + "join community.recipe_results x on x.id = i.result_id where x.recipe_id = ?", String.class, recipeId);
    }

    /** 내가 올렸고, 아직 안 쓰였거나 이 결과물에 이미 붙은 사진만 붙여요. 붙였으면 true */
    public boolean attach(long resultId, int position, String token, long userId) {
        return jdbc.update("update community.recipe_result_images set result_id = ?, position = ? "
                        + "where token = ? and uploaded_by = ? and (result_id is null or result_id = ?)",
                resultId, position, token, userId, resultId) == 1;
    }

    /** 24시간 넘게 안 쓰인 내 사진 줄을 지우고 저장 위치를 돌려줘요 */
    public List<String> removeUnused(long userId) {
        return jdbc.queryForList("delete from community.recipe_result_images where uploaded_by = ? and result_id is null "
                + "and created_at < now() - interval '24 hours' returning storage_key", String.class, userId);
    }
}

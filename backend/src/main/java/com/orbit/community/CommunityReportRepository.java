package com.orbit.community;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.community.CommunityDtos.Author;
import com.orbit.community.CommunityDtos.Image;
import com.orbit.community.CommunityDtos.ReportNote;
import com.orbit.community.CommunityDtos.ReportTarget;

/** 신고와 운영자 숨기기 (community.recipe_reports). 신고한 사람은 읽어도 내보내지 않아요 */
@Repository
public class CommunityReportRepository {

    static final int PAGE_SIZE = 24;
    private static final int NOTES = 5;

    private final JdbcTemplate jdbc;
    private final ResultImageRepository resultImages;

    public CommunityReportRepository(JdbcTemplate jdbc, ResultImageRepository resultImages) {
        this.jdbc = jdbc;
        this.resultImages = resultImages;
    }

    /** 처리 전 같은 신고가 있으면 아무것도 안 해요 */
    public void insert(long recipeId, Long commentId, Long resultId, long reporterId, String reason, String note) {
        jdbc.update("insert into community.recipe_reports (recipe_id, comment_id, result_id, reporter_id, reason, note) "
                + "values (?, ?, ?, ?, ?, ?) on conflict do nothing", recipeId, commentId, resultId, reporterId, reason,
                note);
    }

    public record Page(List<ReportTarget> items, boolean hasNext) {
    }

    /** 대상별로 묶은 신고. open 이면 처리 전, 아니면 처리한 것만 세요 */
    public Page targets(boolean open, int page) {
        String cond = open ? "closed_at is null" : "closed_at is not null";
        String sql = """
                with g as (
                    select recipe_id, comment_id, result_id, count(*) as n, max(created_at) as last_at,
                           max(id) as last_id,
                           count(*) filter (where reason = 'SPAM') as spam,
                           count(*) filter (where reason = 'SECRET') as secret,
                           count(*) filter (where reason = 'ABUSE') as abuse,
                           count(*) filter (where reason = 'OTHER') as other
                      from community.recipe_reports
                     where %s
                     group by recipe_id, comment_id, result_id
                     order by max(created_at) desc, max(id) desc
                     limit ? offset ?)
                select g.*, r.title, case when c.deleted_at is null then c.body end as body,
                       case when x.deleted_at is null then x.note end as result_note,
                       case when x.deleted_at is null then x.site_url end as result_url,
                       case when x.deleted_at is null then x.tools || x.models end as result_tags, pa.nickname, pa.avatar,
                       case when g.comment_id is not null then c.hidden_at is not null
                            when g.result_id is not null then x.hidden_at is not null
                            else r.hidden_at is not null end as hidden,
                       case when g.comment_id is not null then c.deleted_at is not null
                            when g.result_id is not null then x.deleted_at is not null
                            else false end as deleted
                  from g join community.recipes r on r.id = g.recipe_id
                  left join community.recipe_comments c on c.id = g.comment_id
                  left join community.recipe_results x on x.id = g.result_id
                  join community.community_profiles pa
                    on pa.user_id = case when g.comment_id is not null then c.author_id
                                         when g.result_id is not null then x.author_id
                                         else r.author_id end
                 order by g.last_at desc, g.last_id desc
                """.formatted(cond);
        List<ReportTarget> found = new ArrayList<>(jdbc.query(sql, (rs, i) -> {
            Long commentId = rs.getObject("comment_id", Long.class);
            Long resultId = rs.getObject("result_id", Long.class);
            Map<String, Long> reasons = new LinkedHashMap<>();
            put(reasons, "SPAM", rs.getLong("spam"));
            put(reasons, "SECRET", rs.getLong("secret"));
            put(reasons, "ABUSE", rs.getLong("abuse"));
            put(reasons, "OTHER", rs.getLong("other"));
            String type = commentId != null ? "COMMENT" : resultId != null ? "RESULT" : "RECIPE";
            return new ReportTarget(type, rs.getLong("recipe_id"), commentId,
                    rs.getString("title"), commentId == null ? null : rs.getString("body"),
                    new Author(rs.getString("nickname"), rs.getString("avatar")), rs.getBoolean("hidden"), rs.getBoolean("deleted"),
                    rs.getLong("n"), reasons, List.of(), RecipeRepository.instant(rs, "last_at"), resultId,
                    resultId == null ? null : rs.getString("result_note"),
                    resultId == null ? null : rs.getString("result_url"), List.of(),
                    rs.getArray("result_tags") == null ? List.of() : RecipeRepository.strings(rs, "result_tags"));
        }, PAGE_SIZE + 1, page * PAGE_SIZE));
        boolean hasNext = found.size() > PAGE_SIZE;
        List<ReportTarget> items = hasNext ? new ArrayList<>(found.subList(0, PAGE_SIZE)) : found;
        if (items.isEmpty()) {
            return new Page(List.of(), false);
        }
        Map<String, List<ReportNote>> notes = notes(cond, items);
        // 숨긴 결과물의 사진은 열리지 않아서 보일 때만 담아요
        Map<Long, List<Image>> photos = resultImages.of(items.stream()
                .filter(t -> t.resultId() != null && !t.hidden() && !t.deleted()).map(ReportTarget::resultId).toList());
        List<ReportTarget> out = new ArrayList<>();
        for (ReportTarget t : items) {
            out.add(new ReportTarget(t.type(), t.recipeId(), t.commentId(), t.recipeTitle(), t.commentBody(),
                    t.author(), t.hidden(), t.deleted(), t.reportCount(), t.reasons(),
                    notes.getOrDefault(key(t.recipeId(), t.commentId(), t.resultId()), List.of()), t.lastReportedAt(),
                    t.resultId(), t.resultNote(), t.resultUrl(),
                    t.resultId() == null ? List.of() : photos.getOrDefault(t.resultId(), List.of()),
                    t.resultTags()));
        }
        return new Page(List.copyOf(out), hasNext);
    }

    private static void put(Map<String, Long> map, String reason, long n) {
        if (n > 0) {
            map.put(reason, n);
        }
    }

    private static String key(long recipeId, Long commentId, Long resultId) {
        return recipeId + ":" + commentId + ":" + resultId;
    }

    /** 대상마다 note 가 있는 신고 최근 5개 */
    private Map<String, List<ReportNote>> notes(String cond, List<ReportTarget> items) {
        Long[] recipeIds = items.stream().map(ReportTarget::recipeId).distinct().toArray(Long[]::new);
        Map<String, List<ReportNote>> out = new LinkedHashMap<>();
        String sql = """
                select recipe_id, comment_id, result_id, reason, note, created_at from (
                    select x.*, row_number() over (partition by recipe_id, comment_id, result_id
                                                   order by created_at desc, id desc) as rn
                      from community.recipe_reports x
                     where %s and note is not null and recipe_id = any (?)) t
                 where rn <= ?
                 order by created_at desc, id desc
                """.formatted(cond);
        jdbc.query(sql, ps -> {
            ps.setArray(1, ps.getConnection().createArrayOf("bigint", recipeIds));
            ps.setInt(2, NOTES);
        }, rs -> {
            Long commentId = rs.getObject("comment_id", Long.class);
            Long resultId = rs.getObject("result_id", Long.class);
            out.computeIfAbsent(key(rs.getLong("recipe_id"), commentId, resultId), k -> new ArrayList<>())
                    .add(new ReportNote(rs.getString("reason"), rs.getString("note"),
                            RecipeRepository.instant(rs, "created_at")));
        });
        return out;
    }

    // ── 숨기기 · 넘기기 (호출하는 쪽이 트랜잭션을 열어요) ──

    /** 레시피 줄을 잠그고 있는지 봐요 */
    public boolean lockRecipe(long id) {
        return !jdbc.queryForList("select id from community.recipes where id = ? for update", Long.class, id)
                .isEmpty();
    }

    /** 지우지 않은 질문 줄을 잠그고 있는지 봐요 */
    public boolean lockLiveComment(long id) {
        return !jdbc.queryForList("select id from community.recipe_comments where id = ? and deleted_at is null "
                + "for update", Long.class, id).isEmpty();
    }

    public boolean commentExists(long id) {
        return !jdbc.queryForList("select id from community.recipe_comments where id = ?", Long.class, id)
                .isEmpty();
    }

    public boolean recipeExists(long id) {
        return !jdbc.queryForList("select id from community.recipes where id = ?", Long.class, id).isEmpty();
    }

    /** updated_at 은 안 바꿔요 */
    public void setRecipeHidden(long id, boolean hidden) {
        jdbc.update("update community.recipes set hidden_at = "
                + (hidden ? "coalesce(hidden_at, now())" : "null") + " where id = ?", id);
    }

    public void setCommentHidden(long id, boolean hidden) {
        jdbc.update("update community.recipe_comments set hidden_at = "
                + (hidden ? "coalesce(hidden_at, now())" : "null") + " where id = ?", id);
    }

    public void closeRecipeReports(long recipeId, long adminId) {
        jdbc.update("update community.recipe_reports set closed_at = now(), closed_by = ? "
                + "where recipe_id = ? and comment_id is null and result_id is null and closed_at is null",
                adminId, recipeId);
    }

    public void closeResultReports(long resultId, long adminId) {
        jdbc.update("update community.recipe_reports set closed_at = now(), closed_by = ? "
                + "where result_id = ? and closed_at is null", adminId, resultId);
    }

    public void closeCommentReports(long commentId, long adminId) {
        jdbc.update("update community.recipe_reports set closed_at = now(), closed_by = ? "
                + "where comment_id = ? and closed_at is null", adminId, commentId);
    }
}

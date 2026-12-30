package com.orbit.community;

import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 커뮤니티 알림 (community.community_notifications, V98). Orbit 의 알림 표는 쓰지 않아요 */
@Repository
public class CommunityNotificationRepository {

    static final int PAGE_SIZE = 20;

    /** 받는 사람이 탈퇴한 회원이면 넣지 않아요. 물음표에는 받는 사람 */
    private static final String STAYING = "not exists (select 1 from orbit.account_withdrawals w where w.user_id = ?)";

    /**
     * 보이는 알림의 규칙은 여기 한 곳이에요. 목록과 안 읽은 수가 같이 써요. 물음표는 받는 사람 하나예요.
     * 숨긴 설계도는 쓴 사람에게만, 지우거나 숨긴 글 · 결과물은 안 보여요.
     * 수상은 지금 발표돼 있고 상이 있고 설계도가 숨겨지지 않았을 때만 보여요.
     */
    private static final String VISIBLE = """
             from community.community_notifications n
             left join community.contest_entries e
                    on n.kind = 'AWARD' and e.contest_id = n.contest_id and e.author_id = n.user_id
             left join community.contests t on t.id = e.contest_id
             join community.recipes r on r.id = coalesce(n.recipe_id, e.recipe_id)
             left join community.recipe_comments c on c.id = n.comment_id
             left join community.recipe_results x on x.id = n.result_id
            where n.user_id = ?
              and (r.hidden_at is null or (n.kind <> 'AWARD' and r.author_id = n.user_id))
              and (n.kind <> 'AWARD' or (t.announced_at is not null and e.award is not null))
              and (n.comment_id is null or (c.deleted_at is null and c.hidden_at is null))
              and (n.result_id is null or (x.deleted_at is null and x.hidden_at is null))
            """;

    /** 읽을 때 원래 표에서 가져온 줄. body 는 질문 · 답글의 전체 글이라 잘라서 내보내요 */
    public record Row(long id, String kind, long recipeId, String recipeTitle, String nickname, String avatar, String body,
                      String label, String reason, Long contestId, String contestTitle, String award, boolean read,
                      Instant createdAt) {
    }

    private final JdbcTemplate jdbc;

    public CommunityNotificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── 회원 행 잠그기 ──
    // 알림을 넣거나 지우기 전에 받는 사람의 회원 행을 잠가요. 탈퇴도 회원 행을 먼저 잠그고 알림을 지워서,
    // 순서가 같아야 서로 기다리다 멈추지 않고 탈퇴한 사람에게 알림이 남지 않아요.
    // 탈퇴했는지는 다음 SQL 문장에서 봐요 (잠금을 기다린 뒤의 상태를 봐야 해요)

    /** 여럿이면 번호 순으로 잠가요 */
    public void lockUsers(Long... userIds) {
        jdbc.queryForList("select id from orbit.users where id = any (?) order by id for key share", Long.class,
                (Object) userIds);
    }

    // ── 넣기 · 지우기 (부르는 쪽 트랜잭션 안에서) ──

    /** kind: QUESTION | REPLY */
    public void addComment(long userId, String kind, long recipeId, long commentId) {
        lockUsers(userId);
        jdbc.update("insert into community.community_notifications (user_id, kind, recipe_id, comment_id) "
                + "select ?, ?, ?, ? where " + STAYING + " on conflict do nothing",
                userId, kind, recipeId, commentId, userId);
    }

    public void addResult(long userId, long recipeId, long resultId) {
        lockUsers(userId);
        jdbc.update("insert into community.community_notifications (user_id, kind, recipe_id, result_id) "
                + "select ?, 'RESULT', ?, ? where " + STAYING + " on conflict do nothing",
                userId, recipeId, resultId, userId);
    }

    /**
     * 새 설계도를 쓴 사람의 팔로워마다 하나. 잠근 사람에게만 넣고, 넣을 때 팔로우를 다시 읽어서
     * 기다리는 사이 취소하거나 탈퇴한 사람은 빠져요
     */
    public void addNewRecipe(long authorId, long recipeId) {
        List<Long> followers = jdbc.queryForList("""
                select id from orbit.users where id in (select f.follower_id from community.member_follows f
                        where f.target_id = ?)
                 order by id for key share
                """, Long.class, authorId);
        if (followers.isEmpty()) {
            return;
        }
        jdbc.update("""
                insert into community.community_notifications (user_id, kind, recipe_id)
                select f.follower_id, 'NEW_RECIPE', ? from community.member_follows f
                 where f.target_id = ? and f.follower_id = any (?)
                   and not exists (select 1 from orbit.account_withdrawals w where w.user_id = f.follower_id)
                on conflict do nothing
                """, recipeId, authorId, followers.toArray(Long[]::new));
    }

    /** kind: SETUP_APPROVED | SETUP_REJECTED. 이름은 같은 지문의 첫 칸 */
    public void addSetup(long userId, String kind, long recipeId, String reviewKey, String label) {
        lockUsers(userId);
        jdbc.update("insert into community.community_notifications (user_id, kind, recipe_id, review_key, label) "
                + "select ?, ?, ?, ?, ? where " + STAYING + " on conflict do nothing",
                userId, kind, recipeId, reviewKey, label, userId);
    }

    /** userId: 그 알림을 받은 설계도 쓴 사람 */
    public void deleteSetup(long userId, long recipeId, String reviewKey) {
        lockUsers(userId);
        jdbc.update("delete from community.community_notifications where recipe_id = ? and review_key = ?",
                recipeId, reviewKey);
    }

    /** 상이 있는 참가작의 쓴 사람마다 하나. 숨긴 수상작도 넣어요 (되살리면 보여요). 발표한 운영자는 빼요 */
    public void addAwards(long contestId, long actorId) {
        jdbc.queryForList("""
                select id from orbit.users where id in (select e.author_id from community.contest_entries e
                        where e.contest_id = ? and e.award is not null)
                 order by id for key share
                """, Long.class, contestId);
        jdbc.update("""
                insert into community.community_notifications (user_id, kind, contest_id)
                select e.author_id, 'AWARD', e.contest_id from community.contest_entries e
                 where e.contest_id = ? and e.award is not null and e.author_id <> ?
                   and not exists (select 1 from orbit.account_withdrawals w where w.user_id = e.author_id)
                on conflict do nothing
                """, contestId, actorId);
    }

    public void deleteAwards(long contestId) {
        jdbc.queryForList("""
                select id from orbit.users where id in (select n.user_id from community.community_notifications n
                        where n.contest_id = ? and n.kind = 'AWARD')
                 order by id for key share
                """, Long.class, contestId);
        jdbc.update("delete from community.community_notifications where contest_id = ? and kind = 'AWARD'",
                contestId);
    }

    // ── 읽기 ──

    /** 누가 했는지. 새 설계도 알림만 설계도를 쓴 사람이에요 (설정 확인 · 수상은 비워요) */
    private static final String ACTOR =
            "coalesce(c.author_id, x.author_id, case when n.kind = 'NEW_RECIPE' then r.author_id end)";

    /** id 큰 순. 다음 쪽이 있는지 알 수 있게 하나 더 읽어요 */
    public List<Row> page(long userId, Long before) {
        String sql = "select n.id, n.kind, r.id as recipe_id, r.title as recipe_title, "
                + "(select p.nickname from community.community_profiles p "
                + "  where p.user_id = " + ACTOR + ") as nickname, "
                + "(select p.avatar from community.community_profiles p "
                + "  where p.user_id = " + ACTOR + ") as avatar, "
                + "c.body, n.label, "
                // 거절 이유는 지금도 거절 상태이고 그 설정이 설계도에 아직 있을 때만
                + "case when n.kind = 'SETUP_REJECTED' then (select v.reason from community.recipe_setup_reviews v "
                + "  where v.recipe_id = n.recipe_id and v.review_key = n.review_key and v.status = 'REJECTED' "
                + "    and exists (select 1 from community.recipe_setups s where s.recipe_id = v.recipe_id "
                + "                 and " + RecipeRepository.SETUP_TARGET
                + "                 and community.setup_review_key(s.kind, s.content, s.url) = v.review_key)) end as reason, "
                + "n.contest_id, t.title as contest_title, e.award, n.read_at is not null as read, n.created_at "
                + VISIBLE + (before == null ? "" : " and n.id < ?")
                + " order by n.id desc limit " + (PAGE_SIZE + 1);
        Object[] args = before == null ? new Object[] { userId } : new Object[] { userId, before };
        return jdbc.query(sql, (rs, i) -> new Row(rs.getLong("id"), rs.getString("kind"), rs.getLong("recipe_id"),
                rs.getString("recipe_title"), rs.getString("nickname"), rs.getString("avatar"), rs.getString("body"), rs.getString("label"),
                rs.getString("reason"), rs.getObject("contest_id", Long.class), rs.getString("contest_title"),
                rs.getString("award"), rs.getBoolean("read"), RecipeRepository.instant(rs, "created_at")), args);
    }

    public long unread(long userId) {
        Long n = jdbc.queryForObject("select count(*) " + VISIBLE + " and n.read_at is null", Long.class, userId);
        return n == null ? 0 : n;
    }

    // ── 읽음 ──

    /** 내 알림이 아니거나 없으면 false. 이미 읽었으면 처음 읽은 때를 그대로 둬요 */
    public boolean markRead(long userId, long id) {
        return jdbc.update("update community.community_notifications set read_at = coalesce(read_at, now()) "
                + "where id = ? and user_id = ?", id, userId) == 1;
    }

    public void markReadUpTo(long userId, long upTo) {
        jdbc.update("update community.community_notifications set read_at = now() "
                + "where user_id = ? and id <= ? and read_at is null", userId, upTo);
    }
}

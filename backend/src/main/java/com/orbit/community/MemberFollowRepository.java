package com.orbit.community;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.community.CommunityDtos.Author;
import com.orbit.community.CommunityDtos.Following;

/** 사람 팔로우 (community.member_follows, V108). 발사 기록(recipe_follows, FollowRepository)과는 달라요 */
@Repository
public class MemberFollowRepository {

    static final int PAGE_SIZE = 24;

    private final JdbcTemplate jdbc;

    public MemberFollowRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void add(long followerId, long targetId) {
        jdbc.update("insert into community.member_follows (follower_id, target_id) values (?, ?) on conflict do nothing",
                followerId, targetId);
    }

    /** 내 팔로우 번호 */
    Optional<Long> id(long followerId, long targetId) {
        return jdbc.queryForList("select id from community.member_follows where follower_id = ? and target_id = ?",
                Long.class, followerId, targetId).stream().findFirst();
    }

    /** 내 팔로우 하나를 번호로 지우고, 팔로우했던 사람을 돌려줘요. 없거나 남의 것이면 비어 있어요 */
    Optional<Long> removeById(long followerId, long id) {
        return jdbc.queryForList("delete from community.member_follows where id = ? and follower_id = ? returning target_id",
                Long.class, id, followerId).stream().findFirst();
    }

    void remove(long followerId, long targetId) {
        jdbc.update("delete from community.member_follows where follower_id = ? and target_id = ?",
                followerId, targetId);
    }

    /** 팔로워 수 */
    long count(long targetId) {
        Long n = jdbc.queryForObject("select count(*) from community.member_follows where target_id = ?", Long.class,
                targetId);
        return n == null ? 0 : n;
    }

    /** 내가 팔로우한 사람, 최근에 팔로우한 순. 다음 쪽이 있는지 알 수 있게 하나 더 읽어요 */
    List<Following> following(long followerId, Long before) {
        String sql = """
                select f.id, p.nickname, p.avatar,
                       (select count(*) from community.recipes r
                         where r.author_id = f.target_id and r.hidden_at is null) as recipes
                  from community.member_follows f join community.community_profiles p on p.user_id = f.target_id
                 where f.follower_id = ?""" + (before == null ? "" : " and f.id < ?")
                + " order by f.id desc limit " + (PAGE_SIZE + 1);
        Object[] args = before == null ? new Object[] { followerId } : new Object[] { followerId, before };
        return jdbc.query(sql, (rs, i) -> new Following(rs.getLong("id"),
                new Author(rs.getString("nickname"), rs.getString("avatar")), rs.getLong("recipes")), args);
    }
}

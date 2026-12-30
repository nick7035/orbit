package com.orbit.community;

import java.util.List;
import java.util.Optional;

import com.orbit.community.CommunityDtos.Author;
import com.orbit.community.CommunityDtos.Profile;
import com.orbit.community.CommunityDtos.ProfileAward;
import com.orbit.community.CommunityDtos.ProfileResult;
import com.orbit.community.CommunityDtos.ProfileResults;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 커뮤니티 닉네임 (community.community_profiles) */
@Repository("communityProfileRepository")
public class ProfileRepository {

    private final JdbcTemplate jdbc;

    public ProfileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<String> nickname(long userId) {
        return jdbc.queryForList("select nickname from community.community_profiles where user_id = ?", String.class,
                userId).stream().findFirst();
    }

    public boolean takenByOther(String nickname, long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from community.community_profiles "
                + "where lower(nickname) = lower(?) and user_id <> ?)", Boolean.class, nickname, userId));
    }

    record Owner(long id, String nickname, String avatar) {
    }

    Optional<Owner> find(String nickname) {
        return jdbc.query("""
                select user_id, nickname, avatar from community.community_profiles p
                 where lower(nickname) = lower(?)
                   and not exists (select 1 from orbit.account_withdrawals w where w.user_id = p.user_id)
                """, (rs, i) -> new Owner(rs.getLong(1), rs.getString(2), rs.getString(3)), nickname)
                .stream().findFirst();
    }

    Author author(long id) {
        return jdbc.query("select nickname, avatar from community.community_profiles where user_id = ?",
                (rs, i) -> new Author(rs.getString(1), rs.getString(2)), id)
                .stream().findFirst().orElse(new Author(null, null));
    }

    boolean lockActive(long id) {
        if (jdbc.queryForList("select id from orbit.users where id = ? for key share", Long.class, id).isEmpty()) {
            return false;
        }
        return jdbc.queryForList("select 1 from orbit.account_withdrawals where user_id = ?", Integer.class, id).isEmpty();
    }

    String save(long userId, String nickname) {
        return jdbc.queryForObject("""
                insert into community.community_profiles (user_id, nickname) values (?, ?)
                on conflict (user_id) do update set nickname = excluded.nickname, updated_at = now()
                returning avatar
                """, String.class, userId, nickname);
    }

    Optional<String> saveAvatar(long id, String avatar) {
        return jdbc.queryForList("update community.community_profiles set avatar = ?, updated_at = now() "
                + "where user_id = ? returning nickname", String.class, avatar, id).stream().findFirst();
    }

    private static final String RESULTS = """
             from community.recipe_results x join community.recipes r on r.id = x.recipe_id
            where x.author_id = ? and x.hidden_at is null and x.deleted_at is null and r.hidden_at is null
            """;

    Profile profile(Owner owner, Long viewer) {
        long id = owner.id();
        List<ProfileAward> awards = jdbc.query("""
                select c.id, c.title, e.award, r.id, r.title
                  from community.recipes r join community.contest_entries e on e.recipe_id = r.id
                  join community.contests c on c.id = e.contest_id
                 where r.author_id = ? and r.hidden_at is null and c.announced_at is not null and e.award is not null
                 order by c.starts_at desc, c.id desc
                """, (rs, i) -> new ProfileAward(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getLong(4), rs.getString(5)), id);
        List<String> tools = frequent(id, "tools");
        List<String> models = frequent(id, "models");
        return jdbc.queryForObject("""
                with visible as (select id from community.recipes where author_id = ? and hidden_at is null)
                select (select count(*) from visible),
                       (select count(*) from visible r join community.recipe_likes l on l.recipe_id = r.id),
                       (select count(distinct (f.recipe_id, f.user_id)) from visible r
                          join community.recipe_follows f on f.recipe_id = r.id),
                       (select count(*) %s),
                       (select count(*) from community.member_follows m where m.target_id = ?),
                       (select m.id from community.member_follows m where m.target_id = ? and m.follower_id = ?)
                """.formatted(RESULTS), (rs, i) -> new Profile(owner.nickname(), owner.avatar(),
                rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), tools, models, awards,
                Long.valueOf(id).equals(viewer), rs.getObject(6) != null, rs.getObject(6, Long.class)), id, id, id, id, viewer);
    }

    private List<String> frequent(long id, String column) {
        return jdbc.queryForList("""
                select min(tag) from community.recipes r cross join lateral unnest(r.%s) tag
                 where r.author_id = ? and r.hidden_at is null
                 group by lower(tag) order by count(distinct r.id) desc, lower(tag) limit 3
                """.formatted(column), String.class, id);
    }

    ProfileResults results(long id, int page) {
        int size = ResultRepository.PAGE_SIZE;
        List<ProfileResult> items = jdbc.query("""
                select x.id, x.site_url, x.note, x.tools, x.models, x.created_at, r.id as recipe_id, r.title,
                       (select token from community.recipe_result_images i where i.result_id = x.id
                         order by i.position, i.id limit 1) as cover
                """ + RESULTS + " order by x.id desc limit ? offset ?", (rs, i) -> {
            String cover = rs.getString("cover");
            return new ProfileResult(rs.getLong("id"), rs.getString("site_url"), rs.getString("note"),
                    cover == null ? null : ImageRepository.url(cover), RecipeRepository.strings(rs, "tools"),
                    RecipeRepository.strings(rs, "models"), RecipeRepository.instant(rs, "created_at"),
                    rs.getLong("recipe_id"), rs.getString("title"));
        }, id, size + 1, page * size);
        return new ProfileResults(items.subList(0, Math.min(items.size(), size)), items.size() > size);
    }
}

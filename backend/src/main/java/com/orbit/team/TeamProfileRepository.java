package com.orbit.team;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.user.avatar.UserAvatarRepository.Entry;
import com.orbit.user.avatar.UserAvatars;

/** 프로젝트 안에서의 내 이름·사진 (team_member_profiles, V70). 팀원 행과 따로라서 팀을 나가도 남아요 */
@Repository
public class TeamProfileRepository {

    /** 이 프로젝트에서 따로 정한 값. 안 정한 칸은 null */
    public record Profile(String displayName, String avatarUrl) {
    }

    /** 계정 이름(별명 우선)·계정 사진 */
    public record Account(String name, String avatarUrl) {
    }

    private final JdbcTemplate jdbc;
    private final TableCheck table;

    public TeamProfileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.table = new TableCheck("team_member_profiles", "프로젝트 프로필",
                () -> TableCheck.exists(jdbc, "team_member_profiles"), Clock.systemDefaultZone());
    }

    /** V70 의 표가 있는지 */
    public boolean ready() {
        return table.ready();
    }

    public Optional<Profile> find(long teamId, long userId) {
        if (!ready()) {
            return Optional.empty();
        }
        return jdbc.query("select display_name, avatar_url from team_member_profiles where team_id = ? and user_id = ?",
                (rs, i) -> new Profile(rs.getString(1), rs.getString(2)), teamId, userId).stream().findFirst();
    }

    public Optional<Account> account(long userId) {
        return jdbc.query("select coalesce(nullif(nickname, ''), name), avatar_url from users where id = ?",
                (rs, i) -> new Account(rs.getString(1), rs.getString(2)), userId).stream().findFirst();
    }

    /** 표시 이름 바꾸기. null 이면 계정 이름이 보여요 */
    public void saveName(long teamId, long userId, String displayName) {
        jdbc.update("""
                insert into team_member_profiles (team_id, user_id, display_name) values (?, ?, ?)
                on conflict (team_id, user_id) do update
                   set display_name = excluded.display_name, updated_at = now()""", teamId, userId, displayName);
    }

    /** 지금 이 프로젝트에 올려 둔 사진 파일의 저장 위치 (없으면 빈 목록) */
    public List<String> storageKeys(long teamId, long userId) {
        return jdbc.queryForList("""
                select avatar_storage_key from team_member_profiles
                 where team_id = ? and user_id = ? and avatar_storage_key is not null""", String.class, teamId, userId);
    }

    /** 사진 바꾸기. 기본 그림이면 token·storageKey·mime 은 null, 지우면 url 도 null (계정 사진이 보여요) */
    public void saveAvatar(long teamId, long userId, String url, String token, String storageKey, String mime) {
        jdbc.update("""
                insert into team_member_profiles
                       (team_id, user_id, avatar_url, avatar_token, avatar_storage_key, avatar_mime)
                values (?, ?, ?, ?, ?, ?)
                on conflict (team_id, user_id) do update
                   set avatar_url = excluded.avatar_url, avatar_token = excluded.avatar_token,
                       avatar_storage_key = excluded.avatar_storage_key, avatar_mime = excluded.avatar_mime,
                       updated_at = now()""", teamId, userId, url, token, storageKey, mime);
    }

    /** 이 프로젝트에서 보일 사진: 지금 팀원 + 이 팀에 프로필이 있는(나간) 사람. 사진이 있는 사람만 */
    public List<Entry> avatars(long teamId) {
        List<Entry> found = ready()
                ? jdbc.query("""
                        select x.user_id, member_avatar(?, x.user_id)
                          from (select user_id from team_members where team_id = ?
                                union
                                select user_id from team_member_profiles where team_id = ?) x""",
                        (rs, i) -> entry(rs.getLong(1), rs.getString(2)), teamId, teamId, teamId)
                // 표가 아직 없으면 프로필이 없는 것으로 보고 계정 사진을 줘요
                : jdbc.query("""
                        select u.id, u.avatar_url from team_members m join users u on u.id = m.user_id
                         where m.team_id = ?""",
                        (rs, i) -> entry(rs.getLong(1), rs.getString(2)), teamId);
        return found.stream().filter(e -> e.avatarUrl() != null).toList();
    }

    private static Entry entry(long userId, String url) {
        return new Entry(userId, UserAvatars.shown(url));
    }
}

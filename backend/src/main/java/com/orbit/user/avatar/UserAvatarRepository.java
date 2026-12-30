package com.orbit.user.avatar;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/** 프로필 사진 파일 (user_avatars, V51). 표가 아직 없는 DB 에서도 서버가 뜨도록 JPA 엔티티로 만들지 않았어요 */
@Repository
public class UserAvatarRepository {

    public record Stored(String storageKey, String mimeType) {
    }

    public record Entry(long userId, String avatarUrl) {
    }

    private final JdbcTemplate jdbc;
    private final TableCheck table;
    private final TableCheck teamTable;

    public UserAvatarRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.table = new TableCheck("user_avatars", "프로필 사진 올리기", () -> TableCheck.exists(jdbc, "user_avatars"),
                Clock.systemDefaultZone());
        this.teamTable = new TableCheck("team_member_profiles", "프로젝트 프로필 사진",
                () -> TableCheck.exists(jdbc, "team_member_profiles"), Clock.systemDefaultZone());
    }

    /** V51 의 표가 있는지. 없으면 1분에 한 번만 다시 확인해요 */
    public boolean ready() {
        return table.ready();
    }

    /** 이 사람의 사진 파일 줄을 지우고, 지운 줄의 저장 위치를 돌려줘요 */
    public List<String> deleteOf(long userId) {
        return jdbc.queryForList("delete from user_avatars where user_id = ? returning storage_key", String.class, userId);
    }

    public void insert(String token, long userId, String storageKey, String mime, long sizeBytes) {
        jdbc.update("insert into user_avatars (token, user_id, storage_key, mime_type, size_bytes) values (?, ?, ?, ?, ?)",
                token, userId, storageKey, mime, sizeBytes);
    }

    public Optional<Stored> find(String token) {
        return jdbc.query("select storage_key, mime_type from user_avatars where token = ?",
                (rs, i) -> new Stored(rs.getString(1), rs.getString(2)), token).stream().findFirst();
    }

    /** 프로젝트에 올린 사진 (team_member_profiles, V70). 표가 없으면 "없음" */
    public Optional<Stored> findOfTeamProfile(String token) {
        if (!teamTable.ready()) {
            return Optional.empty();
        }
        return jdbc.query("""
                select avatar_storage_key, avatar_mime from team_member_profiles
                 where avatar_token = ? and avatar_storage_key is not null""",
                (rs, i) -> new Stored(rs.getString(1), rs.getString(2)), token).stream().findFirst();
    }

    /** 나와 지금 같은 팀인 사람들의 사진 주소. user_avatars 표를 안 써서 V51 전에도 돼요 */
    public List<Entry> sharedWith(long userId) {
        return jdbc.query("""
                select u.id, u.avatar_url from users u
                 where u.id = ? and u.avatar_url is not null
                   and (u.avatar_url like '/api/users/avatars/%' or u.avatar_url like '/avatars/%')
                union
                select u.id, u.avatar_url
                  from team_members my
                  join team_members peer on peer.team_id = my.team_id
                  join users u on u.id = peer.user_id
                 where my.user_id = ? and u.avatar_url is not null
                   and (u.avatar_url like '/api/users/avatars/%' or u.avatar_url like '/avatars/%')
                """, (rs, i) -> new Entry(rs.getLong(1), UserAvatars.shown(rs.getString(2))), userId, userId)
                .stream().filter(e -> e.avatarUrl() != null).toList();
    }
}

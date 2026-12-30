package com.orbit.notification;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.notification.NotificationDtos.NotificationDto;

/** notifications 테이블 (SQL 로 쓰는 게 더 단순해서 JdbcTemplate 을 써요) */
@Repository
public class NotificationRepository {

    private static final String COLUMNS = """
            n.id, n.team_id, t.name as team_name, n.type, n.title, n.body, n.link_url,
            n.silent, n.read_at is not null as is_read, n.created_at""";

    private final NamedParameterJdbcTemplate jdbc;

    public NotificationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 알림 저장. 받는 사람이 이 종류의 사이트 알림을 꺼 두었으면 저장하지 않고 빈 값을 돌려줘요.
     * (notification_settings 에 행이 없으면 켜진 것으로 봐요)
     * silent: 방해 금지 중이라 목록에만 남기고 화면에 바로 띄우지 않는 알림
     */
    public Optional<NotificationDto> insert(long userId, Notice n, boolean silent) {
        var params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("teamId", n.teamId())
                .addValue("type", n.type().name())
                .addValue("title", n.title())
                .addValue("body", n.body())
                .addValue("link", n.link())
                .addValue("silent", silent);
        List<NotificationDto> rows = jdbc.query("""
                with n as (
                    insert into notifications (user_id, team_id, type, title, body, link_url, silent)
                    select :userId, :teamId, :type, :title, :body, :link, :silent
                    where coalesce((select site from notification_settings
                                    where user_id = :userId and type = :type), true)
                    returning *
                )
                select %s from n left join teams t on t.id = n.team_id""".formatted(COLUMNS),
                params, NotificationRepository::map);
        return rows.stream().findFirst();
    }

    /** 최신순 목록. types 가 null 이면 모든 종류, before 가 있으면 그 id 보다 오래된 것만, unreadOnly 면 안 읽은 것만 */
    public List<NotificationDto> list(long userId, List<NotificationType> types, Long before, int limit, boolean unreadOnly) {
        var params = new MapSqlParameterSource("userId", userId).addValue("limit", limit);
        StringBuilder where = new StringBuilder("n.user_id = :userId");
        if (unreadOnly) {
            where.append(" and n.read_at is null");
        }
        if (types != null) {
            if (types.isEmpty()) {
                return List.of();
            }
            where.append(" and n.type in (:types)");
            params.addValue("types", types.stream().map(Enum::name).toList());
        }
        if (before != null) {
            where.append(" and n.id < :before");
            params.addValue("before", before);
        }
        return jdbc.query("""
                select %s from notifications n left join teams t on t.id = n.team_id
                where %s order by n.id desc limit :limit""".formatted(COLUMNS, where),
                params, NotificationRepository::map);
    }

    /** 안 읽은 개수를 종류별로 */
    public Map<NotificationType, Long> unreadByType(long userId) {
        Map<NotificationType, Long> out = new HashMap<>();
        jdbc.query("""
                select type, count(*) from notifications
                where user_id = :userId and read_at is null group by type""",
                new MapSqlParameterSource("userId", userId),
                rs -> {
                    out.put(NotificationType.valueOf(rs.getString(1)), rs.getLong(2));
                });
        return out;
    }

    /** 읽음 표시. 내 알림이 아니거나 없으면 false */
    public boolean markRead(long userId, long id) {
        return jdbc.update("""
                update notifications set read_at = coalesce(read_at, now())
                where id = :id and user_id = :userId""",
                new MapSqlParameterSource("id", id).addValue("userId", userId)) > 0;
    }

    /** 모두 읽음. types 가 null 이면 모든 종류 */
    public int markAllRead(long userId, List<NotificationType> types) {
        var params = new MapSqlParameterSource("userId", userId);
        String typeFilter = "";
        if (types != null) {
            if (types.isEmpty()) {
                return 0;
            }
            typeFilter = " and type in (:types)";
            params.addValue("types", types.stream().map(Enum::name).toList());
        }
        return jdbc.update("update notifications set read_at = now() where user_id = :userId and read_at is null"
                + typeFilter, params);
    }

    static NotificationDto map(ResultSet rs, int i) throws SQLException {
        NotificationType type = NotificationType.valueOf(rs.getString("type"));
        Long teamId = rs.getObject("team_id", Long.class);
        return new NotificationDto(
                rs.getLong("id"),
                teamId,
                rs.getString("team_name"),
                type.name(),
                type.tab().name(),
                rs.getString("title"),
                rs.getString("body"),
                rs.getString("link_url"),
                rs.getBoolean("silent"),
                rs.getBoolean("is_read"),
                rs.getObject("created_at", OffsetDateTime.class));
    }
}

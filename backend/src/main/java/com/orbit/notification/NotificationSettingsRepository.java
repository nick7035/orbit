package com.orbit.notification;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 알림 설정: notification_settings(종류별 켜기·끄기), 방해 금지 시간은 Orbit 이 users.dnd_*, 마켓이 market.quiet_hours */
@Repository
public class NotificationSettingsRepository {

    private final JdbcTemplate jdbc;

    public NotificationSettingsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 종류별 사이트 알림 켜짐 여부 (행이 없는 종류는 켜짐) */
    public Map<NotificationType, Boolean> findSiteSettings(Long userId) {
        return jdbc.query("select type, site from notification_settings where user_id = ?",
                        (rs, i) -> Map.entry(NotificationType.valueOf(rs.getString("type")), rs.getBoolean("site")),
                        userId)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public void saveSiteSetting(Long userId, NotificationType type, boolean site) {
        jdbc.update("""
                insert into notification_settings (user_id, type, site) values (?, ?, ?)
                on conflict (user_id, type) do update set site = excluded.site
                """, userId, type.name(), site);
    }

    /** 이쪽(Orbit·마켓) 알림에 걸리는 방해 금지 시간 */
    public Optional<QuietHours> findQuietHours(Long userId, NotificationType.Area area) {
        return area == NotificationType.Area.MARKET ? findMarketQuietHours(userId) : findQuietHours(userId);
    }

    private Optional<QuietHours> findMarketQuietHours(Long userId) {
        return jdbc.query("select dnd_start, dnd_end, dnd_days from market.quiet_hours where user_id = ?",
                (rs, i) -> new QuietHours(rs.getObject("dnd_start", LocalTime.class), rs.getObject("dnd_end", LocalTime.class),
                        QuietHours.fromMask(rs.getInt("dnd_days")), false), userId).stream().findFirst();
    }

    /** start·end 가 null 이면 마켓 방해 금지를 꺼요 */
    public void saveMarketQuietHours(Long userId, LocalTime start, LocalTime end, int daysMask) {
        if (start == null || end == null) {
            jdbc.update("delete from market.quiet_hours where user_id = ?", userId);
            return;
        }
        jdbc.update("""
                insert into market.quiet_hours (user_id, dnd_start, dnd_end, dnd_days) values (?, ?, ?, ?)
                on conflict (user_id) do update
                   set dnd_start = excluded.dnd_start, dnd_end = excluded.dnd_end, dnd_days = excluded.dnd_days
                """, userId, start, end, daysMask);
    }

    /** Orbit 방해 금지 시간. 안 쓰면(시작·끝이 비어 있으면) 빈 값 */
    public Optional<QuietHours> findQuietHours(Long userId) {
        return jdbc.query("select dnd_start, dnd_end, dnd_days, dnd_allow_mention from users where id = ?",
                (rs, i) -> {
                    // java.sql.Time 을 거치면 초 아래가 잘려서 시작과 끝이 같아질 수 있어요
                    LocalTime start = rs.getObject("dnd_start", LocalTime.class);
                    LocalTime end = rs.getObject("dnd_end", LocalTime.class);
                    if (start == null || end == null) {
                        return null;
                    }
                    return new QuietHours(start, end,
                            QuietHours.fromMask(rs.getInt("dnd_days")), rs.getBoolean("dnd_allow_mention"));
                }, userId).stream().filter(Objects::nonNull).findFirst();
    }

    /** 멘션 허용 값은 방해 금지를 꺼도 남겨 둬요 (다시 켤 때 그대로) */
    public boolean findAllowMention(Long userId) {
        List<Boolean> allow = jdbc.query("select dnd_allow_mention from users where id = ?",
                (rs, i) -> rs.getBoolean(1), userId);
        return allow.isEmpty() || allow.getFirst();
    }

    /** start·end 가 null 이면 방해 금지를 꺼요 */
    public void saveQuietHours(Long userId, LocalTime start, LocalTime end, int daysMask, boolean allowMention) {
        jdbc.update("""
                update users set dnd_start = ?, dnd_end = ?, dnd_days = ?, dnd_allow_mention = ?, updated_at = now()
                 where id = ?
                """, start, end, daysMask, allowMention, userId);
    }
}

package com.orbit.overview.layout;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 팀원 행에 붙은 대시보드 배치 (team_members.dashboard_layout, V44) */
@Repository
public class DashboardLayoutRepository {

    private static final Logger log = LoggerFactory.getLogger(DashboardLayoutRepository.class);
    private static final long RECHECK_MS = 60_000;

    public record Stored(String layoutJson, int version) {
    }

    private final JdbcTemplate jdbc;
    private volatile boolean ready;
    private long checkedAt;
    private boolean warned;

    public DashboardLayoutRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** V44 의 두 칸이 있는지. 있으면 계속 기억하고, 없으면 1분마다 다시 확인해요 */
    public boolean ready() {
        if (ready) {
            return true;
        }
        synchronized (this) {
            long now = System.currentTimeMillis();
            if (ready || now - checkedAt < RECHECK_MS) {
                return ready;
            }
            try {
                Integer columns = jdbc.queryForObject("""
                        select count(*) from pg_attribute
                         where attrelid = to_regclass('team_members')
                           and attname in ('dashboard_layout', 'dashboard_version') and not attisdropped
                        """, Integer.class);
                ready = columns != null && columns == 2;
                if (!ready && !warned) {
                    warned = true;
                    log.warn("DB 에 대시보드 배치 칸이 없어서 서버에 저장하지 않아요. V44__dashboard_layout.sql 을 실행하면 1분 안에 켜져요");
                }
            } catch (RuntimeException e) {
                log.warn("대시보드 배치 칸을 확인하지 못했어요: {}", e.getMessage());
            } finally {
                checkedAt = now;
            }
            return ready;
        }
    }

    /** 팀원 행이 없으면 empty. 저장한 적이 없으면 layoutJson 이 null */
    public Optional<Stored> find(long teamId, long userId) {
        return jdbc.query(
                "select dashboard_layout::text, dashboard_version from team_members where team_id = ? and user_id = ?",
                (rs, i) -> new Stored(rs.getString(1), rs.getInt(2)), teamId, userId).stream().findFirst();
    }

    /** 버전이 그대로일 때만 저장하고 새 버전을 돌려줘요 */
    public Optional<Integer> update(long teamId, long userId, String json, int expectedVersion) {
        return jdbc.queryForList("""
                update team_members set dashboard_layout = ?::jsonb, dashboard_version = dashboard_version + 1
                 where team_id = ? and user_id = ? and dashboard_version = ?
                returning dashboard_version
                """, Integer.class, json, teamId, userId, expectedVersion).stream().findFirst();
    }
}

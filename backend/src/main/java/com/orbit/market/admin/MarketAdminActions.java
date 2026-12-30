package com.orbit.market.admin;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.TableCheck;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 관리자 처리 기록 (market_admin_actions, V104). 기록할 표가 없는 DB 에서는 관리자가 아무것도 바꿀 수 없어요:
 * 누가 왜 했는지 남지 않는 처리를 막으려고요. 보기는 돼요.
 */
@Component
public class MarketAdminActions {

    public enum Action { STOP, RELEASE, HIDE, SHOW, RESOLVE, WARN, DISMISS, DELETE }

    public enum Target { SERVICE, REQUEST, REVIEW, DISPUTE, PROFILE, MESSAGE, THREAD }

    public record ActionRow(long id, String adminName, String action, String targetType, long targetId,
                            String targetLabel, String reason, OffsetDateTime createdAt) {
    }

    private static final String TABLE = "market.market_admin_actions";

    private final JdbcTemplate jdbc;
    private final TableCheck tables;

    public MarketAdminActions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.tables = new TableCheck(TABLE, "마켓 관리자 처리", () -> TableCheck.exists(jdbc, TABLE),
                Clock.systemDefaultZone());
    }

    public boolean ready() {
        return tables.ready();
    }

    public void requireReady() {
        if (!ready()) {
            throw new BusinessException(ErrorCode.MARKET_ADMIN_NOT_READY);
        }
    }

    public void add(long adminId, Action action, Target target, long targetId, String label, String reason) {
        String cut = label.length() > 200 ? label.substring(0, 199) + "…" : label;
        jdbc.update("insert into " + TABLE + " (admin_id, action, target_type, target_id, target_label, reason)"
                + " values (?, ?, ?, ?, ?, ?)", adminId, action.name(), target.name(), targetId, cut, reason);
    }

    /** 관리자가 멈춰 둔 것인지 (마지막 기록이 STOP) */
    public boolean stopped(Target target, long targetId) {
        return ready() && jdbc.queryForList("select action from " + TABLE + " where target_type = ? and target_id = ?"
                        + " and action in ('STOP', 'RELEASE') order by id desc limit 1", String.class, target.name(), targetId)
                .contains(Action.STOP.name());
    }

    /** 목록 SQL 에 넣는 "관리자가 멈췄는지" 칸. {@code idColumn} 은 코드에 적힌 값만 넣어요 */
    String stoppedSql(Target target, String idColumn) {
        return ready() ? "coalesce((select a.action = 'STOP' from " + TABLE + " a where a.target_type = '" + target.name()
                + "' and a.target_id = " + idColumn + " and a.action in ('STOP', 'RELEASE') order by a.id desc limit 1), false)"
                : "false";
    }

    /** 관리자가 지웠는지 (지운 리뷰는 줄이 남아 있어서 기록으로 구별해요) */
    public boolean deleted(Target target, long targetId) {
        return ready() && Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from " + TABLE
                + " where target_type = ? and target_id = ? and action = 'DELETE')", Boolean.class, target.name(), targetId));
    }

    /** 목록 SQL 에 넣는 "지우지 않은 것만" 조건 */
    String notDeletedSql(Target target, String idColumn) {
        return ready() ? "not exists (select 1 from " + TABLE + " d where d.target_type = '" + target.name()
                + "' and d.target_id = " + idColumn + " and d.action = 'DELETE')" : "true";
    }

    long count() {
        return ready() ? jdbc.queryForObject("select count(*) from " + TABLE, Long.class) : 0;
    }

    List<ActionRow> list(int limit, long offset) {
        if (!ready()) {
            return List.of();
        }
        return jdbc.query("""
                select a.id, coalesce(nullif(u.nickname, ''), u.name) as admin_name, a.action, a.target_type, a.target_id,
                       a.target_label, a.reason, a.created_at
                  from market.market_admin_actions a left join orbit.users u on u.id = a.admin_id
                 order by a.id desc limit ? offset ?
                """, (rs, i) -> new ActionRow(rs.getLong("id"), rs.getString("admin_name"), rs.getString("action"),
                rs.getString("target_type"), rs.getLong("target_id"), rs.getString("target_label"), rs.getString("reason"),
                rs.getObject("created_at", OffsetDateTime.class)), limit, offset);
    }
}

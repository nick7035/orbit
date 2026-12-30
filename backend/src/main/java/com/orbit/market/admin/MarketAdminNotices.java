package com.orbit.market.admin;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import com.orbit.common.TableCheck;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.market.admin.MarketAdminActions.Action;
import com.orbit.market.admin.MarketAdminActions.Target;
import com.orbit.market.common.MarketNotifier;
import com.orbit.market.message.MessageDtos.MarketEvent;
import com.orbit.market.message.MessageService;
import com.orbit.notification.NotificationType;

/**
 * 관리자가 내 서비스·의뢰·리뷰를 멈추거나 숨기거나 지웠을 때 마켓에 뜨는 안내 창 (market_admin_notices, V115).
 * 사진과 제목은 그 순간 것을 담아 둬서 게시물이 지워져도 보여요. 종 알림도 같이 보내고, 누르면 창이 다시 열려요.
 * 표가 없는 DB 에서는 종 알림만 가요.
 */
@Component
public class MarketAdminNotices {

    public record NoticeView(long id, String action, String targetType, String title, String category, String imageUrl,
                             String excerpt, String reason, OffsetDateTime createdAt) {
    }

    private static final String TABLE = "market.market_admin_notices";
    private static final RowMapper<NoticeView> VIEW = (rs, i) -> new NoticeView(rs.getLong("id"), rs.getString("action"),
            rs.getString("target_type"), rs.getString("title"), rs.getString("category"), rs.getString("image_url"),
            rs.getString("excerpt"), rs.getString("reason"), rs.getObject("created_at", OffsetDateTime.class));

    /** 게시물의 분류·사진·내용. 리뷰는 사진이 없어서 그 외주의 서비스나 의뢰 사진을 써요 */
    private static final Map<Target, String> SNAPSHOT = Map.of(
            Target.SERVICE, "select category, thumbnail_url, null from market.services where id = ?",
            Target.REQUEST, "select category, cover_url, null from market.client_requests where id = ?",
            Target.REVIEW, """
                    select coalesce(s.category, r.category), coalesce(s.thumbnail_url, r.cover_url), left(v.content, 300)
                      from market.reviews v join market.contracts c on c.id = v.contract_id
                      left join market.service_packages k on k.id = c.package_id
                      left join market.services s on s.id = k.service_id
                      left join market.client_requests r on r.id = c.request_id
                     where v.id = ?
                    """);

    private final JdbcTemplate jdbc;
    private final MarketNotifier notifier;
    private final RealtimeRelay realtime;
    private final TableCheck tables;

    public MarketAdminNotices(JdbcTemplate jdbc, MarketNotifier notifier, RealtimeRelay realtime) {
        this.jdbc = jdbc;
        this.notifier = notifier;
        this.realtime = realtime;
        this.tables = new TableCheck(TABLE, "마켓 관리자 안내 창", () -> TableCheck.exists(jdbc, TABLE), Clock.systemDefaultZone());
    }

    boolean ready() {
        return tables.ready();
    }

    /**
     * 안내 창과 종 알림을 보내요. 게시물을 지우기 전에 불러야 사진이 남아요.
     *
     * @param headline 종 알림 제목
     * @param page     종 알림을 누르면 갈 화면 (창은 그 위에 떠요)
     */
    void send(Action action, Target target, long targetId, String title, String reason, List<Long> userIds, String headline, String page) {
        if (!ready()) {
            notifier.toUsers(NotificationType.MARKET, userIds, headline, "이유: " + reason, page, null);
            return;
        }
        settle(target, targetId); // 멈춤 안내를 못 본 채 지워지면 삭제 안내 하나만
        String cut = title.length() > 200 ? title.substring(0, 199) + "…" : title;
        String[] shot = jdbc.query(SNAPSHOT.get(target), (rs, i) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}, targetId)
                .stream().findFirst().orElseGet(() -> new String[3]);
        for (Long userId : userIds) {
            Long id = jdbc.queryForObject("insert into " + TABLE + " (user_id, action, target_type, target_id, title, category, image_url, excerpt, reason)"
                            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning id", Long.class,
                    userId, action.name(), target.name(), targetId, cut, shot[0], shot[1], shot[2], reason);
            notifier.toUsers(NotificationType.MARKET, List.of(userId), headline, "이유: " + reason, page + "?notice=" + id, null);
            realtime.toUser(userId, MessageService.USER_QUEUE, new MarketEvent("NOTICE", 0, null));
        }
    }

    /** 풀거나 다시 보이게 했으면 아직 안 본 안내는 띄우지 않아요 */
    void settle(Target target, long targetId) {
        if (ready()) {
            jdbc.update("update " + TABLE + " set seen_at = now() where target_type = ? and target_id = ? and seen_at is null",
                    target.name(), targetId);
        }
    }

    // ── 받은 사람 ─────────────────────────────────────────

    /** 아직 안 본 안내 (오래된 것부터 20개까지) */
    public List<NoticeView> unseen(long userId) {
        return ready() ? jdbc.query("select * from " + TABLE + " where user_id = ? and seen_at is null order by id limit 20", VIEW, userId) : List.of();
    }

    /** 내 안내 하나 (본 것도). 남의 것이면 404 */
    public NoticeView mine(long userId, long id) {
        Optional<NoticeView> found = ready()
                ? jdbc.query("select * from " + TABLE + " where id = ? and user_id = ?", VIEW, id, userId).stream().findFirst() : Optional.empty();
        return found.orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "안내를 찾을 수 없어요"));
    }

    public void seen(long userId, long id) {
        if (ready()) {
            jdbc.update("update " + TABLE + " set seen_at = now() where id = ? and user_id = ? and seen_at is null", id, userId);
        }
    }
}

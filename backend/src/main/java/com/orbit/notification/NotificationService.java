package com.orbit.notification;

import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.AfterCommit;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.NotificationDtos.NotificationDto;
import com.orbit.notification.NotificationDtos.NotificationPage;
import com.orbit.notification.NotificationDtos.UnreadCount;
import com.orbit.notification.NotificationType.Area;
import com.orbit.notification.NotificationType.Tab;
import com.orbit.push.PushService;

/**
 * 알림 센터.
 *
 * <h2>다른 기능에서 알림 보내기</h2>
 * 이 서비스를 주입받아 {@link #send(Notice, Collection)} 한 줄만 부르면 돼요.
 * <pre>
 * notifications.send(Notice.of(NotificationType.TASK, teamId, "할 일을 맡았어요").link(...).from(userId), assigneeId);
 * </pre>
 * 아래는 여기서 알아서 해요.
 * <ul>
 *   <li>본인(actorId)·null·중복 받는 사람 빼기</li>
 *   <li>받는 사람이 그 종류를 꺼 두었으면(notification_settings.site=false) 건너뛰기</li>
 *   <li>받는 사람이 방해 금지 시간이면 목록에만 남기고(silent) 웹소켓으로 띄우지 않기</li>
 *   <li>DB 저장이 끝난 뒤 접속 중인 사람에게 웹소켓(/user/queue/notifications)으로 바로 보내기.
 *       같은 DB 를 쓰는 다른 서버에 붙은 사람에게도 가요</li>
 * </ul>
 * 부르는 쪽의 @Transactional 안에서 불러도 돼요. 그 작업이 실패해 되돌려지면 알림도 함께 사라져요.
 */
@Service
public class NotificationService {

    public static final String USER_QUEUE = "/queue/notifications";
    static final int TITLE_MAX = 200;
    static final int BODY_MAX = 1000;
    static final int LINK_MAX = 500;
    static final int PAGE_MAX = 50;

    private final NotificationRepository repository;
    private final RealtimeRelay realtime;
    private final NotificationSettingsRepository settings;
    private final Clock clock;

    @Autowired(required = false)
    private PushService push;

    public NotificationService(NotificationRepository repository, RealtimeRelay realtime,
                               NotificationSettingsRepository settings, Clock clock) {
        this.repository = repository;
        this.realtime = realtime;
        this.settings = settings;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ 보내기 (다른 기능이 불러요)

    /** 여러 사람에게 같은 알림. 실제로 저장된 알림 목록을 돌려줘요 */
    @Transactional
    public List<NotificationDto> send(Notice notice, Collection<Long> userIds) {
        Notice n = normalize(notice);
        Set<Long> to = new LinkedHashSet<>();
        for (Long uid : userIds) {
            if (uid != null && !uid.equals(n.actorId())) {
                to.add(uid);
            }
        }
        ZonedDateTime now = ZonedDateTime.now(clock);
        Map<Long, NotificationDto> saved = new LinkedHashMap<>();
        for (Long uid : to) {
            boolean silent = settings.findQuietHours(uid, n.type().area()).map(q -> q.silences(n.type(), now)).orElse(false);
            repository.insert(uid, n, silent).ifPresent(dto -> saved.put(uid, dto));
        }
        // 접속 중인 사람에게 바로 보내요. 다른 서버(같은 DB)에 붙은 사람에게도 가요 (RealtimeRelay)
        // 방해 금지 중인 사람에게는 바로 띄우지 않아요 (목록·안 읽은 개수에는 들어가요)
        saved.forEach((uid, dto) -> {
            if (!dto.silent()) {
                realtime.toUser(uid, USER_QUEUE, dto);
            }
        });
        if (push != null) {
            AfterCommit.run(() -> push.notices(n, saved));
        }
        return new ArrayList<>(saved.values());
    }

    /** 한 사람(또는 몇 사람)에게 */
    @Transactional
    public List<NotificationDto> send(Notice notice, Long... userIds) {
        return send(notice, Arrays.asList(userIds));
    }

    private static Notice normalize(Notice n) {
        Objects.requireNonNull(n, "notice");
        Objects.requireNonNull(n.type(), "notice.type");
        if (n.title() == null || n.title().isBlank()) {
            throw new IllegalArgumentException("알림 제목(title)이 비어 있어요");
        }
        String link = blankToNull(n.link());
        if (link != null && !link.startsWith("/")) {
            throw new IllegalArgumentException("알림 주소(link)는 / 로 시작하는 사이트 안 주소여야 해요: " + link);
        }
        return new Notice(n.type(), n.teamId(), cut(n.title().strip(), TITLE_MAX), cut(blankToNull(n.body()), BODY_MAX),
                cut(link, LINK_MAX), n.actorId(), n.pushText(), n.roomId(), n.roomName(), n.messageId(), n.hidden());
    }

    // ------------------------------------------------------------------ 내 알림 (화면이 불러요)

    /** area 가 null 이면 Orbit·마켓을 나누지 않아요 */
    @Transactional(readOnly = true)
    public NotificationPage list(long userId, Area area, Tab tab, Long before, int size, boolean unreadOnly) {
        int limit = Math.clamp(size, 1, PAGE_MAX);
        List<NotificationDto> rows = repository.list(userId, types(area, tab), before, limit + 1, unreadOnly);
        boolean hasMore = rows.size() > limit;
        List<NotificationDto> items = hasMore ? rows.subList(0, limit) : rows;
        Long nextBefore = hasMore ? items.getLast().id() : null;
        return new NotificationPage(List.copyOf(items), hasMore, nextBefore);
    }

    @Transactional(readOnly = true)
    public UnreadCount unreadCount(long userId, Area area) {
        Map<NotificationType, Long> byType = repository.unreadByType(userId);
        Map<String, Long> byTab = new LinkedHashMap<>();
        for (Tab tab : Tab.values()) {
            if (tab != Tab.ALL) {
                byTab.put(tab.name(), 0L);
            }
        }
        long total = 0;
        for (var e : byType.entrySet()) {
            if (area != null && e.getKey().area() != area) {
                continue;
            }
            total += e.getValue();
            Tab tab = e.getKey().tab();
            if (tab != Tab.ALL) {
                byTab.merge(tab.name(), e.getValue(), Long::sum);
            }
        }
        return new UnreadCount(total, byTab);
    }

    @Transactional
    public void markRead(long userId, long notificationId) {
        if (!repository.markRead(userId, notificationId)) {
            throw new BusinessException(ErrorCode.NOTIFICATION_NOT_FOUND);
        }
    }

    @Transactional
    public int markAllRead(long userId, Area area, Tab tab) {
        return repository.markAllRead(userId, types(area, tab));
    }

    private static List<NotificationType> types(Area area, Tab tab) {
        Tab t = tab == null ? Tab.ALL : tab;
        return area == null ? t.types() : area.types(t);
    }

    // ------------------------------------------------------------------

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String cut(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max - 1) + "…";
    }
}

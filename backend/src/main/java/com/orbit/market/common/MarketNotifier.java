package com.orbit.market.common;

import java.util.Collection;

import org.springframework.stereotype.Component;

import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;

/**
 * 마켓 알림을 지금 알림 기능(notifications)으로 보내요. 마켓의 종에만 보여요 (Orbit 알림과 따로, V106).
 * 종류: MARKET(외주 진행) · MARKET_REQUEST(새 의뢰) · MARKET_QUOTE(견적·초대) · MARKET_DEVLOG(진행 일지)
 */
@Component
public class MarketNotifier {

    private final NotificationService notifications;
    private final MarketAccess access;

    public MarketNotifier(NotificationService notifications, MarketAccess access) {
        this.notifications = notifications;
        this.access = access;
    }

    /** 몇 사람에게 (actorId 본인은 빼요) */
    public void toUsers(NotificationType type, Collection<Long> userIds, String title, String body, String link, Long actorId) {
        if (userIds.isEmpty()) {
            return;
        }
        notifications.send(Notice.of(type, null, cut(title)).body(body).link(link).from(actorId), userIds);
    }

    /** 마켓 프로필로 (개인이면 본인, 팀이면 팀원 모두) */
    public void toProfile(NotificationType type, long profileId, String title, String body, String link, Long actorId) {
        toUsers(type, access.profileUserIds(profileId), title, body, link, actorId);
    }

    private static String cut(String s) {
        return s.length() > 200 ? s.substring(0, 199) + "…" : s;
    }
}

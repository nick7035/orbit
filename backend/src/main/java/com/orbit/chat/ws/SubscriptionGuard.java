package com.orbit.chat.ws;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;

import com.orbit.chat.ChatRoomMemberRemoved;
import com.orbit.chat.ChatService;
import com.orbit.chat.ChatTeamTopicAccess;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.common.realtime.ServerNotice;
import com.orbit.team.TeamMemberRemoved;

/**
 * 방송을 화면으로 내보낼 때 구독 권한을 다시 확인해요. 구독할 때만 보면, 팀에서 빠진 사람이 연결을 유지한 채
 * 팀 채팅·코드·클라우드 방송을 계속 받아요. 비밀번호를 바꾸기 전에 맺은 연결에는 아무것도 보내지 않아요.
 *
 * <p>DB 를 매번 읽지 않게 결과를 30초 기억해요. 팀에서 빠지면 모든 서버에 알려 그 사람의 기억을 바로 지워요
 * (알림을 못 받은 서버도 30초 뒤에는 반영돼요).
 *
 * <p>지운 채팅방은 DB 로 권한을 확인할 수 없어서, 지우기 직전에 받은 "받을 사람"을 30초 따로 기억해
 * "지워졌어요" 방송을 보내요. 방 번호는 다시 쓰이지 않고 지운 방에는 더 보낼 것이 없어요.
 */
@Component
public class SubscriptionGuard implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionGuard.class);
    static final long TTL_MS = 30_000;
    private static final int MAX_ENTRIES = 10_000;
    static final String MEMBER_REMOVED = "member-removed";

    private record Key(long userId, String destination) {
    }

    private record Entry(boolean allowed, long expiresAt) {
    }

    /** 지운 방의 방송을 받을 사람. 지정 멤버 방은 userIds, 팀원 전체 방은 teamId */
    private record Deleted(Set<Long> userIds, Long teamId, long expiresAt) {
    }

    private static final Pattern ROOM_TOPIC = Pattern.compile("^/topic/rooms/(\\d{1,18})$");

    private final Map<Key, Entry> cache = new ConcurrentHashMap<>();
    private final Map<Long, Deleted> deletedRooms = new ConcurrentHashMap<>();
    /** 기억을 지운 횟수. 확인하는 사이에 지웠으면 확인 결과를 남기지 않아요 */
    private final AtomicLong evictions = new AtomicLong();
    private final StompAuthInterceptor auth;
    private final LongSupplier clock;
    private final RealtimeRelay relay;

    @Autowired
    public SubscriptionGuard(StompAuthInterceptor auth, RealtimeRelay relay) {
        this(auth, relay, System::currentTimeMillis);
    }

    SubscriptionGuard(StompAuthInterceptor auth, RealtimeRelay relay, LongSupplier clock) {
        this.relay = relay;
        this.auth = auth;
        this.clock = clock;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        Map<String, Object> headers = message.getHeaders();
        String destination = SimpMessageHeaderAccessor.getDestination(headers);
        if (SimpMessageHeaderAccessor.getMessageType(headers) != SimpMessageType.MESSAGE || destination == null) {
            return message;
        }
        StompAuthInterceptor.UserPrincipal user = principal(headers);
        if (user == null || !stillValid(user)) {
            return null;
        }
        // 구독 권한은 여러 사람이 구독하는 /topic 만 봐요. 한 사람에게 보내는 것(/user/queue)은 서버가 받는 사람을 정해요
        return !destination.startsWith("/topic/") || allowed(user.userId(), destination) ? message : null;
    }

    private boolean stillValid(StompAuthInterceptor.UserPrincipal user) {
        try {
            return auth.stillValid(user);
        } catch (RuntimeException e) {
            log.warn("로그인을 확인하지 못해 방송을 보내지 않았어요 (회원 {}): {}", user.userId(), e.toString());
            return false;
        }
    }

    boolean allowed(long userId, String destination) {
        if (receivesDeletion(userId, destination)) {
            return true;
        }
        Key key = new Key(userId, destination);
        long now = clock.getAsLong();
        Entry cached = cache.get(key);
        if (cached != null && cached.expiresAt() > now) {
            return cached.allowed();
        }
        long before = evictions.get();
        boolean allowed;
        try {
            allowed = auth.canSubscribe(destination, userId);
        } catch (RuntimeException e) {
            log.warn("구독 권한을 확인하지 못해 방송을 보내지 않았어요 ({}): {}", destination, e.toString());
            return false;
        }
        if (evictions.get() != before) {
            return allowed;
        }
        if (cache.size() >= MAX_ENTRIES) {
            cache.clear();
        }
        Entry entry = new Entry(allowed, now + TTL_MS);
        cache.put(key, entry);
        if (evictions.get() != before) {
            cache.remove(key, entry);
        }
        return allowed;
    }

    private boolean receivesDeletion(long userId, String destination) {
        Matcher room = ROOM_TOPIC.matcher(destination);
        if (deletedRooms.isEmpty() || !room.matches()) {
            return false;
        }
        Deleted deleted = deletedRooms.get(Long.parseLong(room.group(1)));
        if (deleted == null || deleted.expiresAt() <= clock.getAsLong()) {
            return false;
        }
        return deleted.teamId() == null ? deleted.userIds().contains(userId)
                : allowed(userId, ChatTeamTopicAccess.topic(deleted.teamId()));
    }

    /** 이 사람의 기억을 지워요 (권한이 바뀌었을 때) */
    public void evictUser(long userId) {
        evictions.incrementAndGet(); // 먼저 올려야, 확인 중인 결과가 지운 뒤에 남지 않아요
        cache.keySet().removeIf(k -> k.userId() == userId);
    }

    /** 팀에서 빠지는 트랜잭션 안에서 불려요. 알림은 commit 돼야 퍼지고, 각 서버가 아래에서 받아요 */
    @EventListener
    public void onTeamMemberRemoved(TeamMemberRemoved e) {
        relay.toServers(MEMBER_REMOVED, Map.of("userId", e.userId()));
    }

    /** 지정 멤버 채팅방에서 제외되거나 나간 트랜잭션 안에서 불려요. 구독 기억을 바로 지워요 */
    @EventListener
    public void onChatRoomMemberRemoved(ChatRoomMemberRemoved e) {
        relay.toServers(MEMBER_REMOVED, Map.of("userId", e.userId()));
    }

    @EventListener
    public void onServerNotice(ServerNotice notice) {
        if (MEMBER_REMOVED.equals(notice.type()) && notice.data().get("userId") instanceof Number userId) {
            evictUser(userId.longValue());
        } else if (ChatService.ROOM_DELETED_NOTICE.equals(notice.type())
                && notice.data().get("roomId") instanceof Number roomId) {
            rememberDeleted(roomId.longValue(), notice.data());
        }
    }

    private void rememberDeleted(long roomId, Map<String, Object> data) {
        long now = clock.getAsLong();
        deletedRooms.values().removeIf(d -> d.expiresAt() <= now);
        Set<Long> userIds = data.get("userIds") instanceof List<?> list
                ? list.stream().filter(Number.class::isInstance).map(n -> ((Number) n).longValue())
                        .collect(Collectors.toSet())
                : Set.of();
        Long teamId = data.get("teamId") instanceof Number n ? n.longValue() : null;
        deletedRooms.put(roomId, new Deleted(userIds, teamId, now + TTL_MS));
    }

    private StompAuthInterceptor.UserPrincipal principal(Map<String, Object> headers) {
        StompAuthInterceptor.UserPrincipal connected =
                auth.principalOf(SimpMessageHeaderAccessor.getSessionId(headers));
        if (connected != null) {
            return connected;
        }
        Principal user = SimpMessageHeaderAccessor.getUser(headers);
        return user instanceof StompAuthInterceptor.UserPrincipal principal ? principal : null;
    }
}

package com.orbit.chat.ws;

import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import com.orbit.chat.ChatJdbc;
import com.orbit.chat.ChatRoomRepository;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.auth.CurrentUser;
import com.orbit.common.auth.UserTokenResolver;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.realtime.LiveSessions;
import com.orbit.common.realtime.TopicAccess;

/** CONNECT 때 사용자를 확인하고, 채팅방·실시간 코딩 같은 팀 주소 구독은 그 팀의 팀원만 할 수 있게 막아요. */
@Component
public class StompAuthInterceptor implements ChannelInterceptor {

    private static final Pattern ROOM_TOPIC = Pattern.compile("^/topic/rooms/(\\d{1,18})$");
    /** 팀 클라우드 알림 (AI 자료 요약 결과 등). 그 팀의 팀원만 */
    private static final Pattern TEAM_CLOUD_TOPIC = Pattern.compile("^/topic/teams/(\\d{1,18})/cloud$");
    /** 채팅방 "입력 중" 방송. 그 방에 들어갈 수 있는 사람만 */
    private static final Pattern ROOM_TYPING_TOPIC = Pattern.compile("^/topic/rooms/(\\d{1,18})/typing$");
    /** 화면 → 서버로 보낼 수 있는 주소: 이 탭의 자리 비움 여부, 채팅방에서 입력 중인지, 회의 화면이 열려 있는지 */
    private static final String PRESENCE_SEND = "/app/presence";
    private static final Pattern ROOM_TYPING_SEND = Pattern.compile("^/app/rooms/(\\d{1,18})/typing$");
    private static final Pattern MEETING_HERE_SEND = Pattern.compile("^/app/meetings/(\\d{1,18})/here$");

    /**
     * tokenVersion: 연결할 때의 출입증 버전. 비밀번호를 바꾸면 달라져서 더 받지 못해요.
     * expiresAt: 출입증이 끝나는 시각 (개발용 헤더 로그인은 null = 끝나지 않음)
     */
    public record UserPrincipal(long userId, int tokenVersion, Instant expiresAt) implements Principal {
        @Override
        public String getName() {
            return Long.toString(userId);
        }
    }

    /**
     * 연결(세션)마다 누구인지. 방송을 내보낼 때 써요. 사용자 목록(SimpUserRegistry)은 같은 회원의 연결이 여러 개면
     * 처음 연결의 정보만 갖고 있어서, 비밀번호를 바꾼 뒤 새로 맺은 연결까지 예전 것으로 보여요
     */
    private final Map<String, UserPrincipal> sessions = new ConcurrentHashMap<>();
    private static final int MAX_SESSIONS = 10_000;
    private static final long SWEEP_GAP_MS = 60_000;
    private volatile long sweptAt;
    private final LiveSessions live;

    private final UserTokenResolver resolver;
    private final ChatRoomRepository rooms;
    private final ChatJdbc chatJdbc;
    private final TeamLookup teamAccess;
    /** 다른 기능의 구독 주소 권한 (예: 실시간 코딩 /topic/code/{id}) */
    private final List<TopicAccess> topics;

    public StompAuthInterceptor(UserTokenResolver resolver, ChatRoomRepository rooms, ChatJdbc chatJdbc,
                                TeamLookup teamAccess, List<TopicAccess> topics, LiveSessions live) {
        this.live = live;
        this.resolver = resolver;
        this.rooms = rooms;
        this.chatJdbc = chatJdbc;
        this.teamAccess = teamAccess;
        this.topics = topics;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor acc = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (acc == null || acc.getCommand() == null) {
            return message;
        }
        StompCommand cmd = acc.getCommand();
        if (cmd == StompCommand.CONNECT || cmd == StompCommand.STOMP) { // STOMP 1.2 는 STOMP 로도 연결해요
            try {
                UserTokens.Session session = resolver.session(acc.getFirstNativeHeader(CurrentUser.DEV_HEADER),
                        acc.getFirstNativeHeader("Authorization"));
                UserPrincipal principal = new UserPrincipal(session.userId(), session.version(), session.expiresAt());
                acc.setUser(principal);
                remember(acc.getSessionId(), principal);
            } catch (ApiException e) {
                throw new MessageDeliveryException("로그인이 필요해요.");
            }
        } else if (cmd == StompCommand.DISCONNECT) {
            forget(acc.getSessionId());
        } else if (cmd == StompCommand.SUBSCRIBE) {
            if (!(acc.getUser() instanceof UserPrincipal user) || !stillValid(user)) {
                throw new MessageDeliveryException("로그인이 필요해요.");
            }
            String dest = acc.getDestination() == null ? "" : acc.getDestination();
            if (!canSubscribe(dest, user.userId())) {
                throw new MessageDeliveryException(deniedReason(dest));
            }
        } else if (cmd == StompCommand.SEND) {
            // 접속 상태(자리 비움)만 웹소켓으로 받아요. 연결마다 따로라서요 (PresenceController)
            // 채팅방 입력 중 여부도요. 저장하지 않고 그 방 사람들에게 바로 전달만 해요 (ChatTypingController 가 방 권한을 봐요)
            // 회의 화면이 열려 있다는 신호도요. 자기 참여만 갱신해요 (MeetingPresence)
            String sendTo = acc.getDestination() == null ? "" : acc.getDestination();
            if (PRESENCE_SEND.equals(sendTo) || ROOM_TYPING_SEND.matcher(sendTo).matches()
                    || MEETING_HERE_SEND.matcher(sendTo).matches()) {
                if (!(acc.getUser() instanceof UserPrincipal user) || !stillValid(user)) {
                    throw new MessageDeliveryException("로그인이 필요해요.");
                }
                return message;
            }
            // 메시지는 REST 로 보내요 (저장 후 방송). 웹소켓으로 직접 보내는 것은 막아요.
            throw new MessageDeliveryException("메시지는 POST /api/rooms/{roomId}/messages 로 보내 주세요.");
        }
        return message;
    }

    /** 이 연결의 사용자. 모르는 연결이면 null */
    public UserPrincipal principalOf(String sessionId) {
        return sessionId == null ? null : sessions.get(sessionId);
    }

    /** 이 서버에 이 회원의 연결이 하나라도 있는지 */
    public boolean hasSession(long userId) {
        return sessions.values().stream().anyMatch(p -> p.userId() == userId);
    }

    /** 이 서버의 연결들 (세션 id → 누구) */
    Map<String, UserPrincipal> connected() {
        return Map.copyOf(sessions);
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        forget(event.getSessionId());
    }

    private void forget(String sessionId) {
        if (sessionId != null) {
            sessions.remove(sessionId);
        }
    }

    /**
     * 연결하자마자 끊기면 끊김 알림이 먼저 지나갈 수 있어서, 넣은 뒤에 닫혔는지 확인해요.
     * 그래도 많이 쌓이면 닫힌 연결을 지워요.
     */
    private void remember(String sessionId, UserPrincipal principal) {
        if (sessionId == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (sessions.size() >= MAX_SESSIONS && now - sweptAt >= SWEEP_GAP_MS) {
            sweptAt = now;
            sessions.keySet().removeIf(id -> !live.isOpen(id));
        }
        sessions.put(sessionId, principal);
        if (!live.isOpen(sessionId)) {
            sessions.remove(sessionId);
        }
    }

    /** 연결한 뒤 출입증이 끝나지 않았고 비밀번호가 바뀌지 않았는지 */
    public boolean stillValid(UserPrincipal user) {
        return resolver.stillValid(new UserTokens.Session(user.userId(), user.tokenVersion(), user.expiresAt()));
    }

    /** 이 사람이 이 주소를 구독해도 되는지. 구독할 때와, 방송을 보낼 때(SubscriptionGuard) 같이 써요 */
    public boolean canSubscribe(String dest, long userId) {
        Matcher cloud = TEAM_CLOUD_TOPIC.matcher(dest);
        if (cloud.matches()) {
            return teamAccess.isMember(Long.parseLong(cloud.group(1)), userId);
        }
        Matcher room = ROOM_TOPIC.matcher(dest);
        if (!room.matches()) {
            room = ROOM_TYPING_TOPIC.matcher(dest);
        }
        if (room.matches()) {
            return rooms.findById(Long.parseLong(room.group(1)))
                    .map(r -> teamAccess.isMember(r.getTeamId(), userId)
                            && chatJdbc.canEnterRoom(r.getId(), userId))
                    .orElse(false);
        }
        if (topics.stream().anyMatch(t -> t.handles(dest))) {
            return topics.stream().filter(t -> t.handles(dest)).anyMatch(t -> t.canSubscribe(dest, userId));
        }
        return dest.startsWith("/user/queue/");
    }

    private String deniedReason(String dest) {
        if (TEAM_CLOUD_TOPIC.matcher(dest).matches()) {
            return "이 팀의 클라우드를 볼 권한이 없어요.";
        }
        if (ROOM_TOPIC.matcher(dest).matches() || ROOM_TYPING_TOPIC.matcher(dest).matches()) {
            return "이 채팅방을 볼 권한이 없어요.";
        }
        if (topics.stream().anyMatch(t -> t.handles(dest))) {
            return "이 주소를 볼 권한이 없어요: " + dest;
        }
        return "구독할 수 없는 주소예요: " + dest;
    }
}

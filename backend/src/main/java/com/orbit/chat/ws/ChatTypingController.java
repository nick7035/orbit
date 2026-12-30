package com.orbit.chat.ws;

import java.security.Principal;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;
import com.orbit.common.SlidingWindow;
import com.orbit.common.realtime.RealtimeRelay;

/**
 * 채팅방 "입력 중" 표시. 화면이 웹소켓으로 /app/rooms/{roomId}/typing 에 {"typing": true|false} 를 보내면
 * 그 방 사람들에게 /topic/rooms/{roomId}/typing 으로 바로 전달해요. DB 에 저장하지 않아요.
 *
 * <p>화면은 입력하는 동안 1.5초마다 true 를, 멈추거나 보내거나 다 지우면 false 를 보내요. 받는 쪽은 신호가 끊기면
 * 몇 초 뒤 스스로 지워요. 표시를 꺼 둔 사람은 보내지도 받지도 않아요 (화면에서 막아요).
 */
@Controller
public class ChatTypingController {

    /** 같은 사람이 같은 방에 이보다 자주 보내는 "입력 중"은 버려요 */
    static final long MIN_GAP_MS = 1000;
    /** 한 사람이 {@link #WINDOW} 동안 전달할 수 있는 횟수 (true/false 를 번갈아 보내는 것도 막아요) */
    static final int MAX_PER_WINDOW = 20;
    static final Duration WINDOW = Duration.ofSeconds(10);
    private static final int MAX_ENTRIES = 10_000;

    public record TypingMessage(boolean typing) {
    }

    /** 화면으로 가는 소식 */
    public record TypingEvent(String type, long roomId, long userId, boolean typing) {
    }

    private record Key(long roomId, long userId) {
    }

    /** 방에 들어갈 수 있는지는 방송 권한과 같은 기억을 써요. 팀·방에서 빠지면 바로 지워져요 */
    private final SubscriptionGuard guard;
    private final RealtimeRelay realtime;
    /** "입력 중"을 전달했고 아직 멈춤을 전달하지 않은 것: 마지막으로 전달한 시각 */
    private final Map<Key, Long> lastTyping = new ConcurrentHashMap<>();
    private final SlidingWindow limit = new SlidingWindow(WINDOW);

    public ChatTypingController(SubscriptionGuard guard, RealtimeRelay realtime) {
        this.guard = guard;
        this.realtime = realtime;
    }

    @MessageMapping("/rooms/{roomId}/typing")
    public void typing(@DestinationVariable long roomId, @Payload TypingMessage message, Principal user) {
        if (user == null) {
            return;
        }
        long userId;
        try {
            userId = Long.parseLong(user.getName());
        } catch (NumberFormatException e) {
            return;
        }
        if (!guard.allowed(userId, topic(roomId))) {
            return;
        }
        long now = System.currentTimeMillis();
        Key key = new Key(roomId, userId);
        Long last = lastTyping.get(key);
        if (message.typing() ? last != null && now - last < MIN_GAP_MS : last == null) {
            return;
        }
        if (!limit.tryAcquire(Long.toString(userId), MAX_PER_WINDOW)) {
            return;
        }
        if (message.typing()) {
            if (lastTyping.size() >= MAX_ENTRIES) {
                lastTyping.clear(); // 오래 켜 둔 서버에서 끝없이 쌓이지 않게
            }
            lastTyping.put(key, now);
        } else {
            lastTyping.remove(key);
        }
        realtime.toTopic(topic(roomId), new TypingEvent("TYPING", roomId, userId, message.typing()));
    }

    public static String topic(long roomId) {
        return "/topic/rooms/" + roomId + "/typing";
    }
}

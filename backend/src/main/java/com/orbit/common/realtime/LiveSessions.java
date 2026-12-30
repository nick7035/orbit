package com.orbit.common.realtime;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

/**
 * 이 서버에 지금 열려 있는 웹소켓 연결. STOMP 세션 id 는 {@link WebSocketSession#getId()} 와 같아요.
 *
 * <p>STOMP 의 연결·끊김 이벤트는 순서가 뒤바뀌어 처리될 수 있어요. 여기는 실제 웹소켓의 열림·닫힘이라
 * 같은 연결의 열림이 늘 닫힘보다 먼저예요. 닫힐 때 먼저 지운 뒤에 끊김 이벤트가 나가서, 연결마다 무언가를
 * 기억하는 쪽은 "넣고 나서 {@link #isOpen} 을 확인"하면 끊긴 연결을 남기지 않아요.
 */
@Component
public class LiveSessions implements WebSocketHandlerDecoratorFactory {

    private static final Logger log = LoggerFactory.getLogger(LiveSessions.class);

    /** 등록한 휴대폰으로 들어온 연결에 쿠키 해시를 적어 두는 속성 이름 */
    public static final String PHONE_PASS = "orbit.phone-pass";

    private final Map<String, WebSocketSession> open = new ConcurrentHashMap<>();

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                open.put(session.getId(), session);
                try {
                    super.afterConnectionEstablished(session);
                } catch (Exception e) {
                    open.remove(session.getId());
                    throw e;
                }
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                try {
                    open.remove(session.getId());
                } finally {
                    super.afterConnectionClosed(session, status);
                }
            }
        };
    }

    public boolean isOpen(String sessionId) {
        return sessionId != null && open.containsKey(sessionId);
    }

    /** 등록한 휴대폰으로 들어온 연결: 세션 id → 쿠키 해시 */
    public Map<String, String> passes() {
        Map<String, String> passes = new HashMap<>();
        open.forEach((id, session) -> {
            if (session.getAttributes().get(PHONE_PASS) instanceof String hash) {
                passes.put(id, hash);
            }
        });
        return passes;
    }

    /** 서버에서 연결을 끊어요. 실패해도 던지지 않아요 */
    public void close(String sessionId) {
        WebSocketSession session = sessionId == null ? null : open.get(sessionId);
        if (session == null) {
            return;
        }
        try {
            session.close(CloseStatus.POLICY_VIOLATION);
        } catch (Exception e) {
            log.warn("웹소켓 연결을 끊지 못했어요 ({}): {}", sessionId, e.toString());
        }
    }
}

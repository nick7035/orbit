package com.orbit.chat.ws;

import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.WebUtils;

import com.orbit.common.realtime.LiveSessions;
import com.orbit.phonepass.PhonePassService;

/**
 * 실시간 채팅 웹소켓 (STOMP).
 *
 * <ul>
 *   <li>접속 주소: /api/ws (개발: Vite, 배포: nginx 가 서버로 넘겨요)</li>
 *   <li>채팅방 구독: /topic/rooms/{roomId} — 새 메시지, 수정, 삭제, 투표 집계 변경이 와요</li>
 *   <li>내 알림 구독: /user/queue/notifications — 새 알림이 와요 (NotificationService)</li>
 *   <li>팀 클라우드 구독: /topic/teams/{teamId}/cloud — AI 자료 요약 결과(FILE_AI_UPDATED)가 와요 (FileAiService)</li>
 * </ul>
 * 메시지 보내기는 REST(POST /api/rooms/{roomId}/messages)로 해요. 저장이 끝난 뒤에 서버가 방송해서,
 * 화면에 보인 메시지는 항상 DB 에도 있어요.
 *
 * <p>심장 박동(heartbeat): 서버와 화면이 10초마다 신호를 주고받아요. 네트워크가 잠깐 끊기거나
 * 노트북이 잠들어 연결이 조용히 죽으면 20초 안에 알아채고 화면이 다시 연결해요.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompAuthInterceptor authInterceptor;

    private final ObjectProvider<SubscriptionGuard> subscriptionGuard;

    private final LiveSessions liveSessions;

    private final ObjectProvider<PhonePassService> phones;

    public WebSocketConfig(StompAuthInterceptor authInterceptor, ObjectProvider<SubscriptionGuard> subscriptionGuard,
                           LiveSessions liveSessions, ObjectProvider<PhonePassService> phones) {
        this.phones = phones;
        this.liveSessions = liveSessions;
        this.authInterceptor = authInterceptor;
        this.subscriptionGuard = subscriptionGuard;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 인증은 CONNECT 프레임의 헤더로 하므로 Origin 은 열어 둬요
        registry.addEndpoint("/api/ws").setAllowedOriginPatterns("*").addInterceptors(phonePass());
        // 구독을 거절할 때 보내는 ERROR 프레임에 화면이 붙인 receipt 를 그대로 실어 보내요 (receipt-id).
        // 화면(realtime.js)은 이걸로 어떤 구독이 거절됐는지 알고, 다시 붙을 때 그 구독만 빼요.
        // 없으면 거절된 구독을 계속 다시 걸어서 연결이 2초마다 끊기기를 되풀이해요
        registry.setErrorHandler(new StompSubProtocolErrorHandler());
    }

    /** 등록한 휴대폰으로 들어온 연결은 쿠키 해시를 적어 둬요. 등록이 풀리면 SessionExpiry 가 끊어요 */
    HandshakeInterceptor phonePass() {
        return new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                           WebSocketHandler handler, Map<String, Object> attributes) {
                if (request instanceof ServletServerHttpRequest servlet
                        && "pass".equals(request.getHeaders().getFirst(PhonePassService.GATE_HEADER))) {
                    var cookie = WebUtils.getCookie(servlet.getServletRequest(), PhonePassService.COOKIE);
                    // 쿠키를 알 수 없으면 빈 값이라 다음 확인 때 끊겨요
                    attributes.put(LiveSessions.PHONE_PASS,
                            phones.getObject().hash(cookie == null ? null : cookie.getValue()).orElse(""));
                }
                return true;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler handler, Exception exception) {
            }
        };
    }

    /** 서버 → 화면, 화면 → 서버 심장 박동 간격 (ms). 화면 realtime.js 와 맞춰요 */
    static final long HEARTBEAT_MS = 10_000;

    /**
     * 심장 박동 전용 스케줄러. 빈이라서 서버를 끄면 스레드도 닫혀요.
     * defaultCandidate = false: 다른 곳(@Scheduled 등)이 타입으로 찾을 때 이 빈을 가져가지 않아요.
     */
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler wsHeartbeatScheduler() {
        ThreadPoolTaskScheduler heartbeat = new ThreadPoolTaskScheduler();
        heartbeat.setPoolSize(1);
        heartbeat.setThreadNamePrefix("ws-heartbeat-");
        return heartbeat;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[] {HEARTBEAT_MS, HEARTBEAT_MS})
                .setTaskScheduler(wsHeartbeatScheduler());
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    /** 실제 웹소켓의 열림·닫힘을 기록해요 */
    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(liveSessions);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authInterceptor);
    }

    /** 방송을 내보낼 때도 권한을 확인해요 (구독한 뒤 팀에서 빠진 사람) */
    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                return subscriptionGuard.getObject().preSend(message, channel);
            }
        });
    }
}

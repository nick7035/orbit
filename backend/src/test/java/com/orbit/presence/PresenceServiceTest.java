package com.orbit.presence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.Principal;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.SessionConnectedEvent;

import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.LiveSessions;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.common.realtime.ServerNotice;

/** 접속 상태: 순서가 뒤바뀐 연결·끊김, 다른 서버에 알리기 (DB 없이 돌아가요) */
class PresenceServiceTest {

    final LiveSessions live = mock(LiveSessions.class);
    final RealtimeRelay relay = mock(RealtimeRelay.class);
    final PresenceService service = new PresenceService(mock(TeamLookup.class), mock(JdbcTemplate.class), relay,
            mock(SimpMessagingTemplate.class), live);

    @AfterEach
    void 끄기() {
        service.shutdown();
    }

    private void connect(String sessionId, long userId) {
        StompHeaderAccessor headers = StompHeaderAccessor.create(StompCommand.CONNECT);
        headers.setSessionId(sessionId);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
        Principal user = () -> Long.toString(userId);
        service.onConnected(new SessionConnectedEvent(this, message, user));
    }

    private static Map<String, Object> users(String status) {
        return org.mockito.ArgumentMatchers.argThat(data -> Map.of("7", status).equals(data.get("users")));
    }

    @Test
    void 끊김이_연결보다_먼저_처리되면_접속_중으로_남기지_않아요() {
        when(live.isOpen("s1")).thenReturn(false);

        connect("s1", 7);

        assertThat(service.statusOf(7)).isEqualTo(PresenceService.OFFLINE);
        verify(relay, after(300).never()).toServers(eq(PresenceService.NOTICE_STATE), anyMap());
    }

    @Test
    void 지운_연결의_자리_비움은_되살리지_않아요() {
        service.setAway("gone", 7, true);

        assertThat(service.statusOf(7)).isEqualTo(PresenceService.OFFLINE);
        verify(relay, after(300).never()).toServers(eq(PresenceService.NOTICE_STATE), anyMap());
    }

    @Test
    void 합친_상태가_같아도_내_목록이_달라지면_다른_서버에_알려요() {
        when(live.isOpen("s1")).thenReturn(true);
        service.onServerNotice(new ServerNotice(PresenceService.NOTICE_STATE,
                Map.of("server", "other", "users", Map.of("7", "online"))));
        verify(relay, after(300).never()).toServers(eq(PresenceService.NOTICE_STATE), anyMap());

        connect("s1", 7); // 이미 다른 서버에서 온라인이라 합친 상태는 그대로예요

        verify(relay, timeout(2000)).toServers(eq(PresenceService.NOTICE_STATE), users("online"));

        service.setAway("s1", 7, true); // 합치면 여전히 온라인

        verify(relay, timeout(2000)).toServers(eq(PresenceService.NOTICE_STATE), users("away"));
        assertThat(service.statusOf(7)).isEqualTo(PresenceService.ONLINE);
        verify(relay, never()).toTopic(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }
}

package com.orbit.chat.ws;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import com.orbit.chat.ws.StompAuthInterceptor.UserPrincipal;
import com.orbit.common.realtime.LiveSessions;

/** 끝난 로그인의 연결 끊기 (DB 없이 돌아가요) */
class SessionExpiryTest {

    final StompAuthInterceptor auth = mock(StompAuthInterceptor.class);

    @Test
    void 로그인이_끝난_연결만_끊고_확인을_못_한_연결은_두어요() {
        LiveSessions live = mock(LiveSessions.class);
        UserPrincipal ok = new UserPrincipal(1, 0, null);
        UserPrincipal over = new UserPrincipal(2, 0, null);
        UserPrincipal unknown = new UserPrincipal(3, 0, null);
        when(auth.connected()).thenReturn(Map.of("ok", ok, "over", over, "unknown", unknown));
        when(auth.stillValid(ok)).thenReturn(true);
        doThrow(new IllegalStateException("DB")).when(auth).stillValid(unknown);
        SessionExpiry expiry = new SessionExpiry(auth, live, mock(com.orbit.phonepass.PhonePassService.class));

        expiry.sweep();
        expiry.shutdown();

        verify(live).close("over");
        verify(live, never()).close("ok");
        verify(live, never()).close("unknown");
    }

    @Test
    void 한_연결을_닫지_못해도_던지지_않고_닫힌_연결은_목록에서_빠져요() throws Exception {
        LiveSessions live = new LiveSessions();
        WebSocketHandler handler = live.decorate(mock(WebSocketHandler.class));
        WebSocketSession broken = mock(WebSocketSession.class);
        when(broken.getId()).thenReturn("a");
        doThrow(new java.io.IOException("끊김")).when(broken).close(CloseStatus.POLICY_VIOLATION);
        handler.afterConnectionEstablished(broken);

        live.close("a");
        live.close("없는 연결");
        org.assertj.core.api.Assertions.assertThat(live.isOpen("a")).isTrue();

        handler.afterConnectionClosed(broken, CloseStatus.NORMAL);
        org.assertj.core.api.Assertions.assertThat(live.isOpen("a")).isFalse();
    }
}

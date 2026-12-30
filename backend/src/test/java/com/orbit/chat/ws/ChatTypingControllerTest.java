package com.orbit.chat.ws;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.Principal;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.orbit.chat.ws.ChatTypingController.TypingEvent;
import com.orbit.chat.ws.ChatTypingController.TypingMessage;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.common.realtime.ServerNotice;

class ChatTypingControllerTest {

    private static final long ROOM = 3;
    private static final Principal ME = () -> "7";

    private StompAuthInterceptor auth;
    private RealtimeRelay realtime;
    private ChatTypingController controller;
    private SubscriptionGuard guard;

    @BeforeEach
    void setUp() {
        auth = mock(StompAuthInterceptor.class);
        realtime = mock(RealtimeRelay.class);
        guard = new SubscriptionGuard(auth, realtime, new AtomicLong(1_000)::get);
        controller = new ChatTypingController(guard, realtime);
        when(auth.canSubscribe(anyString(), anyLong())).thenReturn(true);
    }

    @Test
    void 입력_중을_그_방_사람들에게_전달한다() {
        controller.typing(ROOM, new TypingMessage(true), ME);

        verify(realtime).toTopic("/topic/rooms/3/typing", new TypingEvent("TYPING", 3, 7, true));
    }

    @Test
    void 너무_자주_오는_입력_중은_버리고_보낸_입력의_멈춤은_보낸다() {
        controller.typing(ROOM, new TypingMessage(true), ME);
        controller.typing(ROOM, new TypingMessage(true), ME);
        controller.typing(ROOM, new TypingMessage(false), ME);
        controller.typing(ROOM, new TypingMessage(true), ME); // 멈춘 뒤 다시 시작은 바로 보내요

        verify(realtime, times(2)).toTopic(eq("/topic/rooms/3/typing"), eq(new TypingEvent("TYPING", 3, 7, true)));
        verify(realtime).toTopic("/topic/rooms/3/typing", new TypingEvent("TYPING", 3, 7, false));
    }

    @Test
    void 방에_들어갈_수_없는_사람은_보내지_않는다() {
        when(auth.canSubscribe("/topic/rooms/3/typing", 7)).thenReturn(false);

        controller.typing(ROOM, new TypingMessage(true), ME);

        verify(realtime, never()).toTopic(anyString(), any());
    }

    @Test
    void 앞서_보낸_입력_중이_없으면_멈춤은_보내지_않는다() {
        controller.typing(ROOM, new TypingMessage(false), ME);
        controller.typing(ROOM, new TypingMessage(true), ME);
        controller.typing(ROOM, new TypingMessage(false), ME);
        controller.typing(ROOM, new TypingMessage(false), ME);

        verify(realtime, times(1)).toTopic("/topic/rooms/3/typing", new TypingEvent("TYPING", 3, 7, false));
    }

    @Test
    void 켜고_끄기를_반복해도_10초에_20번까지만_전달한다() {
        for (int i = 0; i < 50; i++) {
            controller.typing(ROOM, new TypingMessage(true), ME);
            controller.typing(ROOM, new TypingMessage(false), ME);
        }

        verify(realtime, times(ChatTypingController.MAX_PER_WINDOW)).toTopic(eq("/topic/rooms/3/typing"), any());
    }

    @Test
    void 권한이_없어서_버린_신호는_횟수에_넣지_않는다() {
        when(auth.canSubscribe("/topic/rooms/4/typing", 7)).thenReturn(false);
        for (int i = 0; i < 50; i++) {
            controller.typing(4, new TypingMessage(true), ME);
        }

        controller.typing(ROOM, new TypingMessage(true), ME);

        verify(realtime).toTopic("/topic/rooms/3/typing", new TypingEvent("TYPING", 3, 7, true));
    }

    @Test
    void 방에서_빠지면_바로_더_보내지_못한다() {
        controller.typing(ROOM, new TypingMessage(true), ME);
        when(auth.canSubscribe("/topic/rooms/3/typing", 7)).thenReturn(false);
        guard.onServerNotice(new ServerNotice(SubscriptionGuard.MEMBER_REMOVED, Map.of("userId", 7)));

        controller.typing(ROOM, new TypingMessage(false), ME);

        verify(realtime, times(1)).toTopic(eq("/topic/rooms/3/typing"), any());
    }

    @Test
    void 로그인_정보가_없으면_무시한다() {
        controller.typing(ROOM, new TypingMessage(true), null);

        verify(realtime, never()).toTopic(anyString(), any());
    }
}

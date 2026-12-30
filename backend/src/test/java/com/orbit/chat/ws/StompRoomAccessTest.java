package com.orbit.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.util.ReflectionTestUtils;

import com.orbit.chat.ChatJdbc;
import com.orbit.chat.ChatRoom;
import com.orbit.chat.ChatRoomRepository;
import com.orbit.common.TeamLookup;
import com.orbit.common.auth.UserTokenResolver;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.realtime.LiveSessions;

/** 지정 멤버 채팅방의 웹소켓 구독 권한 검사 (DB 없이 돌아가요) */
class StompRoomAccessTest {

    final LiveSessions live = mock(LiveSessions.class);
    final UserTokenResolver resolver = mock(UserTokenResolver.class);
    final ChatRoomRepository rooms = mock(ChatRoomRepository.class);
    final ChatJdbc chatJdbc = mock(ChatJdbc.class);
    final TeamLookup teamAccess = mock(TeamLookup.class);
    final StompAuthInterceptor interceptor = new StompAuthInterceptor(
            resolver, rooms, chatJdbc, teamAccess, List.of(), live);

    private static Message<byte[]> frame(StompCommand command, String destination,
                                         StompAuthInterceptor.UserPrincipal user) {
        StompHeaderAccessor headers = StompHeaderAccessor.create(command);
        headers.setSessionId("s1");
        if (destination != null) {
            headers.setDestination(destination);
        }
        headers.setUser(user);
        headers.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }

    @Test
    void 끊김이_먼저_지나간_연결은_기억하지_않아요() {
        when(resolver.session(null, null)).thenReturn(new UserTokens.Session(7, 0, null));
        when(live.isOpen("s1")).thenReturn(false);

        interceptor.preSend(frame(StompCommand.CONNECT, null, null), null);

        assertThat(interceptor.principalOf("s1")).isNull();
        assertThat(interceptor.hasSession(7)).isFalse();
    }

    @Test
    void 열려_있는_연결은_기억하고_회의_화면_신호를_보낼_수_있어요() {
        when(resolver.session(null, null)).thenReturn(new UserTokens.Session(7, 0, null));
        when(resolver.stillValid(new UserTokens.Session(7, 0, null))).thenReturn(true);
        when(live.isOpen("s1")).thenReturn(true);

        interceptor.preSend(frame(StompCommand.CONNECT, null, null), null);

        assertThat(interceptor.hasSession(7)).isTrue();
        var user = interceptor.principalOf("s1");
        assertThat(interceptor.preSend(frame(StompCommand.SEND, "/app/meetings/12/here", user), null)).isNotNull();
        for (String bad : List.of("/app/meetings/12/signal", "/app/meetings/1234567890123456789/here")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(
                    () -> interceptor.preSend(frame(StompCommand.SEND, bad, user), null))
                    .isInstanceOf(org.springframework.messaging.MessageDeliveryException.class);
        }
    }

    @Test
    void 팀원이어도_지정_멤버_방에_속하지_않으면_구독할_수_없어요() {
        ChatRoom room = new ChatRoom(1L, "TEAM", "디자인");
        ReflectionTestUtils.setField(room, "id", 5L);
        when(rooms.findById(5L)).thenReturn(Optional.of(room));
        when(teamAccess.isMember(1L, 10L)).thenReturn(true);
        when(teamAccess.isMember(1L, 20L)).thenReturn(true);
        when(chatJdbc.canEnterRoom(5L, 10L)).thenReturn(true);
        when(chatJdbc.canEnterRoom(5L, 20L)).thenReturn(false);

        assertThat(interceptor.canSubscribe("/topic/rooms/5", 10L)).isTrue();
        assertThat(interceptor.canSubscribe("/topic/rooms/5", 20L)).isFalse();
    }
}

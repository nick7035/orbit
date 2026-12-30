package com.orbit.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.MessageBuilder;

/** 방송을 보낼 때의 구독 권한 재확인과 30초 기억 (DB 없이 돌아가요) */
class SubscriptionGuardTest {

    static final String ROOM = "/topic/rooms/3";
    static final StompAuthInterceptor.UserPrincipal USER = new StompAuthInterceptor.UserPrincipal(7, 0, null);

    final StompAuthInterceptor auth = mock(StompAuthInterceptor.class);
    final AtomicLong now = new AtomicLong(1_000);
    final SubscriptionGuard guard = new SubscriptionGuard(auth,
            mock(com.orbit.common.realtime.RealtimeRelay.class), now::get);

    @org.junit.jupiter.api.BeforeEach
    void 로그인은_살아_있어요() {
        when(auth.stillValid(USER)).thenReturn(true);
    }

    private static Message<byte[]> message(String destination) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setDestination(destination);
        headers.setSessionId("s1");
        headers.setUser(USER);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }

    @Test
    void 권한이_없으면_버리고_30초_동안_기억해요() {
        when(auth.canSubscribe(ROOM, 7)).thenReturn(true);
        assertThat(guard.preSend(message(ROOM), null)).isNotNull();

        when(auth.canSubscribe(ROOM, 7)).thenReturn(false);
        assertThat(guard.preSend(message(ROOM), null)).isNotNull(); // 아직 기억하고 있어요
        verify(auth, times(1)).canSubscribe(ROOM, 7);

        now.addAndGet(SubscriptionGuard.TTL_MS + 1);
        assertThat(guard.preSend(message(ROOM), null)).isNull();
    }

    @Test
    void 팀에서_빠지면_바로_다시_확인해요() {
        when(auth.canSubscribe(ROOM, 7)).thenReturn(true);
        assertThat(guard.preSend(message(ROOM), null)).isNotNull();

        when(auth.canSubscribe(ROOM, 7)).thenReturn(false);
        guard.onServerNotice(new com.orbit.common.realtime.ServerNotice("member-removed", java.util.Map.of("userId", 7)));
        assertThat(guard.preSend(message(ROOM), null)).isNull();
    }

    @Test
    void 비밀번호를_바꾸기_전_연결에는_아무것도_안_보내요() {
        when(auth.stillValid(USER)).thenReturn(false);
        when(auth.canSubscribe(ROOM, 7)).thenReturn(true);

        assertThat(guard.preSend(message(ROOM), null)).isNull();
        assertThat(guard.preSend(message("/queue/notifications-users1"), null)).isNull();
    }

    @Test
    void 확인하는_동안_지워진_기억은_남기지_않아요() {
        when(auth.canSubscribe(ROOM, 7)).thenAnswer(call -> {
            guard.evictUser(7); // 권한을 읽은 직후, 넣기 전에 방에서 빠졌어요
            return true;
        }).thenReturn(false);

        assertThat(guard.preSend(message(ROOM), null)).isNotNull();
        assertThat(guard.preSend(message(ROOM), null)).isNull(); // 낡은 "허용"을 30초 쓰지 않고 다시 확인해요
    }

    @Test
    void 지운_지정_멤버_방의_방송은_있던_사람만_30초_동안_받아요() {
        when(auth.canSubscribe(ROOM, 7)).thenReturn(false); // 방이 지워져서 DB 로는 확인할 수 없어요
        guard.onServerNotice(new com.orbit.common.realtime.ServerNotice("room-deleted",
                java.util.Map.of("roomId", 3, "userIds", java.util.List.of(7))));

        assertThat(guard.allowed(7, ROOM)).isTrue();
        assertThat(guard.allowed(8, ROOM)).isFalse();
        assertThat(guard.allowed(7, "/topic/rooms/4")).isFalse();

        now.addAndGet(SubscriptionGuard.TTL_MS + 1);
        assertThat(guard.allowed(7, ROOM)).isFalse();
    }

    @Test
    void 지운_팀_전체_방의_방송은_지금_그_팀을_볼_수_있는_사람이_받아요() {
        when(auth.canSubscribe("/topic/teams/1/chat", 7)).thenReturn(true);
        guard.onServerNotice(new com.orbit.common.realtime.ServerNotice("room-deleted",
                java.util.Map.of("roomId", 3, "teamId", 1)));

        assertThat(guard.allowed(7, ROOM)).isTrue();
        assertThat(guard.allowed(8, ROOM)).isFalse();
    }

    @Test
    void 개인_알림은_구독_권한을_확인하지_않아요() {
        assertThat(guard.preSend(message("/queue/notifications-users1"), null)).isNotNull();
        verify(auth, times(0)).canSubscribe(ROOM, 7);
    }

    @Test
    void 지정_멤버_방에서_빠지면_모든_서버에_구독_기억_삭제를_알려요() {
        com.orbit.common.realtime.RealtimeRelay relay = mock(com.orbit.common.realtime.RealtimeRelay.class);
        SubscriptionGuard g = new SubscriptionGuard(auth, relay, now::get);

        g.onChatRoomMemberRemoved(new com.orbit.chat.ChatRoomMemberRemoved(3L, 7L));

        verify(relay).toServers(SubscriptionGuard.MEMBER_REMOVED, java.util.Map.of("userId", 7L));
    }
}

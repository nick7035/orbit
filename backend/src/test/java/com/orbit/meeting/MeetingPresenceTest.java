package com.orbit.meeting;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.orbit.chat.ws.StompAuthInterceptor;
import com.orbit.common.realtime.LiveSessions;

/** 회의 화면 신호와 정리 (DB 없이 돌아가요) */
class MeetingPresenceTest {

    final MeetingService meetings = mock(MeetingService.class);
    final StompAuthInterceptor auth = mock(StompAuthInterceptor.class);
    final LiveSessions live = mock(LiveSessions.class);
    final MeetingPresence presence = new MeetingPresence(meetings, auth, live, false);

    @AfterEach
    void 끄기() {
        presence.shutdown();
    }

    @Test
    void 화면이_열려_있는_동안_갱신하고_닫으면_멈춰요() {
        when(live.isOpen("s1")).thenReturn(true);
        presence.here("s1", 7, 5, true);
        presence.refresh();
        verify(meetings, times(2)).touch(5, 7);

        presence.here("s1", 7, 6, false); // 다른 회의의 "닫았어요"는 지금 회의를 지우지 않아요
        presence.refresh();
        verify(meetings, times(3)).touch(5, 7);

        presence.here("s1", 7, 5, false);
        presence.refresh();
        verify(meetings, times(3)).touch(5, 7);
    }

    @Test
    void 이미_끊긴_연결의_신호는_남기지_않아요() {
        when(live.isOpen("s1")).thenReturn(false);

        presence.here("s1", 7, 5, true);
        presence.refresh();

        verify(meetings, never()).touch(anyLong(), anyLong());
    }

    @Test
    void 한_건이_실패해도_다음_건을_정리해요() {
        when(meetings.seenReady()).thenReturn(true);
        when(meetings.unseenParticipants()).thenReturn(List.of(
                new MeetingService.Participant(1, 7), new MeetingService.Participant(2, 8)));
        doThrow(new IllegalStateException("DB")).when(meetings).removeUnseen(1, 7);
        when(meetings.emptyMeetings()).thenReturn(List.of(3L));

        presence.sweep();

        verify(meetings).removeUnseen(2, 8);
        verify(meetings).endIfEmpty(3);
    }

    @Test
    void 칸이_없으면_정리를_돌리지_않아요() {
        presence.sweep();

        verify(meetings, never()).unseenParticipants();
        verify(meetings, never()).emptyMeetings();
    }

    @Test
    void 이_서버에_연결이_남은_사람은_내보내지_않아요() {
        Instant at = Instant.now();
        when(auth.hasSession(7)).thenReturn(true);

        presence.removeIfStillGone("7", at);
        presence.removeIfStillGone("8", at);

        verify(meetings, never()).removeFromActiveMeetings(7, at);
        verify(meetings).removeFromActiveMeetings(8, at);
    }
}

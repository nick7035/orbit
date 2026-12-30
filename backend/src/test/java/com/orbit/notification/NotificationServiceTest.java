package com.orbit.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.NotificationDtos.NotificationDto;
import com.orbit.notification.NotificationDtos.NotificationPage;
import com.orbit.notification.NotificationDtos.UnreadCount;
import com.orbit.notification.NotificationType.Tab;

/** 알림 센터 규칙 확인 (DB 없이 돌아가요) */
class NotificationServiceTest {

    static final long TEAM = 1L, ME = 10L, KIM = 11L, PARK = 12L;

    NotificationRepository repo;
    RealtimeRelay realtime;
    NotificationService service;

    @BeforeEach
    void setUp() {
        repo = mock(NotificationRepository.class);
        realtime = mock(RealtimeRelay.class);
        service = new NotificationService(repo, realtime, mock(NotificationSettingsRepository.class),
                java.time.Clock.systemUTC());
        when(repo.insert(anyLong(), any(), anyBoolean())).thenAnswer(inv -> Optional.of(dto(inv.getArgument(0, Long.class) * 100)));
    }

    static NotificationDto dto(long id) {
        return new NotificationDto(id, TEAM, "오르빗", "TASK", "TASK", "제목", null, null, false, false, OffsetDateTime.now());
    }

    @Test
    void 본인과_null_중복은_빼고_한_번씩만_보낸다() {
        Notice notice = Notice.of(NotificationType.TASK, TEAM, "할 일을 맡았어요").from(ME);

        List<NotificationDto> sent = service.send(notice, Arrays.asList(ME, KIM, null, KIM, PARK));

        assertThat(sent).extracting(NotificationDto::id).containsExactly(KIM * 100, PARK * 100);
        verify(repo, never()).insert(eq(ME), any(), anyBoolean());
        verify(realtime).toUser(KIM, NotificationService.USER_QUEUE, sent.get(0));
        verify(realtime).toUser(PARK, NotificationService.USER_QUEUE, sent.get(1));
    }

    @Test
    void 알림을_꺼_둔_사람에게는_웹소켓도_보내지_않는다() {
        when(repo.insert(eq(KIM), any(), anyBoolean())).thenReturn(Optional.empty());

        List<NotificationDto> sent = service.send(Notice.of(NotificationType.MENTION, TEAM, "불렀어요"), KIM);

        assertThat(sent).isEmpty();
        verify(realtime, never()).toUser(anyLong(), any(), any());
    }

    @Test
    void 제목은_다듬고_너무_길면_자르고_빈_설명은_null() {
        ArgumentCaptor<Notice> saved = ArgumentCaptor.forClass(Notice.class);

        service.send(Notice.of(NotificationType.FILE, TEAM, "  " + "가".repeat(300) + " ").body("   "), KIM);

        verify(repo).insert(eq(KIM), saved.capture(), eq(false));
        assertThat(saved.getValue().title()).hasSize(NotificationService.TITLE_MAX).endsWith("…");
        assertThat(saved.getValue().body()).isNull();
    }

    @Test
    void 제목이_없거나_바깥_주소면_보내지_않는다() {
        assertThatThrownBy(() -> service.send(Notice.of(NotificationType.TASK, TEAM, " "), KIM))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.send(
                Notice.of(NotificationType.TASK, TEAM, "제목").link("https://evil.example"), KIM))
                .isInstanceOf(IllegalArgumentException.class);
        verify(repo, never()).insert(anyLong(), any(), anyBoolean());
    }

    @Test
    void 탭별로_종류를_거른다_마감은_할_일_탭() {
        assertThat(Tab.ALL.types()).isNull();
        assertThat(Tab.TASK.types()).containsExactly(NotificationType.TASK, NotificationType.DEADLINE);
        assertThat(Tab.MENTION.types()).containsExactly(NotificationType.MENTION);
    }

    @Test
    void 목록은_하나_더_읽어서_다음_쪽이_있는지_안다() {
        when(repo.list(ME, Tab.TASK.types(), null, 3, false)).thenReturn(List.of(dto(9), dto(8), dto(7)));

        NotificationPage page = service.list(ME, null, Tab.TASK, null, 2, false);

        assertThat(page.items()).extracting(NotificationDto::id).containsExactly(9L, 8L);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextBefore()).isEqualTo(8L);
    }

    @Test
    void 마지막_쪽이면_다음_쪽이_없다() {
        when(repo.list(eq(ME), isNull(), isNull(), eq(21), eq(true))).thenReturn(List.of(dto(1)));

        NotificationPage page = service.list(ME, null, Tab.ALL, null, 20, true);

        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextBefore()).isNull();
    }

    @Test
    void 안_읽은_개수는_탭으로_묶고_탭_없는_종류는_전체에만_센다() {
        when(repo.unreadByType(ME)).thenReturn(Map.of(
                NotificationType.TASK, 2L, NotificationType.DEADLINE, 1L,
                NotificationType.MENTION, 4L, NotificationType.TEAM, 5L));

        UnreadCount count = service.unreadCount(ME, null);

        assertThat(count.total()).isEqualTo(12);
        assertThat(count.byTab()).containsExactly(
                Map.entry("MENTION", 4L), Map.entry("TASK", 3L), Map.entry("COMMIT", 0L), Map.entry("FILE", 0L),
                Map.entry("REQUEST", 0L), Map.entry("QUOTE", 0L), Map.entry("CONTRACT", 0L));
    }

    @Test
    void Orbit_과_마켓은_따로_세고_따로_읽음_처리한다() {
        when(repo.unreadByType(ME)).thenReturn(Map.of(
                NotificationType.TASK, 2L, NotificationType.MARKET, 3L,
                NotificationType.MARKET_DEVLOG, 1L, NotificationType.MARKET_QUOTE, 5L));

        assertThat(service.unreadCount(ME, NotificationType.Area.ORBIT).total()).isEqualTo(2);
        UnreadCount market = service.unreadCount(ME, NotificationType.Area.MARKET);
        assertThat(market.total()).isEqualTo(9);
        assertThat(market.byTab()).containsEntry("CONTRACT", 4L).containsEntry("QUOTE", 5L).containsEntry("TASK", 0L);

        service.markAllRead(ME, NotificationType.Area.MARKET, Tab.ALL);
        verify(repo).markAllRead(ME, List.of(NotificationType.MARKET, NotificationType.MARKET_REQUEST,
                NotificationType.MARKET_QUOTE, NotificationType.MARKET_DEVLOG));
    }

    @Test
    void 남의_알림은_읽음_처리할_수_없다() {
        when(repo.markRead(ME, 5L)).thenReturn(false);

        assertThatThrownBy(() -> service.markRead(ME, 5L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.NOTIFICATION_NOT_FOUND);
    }
}

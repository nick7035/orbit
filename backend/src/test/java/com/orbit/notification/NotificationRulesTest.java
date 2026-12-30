package com.orbit.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.orbit.common.error.BusinessException;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.AlertDtos.DueAlert;
import com.orbit.notification.AlertDtos.QuietHoursSetting;
import com.orbit.notification.AlertDtos.TaskSummary;
import com.orbit.notification.NotificationDtos.NotificationDto;

/** 알림 보내는 시점(배정·마감)과 방해 금지 규칙 (DB 없이 돌아가요) */
class NotificationRulesTest {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final long ME = 1L, OTHER = 2L, TEAM = 10L, TASK = 100L;

    NotificationRepository repo;
    NotificationSettingsRepository settings;
    RealtimeRelay ws;
    TaskAlertRepository taskRepo;

    @BeforeEach
    void setUp() {
        repo = mock(NotificationRepository.class);
        settings = mock(NotificationSettingsRepository.class);
        ws = mock(RealtimeRelay.class);
        taskRepo = mock(TaskAlertRepository.class);
        when(repo.insert(anyLong(), any(), anyBoolean())).thenAnswer(inv -> Optional.of(
                dto(inv.getArgument(0, Long.class), inv.getArgument(2, Boolean.class))));
    }

    static NotificationDto dto(long userId, boolean silent) {
        return new NotificationDto(userId * 100, TEAM, "오르빗", "TASK", "TASK", "제목", null, null, silent, false,
                OffsetDateTime.now());
    }

    /** 2026-11-27(금) hour:00 한국 시간에 멈춘 시계 */
    static Clock clockAt(int hour) {
        return Clock.fixed(LocalDateTime.of(2026, 11, 27, hour, 0).atZone(SEOUL).toInstant(), SEOUL);
    }

    NotificationService service(int hour) {
        return new NotificationService(repo, ws, settings, clockAt(hour));
    }

    static QuietHours nightQuiet() {
        return new QuietHours(LocalTime.of(22, 0), LocalTime.of(8, 0), EnumSet.allOf(DayOfWeek.class), true);
    }

    // ── 방해 금지 (알림 센터 send 안에서) ─────────────────────

    @Test
    void 방해_금지_중이면_목록에는_남기고_웹소켓으로_띄우지_않는다() {
        when(settings.findQuietHours(OTHER, NotificationType.Area.ORBIT)).thenReturn(Optional.of(nightQuiet()));

        List<NotificationDto> sent = service(23).send(Notice.of(NotificationType.TASK, TEAM, "제목"), OTHER);

        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().silent()).isTrue();
        verify(repo).insert(eq(OTHER), any(), eq(true));
        verify(ws, never()).toUser(anyLong(), any(), any());
    }

    @Test
    void 방해_금지_시간이_아니면_바로_띄운다() {
        when(settings.findQuietHours(OTHER, NotificationType.Area.ORBIT)).thenReturn(Optional.of(nightQuiet()));

        service(12).send(Notice.of(NotificationType.TASK, TEAM, "제목"), OTHER);

        verify(repo).insert(eq(OTHER), any(), eq(false));
        verify(ws).toUser(eq(OTHER), eq(NotificationService.USER_QUEUE), any());
    }

    @Test
    void 여러_명에게_보내면_방해_금지인_사람만_조용히() {
        when(settings.findQuietHours(OTHER, NotificationType.Area.ORBIT)).thenReturn(Optional.of(nightQuiet()));

        service(23).send(Notice.of(NotificationType.TASK, TEAM, "제목"), OTHER, 3L);

        verify(repo).insert(eq(OTHER), any(), eq(true));
        verify(repo).insert(eq(3L), any(), eq(false));
        verify(ws, never()).toUser(eq(OTHER), any(), any());
        verify(ws).toUser(eq(3L), any(), any());
    }

    @Test
    void 멘션_허용이면_방해_금지_중에도_멘션은_띄운다() {
        when(settings.findQuietHours(OTHER, NotificationType.Area.ORBIT)).thenReturn(Optional.of(nightQuiet()));

        service(23).send(Notice.of(NotificationType.MENTION, TEAM, "불렀어요"), OTHER);

        verify(repo).insert(eq(OTHER), any(), eq(false));
    }

    // ── 할 일 배정 알림 ──────────────────────────────────

    TaskNotifier taskNotifier(NotificationService notifications) {
        when(taskRepo.findTaskSummary(TASK)).thenReturn(Optional.of(
                new TaskSummary(TASK, TEAM, "오르빗 개발팀", 3, "로그인 화면", LocalDate.of(2026, 12, 5))));
        when(taskRepo.findDisplayName(TEAM, ME)).thenReturn("오르빗리더");
        return new TaskNotifier(notifications, taskRepo);
    }

    @Test
    void 다른_사람을_담당자로_정하면_그_사람에게_알림() {
        NotificationService ns = mock(NotificationService.class);
        taskNotifier(ns).created(TASK, OTHER, ME);

        ArgumentCaptor<Notice> sent = ArgumentCaptor.forClass(Notice.class);
        verify(ns).send(sent.capture(), eq(OTHER));
        Notice n = sent.getValue();
        assertThat(n.type()).isEqualTo(NotificationType.TASK);
        assertThat(n.teamId()).isEqualTo(TEAM);
        assertThat(n.body()).isEqualTo("오르빗리더님이 #3 로그인 화면을 맡겼어요 · 마감 12월 5일");
        assertThat(n.link()).isEqualTo("/teams/10/board?task=100");
        assertThat(n.actorId()).isEqualTo(ME);
    }

    @Test
    void 스스로_맡거나_담당자가_없으면_알림_없음() {
        NotificationService ns = mock(NotificationService.class);
        TaskNotifier notifier = taskNotifier(ns);

        notifier.created(TASK, ME, ME);
        notifier.created(TASK, null, ME);
        notifier.updated(TASK, OTHER, null, false, ME);  // 담당자에서 빠진 사람
        notifier.updated(TASK, OTHER, OTHER, false, ME); // 담당자 그대로 (제목만 고침)
        verify(ns, never()).send(any(Notice.class), any(Long[].class));
    }

    @Test
    void 담당자를_바꾸면_새_담당자에게만_알림() {
        NotificationService ns = mock(NotificationService.class);
        taskNotifier(ns).updated(TASK, 3L, OTHER, false, ME);

        verify(ns, times(1)).send(any(Notice.class), eq(OTHER));
    }

    @Test
    void 마감일이_바뀌면_보낸_기록을_지워서_다시_보낸다() {
        TaskNotifier notifier = taskNotifier(mock(NotificationService.class));

        notifier.updated(TASK, OTHER, OTHER, true, ME);
        verify(taskRepo).clearDueAlerts(TASK);

        notifier.updated(TASK, OTHER, OTHER, false, ME);
        verify(taskRepo, times(1)).clearDueAlerts(anyLong());
    }

    // ── 마감 알림 ────────────────────────────────────────

    static DueAlert due(String kind, LocalDate date) {
        return new DueAlert(TASK, OTHER, kind, TEAM, "오르빗 개발팀", 3, "로그인 화면", date);
    }

    @Test
    void 아홉_시_전에는_마감_알림을_보내지_않는다() {
        var result = new DeadlineAlertService(taskRepo, mock(NotificationService.class), clockAt(8), 9).check();

        assertThat(result.sent()).isZero();
        assertThat(result.skipped()).isNotNull();
        verify(taskRepo, never()).claimDueAlerts(any(), any(), any());
    }

    @Test
    void 오늘_내일_마감을_한국_날짜로_찾아서_새로_기록한_것만_보낸다() {
        LocalDate today = LocalDate.of(2026, 11, 27);
        when(taskRepo.claimDueAlerts(eq(today), any(), any())).thenReturn(List.of(
                due("D1", today.plusDays(1)), due("DDAY", today)));
        when(repo.insert(anyLong(), any(), anyBoolean()))
                .thenReturn(Optional.of(dto(OTHER, false)), Optional.empty()); // 두 번째는 마감 알림을 꺼 둔 경우

        var result = new DeadlineAlertService(taskRepo, service(9), clockAt(9), 9).check();

        assertThat(result.sent()).isEqualTo(1);
        verify(taskRepo).claimDueAlerts(today,
                today.atStartOfDay(SEOUL).toOffsetDateTime(),
                today.plusDays(2).atStartOfDay(SEOUL).toOffsetDateTime());
    }

    @Test
    void 마감_알림_문구() {
        Notice d1 = DeadlineAlertService.toNotice(due("D1", LocalDate.of(2026, 11, 28)));
        Notice dday = DeadlineAlertService.toNotice(due("DDAY", LocalDate.of(2026, 11, 27)));

        assertThat(d1.title()).isEqualTo("내일 마감인 할 일이 있어요");
        assertThat(d1.body()).isEqualTo("[오르빗 개발팀] #3 로그인 화면 · 마감 11월 28일");
        assertThat(d1.link()).isEqualTo("/teams/10/board?task=100");
        assertThat(dday.title()).isEqualTo("오늘 마감인 할 일이 있어요");
        assertThat(dday.type()).isEqualTo(NotificationType.DEADLINE);
    }

    @Test
    void 마감이_지난_알림_문구() {
        Notice over = DeadlineAlertService.toNotice(due("OD3", LocalDate.of(2026, 11, 24)));

        assertThat(over.title()).isEqualTo("마감일이 3일 지났어요");
        assertThat(over.body()).isEqualTo("[오르빗 개발팀] #3 로그인 화면 · 마감 11월 24일 · 아직 끝나지 않았어요");
        assertThat(over.link()).isEqualTo("/teams/10/board?task=100");
        assertThat(over.type()).isEqualTo(NotificationType.DEADLINE);
        assertThat(DeadlineAlertService.overdueDays("DDAY")).isZero();
    }

    @Test
    void 마감이_지난_할_일도_하루에_한_번_찾아서_보낸다() {
        LocalDate today = LocalDate.of(2026, 11, 27);
        when(taskRepo.claimOverdueAlerts(today, 30)).thenReturn(List.of(due("OD1", today.minusDays(1))));
        when(repo.insert(anyLong(), any(), anyBoolean())).thenReturn(Optional.of(dto(OTHER, false)));

        var result = new DeadlineAlertService(taskRepo, service(9), clockAt(9), 9).check();

        assertThat(result.sent()).isEqualTo(1);
        verify(taskRepo).claimOverdueAlerts(today, 30);
    }

    @Test
    void 지난_알림을_0일로_끄면_찾지_않는다() {
        new DeadlineAlertService(taskRepo, service(9), clockAt(9), 9, 0).check();

        verify(taskRepo, never()).claimOverdueAlerts(any(), anyInt());
    }

    // ── 방해 금지 설정 검사 ─────────────────────────────────

    @Test
    void 방해_금지를_켜려면_시각과_요일이_필요하다() {
        Set<DayOfWeek> days = EnumSet.of(DayOfWeek.MONDAY);
        LocalTime t = LocalTime.of(23, 0);

        assertThatThrownBy(() -> NotificationSettingsService.validate(new QuietHoursSetting(true, null, t, days, true)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> NotificationSettingsService.validate(new QuietHoursSetting(true, t, t, days, true)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> NotificationSettingsService.validate(
                new QuietHoursSetting(true, t, LocalTime.of(7, 0), Set.of(), true)))
                .isInstanceOf(BusinessException.class);
        NotificationSettingsService.validate(new QuietHoursSetting(true, t, LocalTime.of(7, 0), days, true));
    }
}

package com.orbit.notification;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.notification.AlertDtos.DeadlineCheckResult;
import com.orbit.notification.AlertDtos.DueAlert;

/**
 * 마감 하루 전(D1)·당일(DDAY) 알림, 그리고 마감이 지나면 하루에 한 번 "마감일이 N일 지났어요"(OD{N}, 30일까지).
 * 10분마다(NotificationConfig 의 스케줄러) 검사해요.
 *
 * - 마감일은 날짜만 있어서, 자정에 알림이 가지 않게 오전 9시(app.notification.deadline-send-hour) 이후에만 보내요.
 *   9시 이후에 내일 마감 카드를 만들면 다음 검사(최대 10분 뒤)에 가요.
 * - 받는 사람은 담당자만. 담당자가 없거나 완료된 카드는 보내지 않아요.
 * - "보낸 기록"(deadline_alerts_sent)을 먼저 남기고 보내서 같은 알림은 한 번만 가요.
 *   알림을 꺼 둔 사람도 기록은 남아서, 나중에 켜도 지난 마감 알림이 한꺼번에 오지 않아요.
 */
@Service
public class DeadlineAlertService {

    /** 마감이 지난 알림은 며칠째까지 보낼지 (기본 30일. 끝없이 오지 않게) */
    static final int DEFAULT_OVERDUE_MAX_DAYS = 30;

    private final TaskAlertRepository repository;
    private final NotificationService notifications;
    private final Clock clock;
    private final int sendHour;
    private final int overdueMaxDays;

    @Autowired
    public DeadlineAlertService(TaskAlertRepository repository, NotificationService notifications, Clock clock,
                                @Value("${app.notification.deadline-send-hour:9}") int sendHour,
                                @Value("${app.notification.overdue-max-days:30}") int overdueMaxDays) {
        this.repository = repository;
        this.notifications = notifications;
        this.clock = clock;
        this.sendHour = sendHour;
        this.overdueMaxDays = Math.max(0, Math.min(overdueMaxDays, 999));
    }

    DeadlineAlertService(TaskAlertRepository repository, NotificationService notifications, Clock clock, int sendHour) {
        this(repository, notifications, clock, sendHour, DEFAULT_OVERDUE_MAX_DAYS);
    }

    /** 마감 알림 검사. 보내는 시각(기본 9시) 전이면 넘어가요 */
    @Transactional
    public DeadlineCheckResult check() {
        ZonedDateTime now = ZonedDateTime.now(clock);
        if (now.getHour() < sendHour) {
            return new DeadlineCheckResult(now.toOffsetDateTime(), 0, "%d시 전이라 보내지 않았어요".formatted(sendHour));
        }

        LocalDate today = now.toLocalDate();
        List<DueAlert> alerts = repository.claimDueAlerts(today,
                today.atStartOfDay(now.getZone()).toOffsetDateTime(),
                today.plusDays(2).atStartOfDay(now.getZone()).toOffsetDateTime());

        int sent = 0;
        for (DueAlert alert : alerts) {
            sent += notifications.send(toNotice(alert), alert.userId()).size();
        }
        // 마감이 지난 할 일: 하루 지날 때마다 "N일 지났어요"
        if (overdueMaxDays > 0) {
            for (DueAlert alert : repository.claimOverdueAlerts(today, overdueMaxDays)) {
                sent += notifications.send(toNotice(alert), alert.userId()).size();
            }
        }
        return new DeadlineCheckResult(now.toOffsetDateTime(), sent, null);
    }

    /** OD3 → 3 (마감이 지난 날 수). 지난 알림이 아니면 0 */
    static int overdueDays(String kind) {
        if (kind == null || !kind.startsWith("OD")) return 0;
        try {
            return Integer.parseInt(kind.substring(2));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static Notice toNotice(DueAlert alert) {
        int over = overdueDays(alert.kind());
        if (over > 0) {
            String body = "[%s] #%d %s · 마감 %d월 %d일 · 아직 끝나지 않았어요".formatted(alert.teamName(), alert.number(),
                    alert.title(), alert.dueDate().getMonthValue(), alert.dueDate().getDayOfMonth());
            return Notice.of(NotificationType.DEADLINE, alert.teamId(), "마감일이 %d일 지났어요".formatted(over))
                    .push("마감일이 %d일 지났어요".formatted(over))
                    .body(body)
                    .link(TaskNotifier.taskLink(alert.teamId(), alert.taskId()));
        }
        boolean dday = "DDAY".equals(alert.kind());
        String title = dday ? "오늘 마감인 할 일이 있어요" : "내일 마감인 할 일이 있어요";
        String body = "[%s] #%d %s · 마감 %d월 %d일".formatted(alert.teamName(), alert.number(), alert.title(),
                alert.dueDate().getMonthValue(), alert.dueDate().getDayOfMonth());
        return Notice.of(NotificationType.DEADLINE, alert.teamId(), title)
                .push(title)
                .body(body)
                .link(TaskNotifier.taskLink(alert.teamId(), alert.taskId()));
    }
}

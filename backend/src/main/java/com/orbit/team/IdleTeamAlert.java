package com.orbit.team;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.ClusterLock;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;

/**
 * 오래 안 쓴 팀 알림 (유령 팀 정리).
 *
 * <p>30일 동안 아무 활동이 없는 팀이면 팀장에게 "더 쓰지 않으면 팀을 삭제해 주세요" 알림을 보내요.
 * 팀을 다시 쓰거나 삭제할 때까지 7일마다 다시 보내요. 자동으로 지우지는 않아요 (삭제는 팀장이 직접).
 *
 * <ul>
 *   <li>활동: 할 일 만들기·고치기, 팀 대화, 파일 올리기, 일정, 회의, 활동 기록(activity_logs) 중 가장 늦은 시각</li>
 *   <li>개인 공간과 보관한 팀은 빼요</li>
 *   <li>서버가 여러 대여도 한 서버만 보내요 (ClusterLock)</li>
 * </ul>
 */
@Component
public class IdleTeamAlert {

    private static final Logger log = LoggerFactory.getLogger(IdleTeamAlert.class);

    private final JdbcTemplate jdbc;
    private final NotificationService notifications;
    private final ClusterLock lock;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int idleDays;
    private final int repeatDays;

    public IdleTeamAlert(JdbcTemplate jdbc, NotificationService notifications, ClusterLock lock,
                         PlatformTransactionManager transactionManager, Clock clock,
                         @Value("${orbit.team.idle-days:30}") int idleDays,
                         @Value("${orbit.team.idle-repeat-days:7}") int repeatDays) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.lock = lock;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.idleDays = idleDays;
        this.repeatDays = repeatDays;
    }

    /** 알릴 팀 한 개: 팀 이름, 팀장, 마지막 활동 */
    record IdleTeam(Long teamId, String name, Long leaderId, OffsetDateTime lastActive) {
    }

    @Scheduled(initialDelayString = "${orbit.team.idle-check-initial-delay:PT2M}",
            fixedDelayString = "${orbit.team.idle-check-interval:PT6H}")
    void run() {
        try {
            lock.runIfFree(ClusterLock.Job.IDLE_TEAM_ALERT, this::check);
        } catch (RuntimeException e) {
            // 한 번 실패해도 다음 검사는 계속 돌아요
            log.warn("오래 안 쓴 팀 알림 검사 실패", e);
        }
    }

    /** @return 알림을 보낸 팀 수 */
    int check() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        int sent = 0;
        for (IdleTeam team : findIdle(now)) {
            try {
                tx.executeWithoutResult(status -> notify(team, now));
                sent++;
            } catch (RuntimeException e) {
                log.warn("오래 안 쓴 팀 알림을 보내지 못했어요 (team {})", team.teamId(), e);
            }
        }
        if (sent > 0) {
            log.info("오래 안 쓴 팀 {}곳의 팀장에게 알림을 보냈어요", sent);
        }
        return sent;
    }

    List<IdleTeam> findIdle(OffsetDateTime now) {
        return jdbc.query("""
                select t.id, t.name, l.user_id as leader_id, a.last_active
                  from teams t
                  join team_members l on l.team_id = t.id and l.role = 'LEADER'
                  cross join lateral (
                      select greatest(
                          t.created_at,
                          (select max(created_at) from activity_logs where team_id = t.id),
                          (select max(greatest(created_at, updated_at)) from tasks where team_id = t.id),
                          (select max(m.created_at) from chat_messages m
                             join chat_rooms r on r.id = m.room_id
                            where r.team_id = t.id and m.sender_id is not null), -- 자동 리포트 같은 시스템 글은 활동이 아니에요
                          (select max(created_at) from files where team_id = t.id),
                          (select max(created_at) from calendar_events where team_id = t.id),
                          (select max(started_at) from meetings where team_id = t.id)
                      ) as last_active
                  ) a
                 where not t.personal
                   and t.archived_at is null
                   and a.last_active < ?
                   and (t.idle_notified_at is null or t.idle_notified_at < ?)
                 order by t.id
                """, (rs, i) -> new IdleTeam(rs.getLong("id"), rs.getString("name"), rs.getLong("leader_id"),
                        rs.getObject("last_active", OffsetDateTime.class)),
                now.minusDays(idleDays), now.minusDays(repeatDays));
    }

    private void notify(IdleTeam team, OffsetDateTime now) {
        long days = java.time.Duration.between(team.lastActive(), now).toDays();
        notifications.send(Notice.of(NotificationType.TEAM, team.teamId(),
                        "'" + team.name() + "' 팀을 " + days + "일 동안 쓰지 않았어요")
                .push("오래 쓰지 않은 팀이 있어요")
                .body("더 쓰지 않을 팀이면 내 팀에서 보관해 주세요 (혼자 남은 팀은 삭제할 수도 있어요). 계속 쓸 거라면 이 알림은 무시해도 돼요. "
                        + "팀을 다시 쓰거나 보관·삭제할 때까지 " + repeatDays + "일마다 알려 드려요.")
                .link("/teams"), team.leaderId());
        jdbc.update("update teams set idle_notified_at = ? where id = ?", now, team.teamId());
    }
}

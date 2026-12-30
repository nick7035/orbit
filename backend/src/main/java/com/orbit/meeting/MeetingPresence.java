package com.orbit.meeting;

import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import com.orbit.chat.ws.StompAuthInterceptor;
import com.orbit.common.realtime.LiveSessions;
import com.orbit.team.TeamMemberRemoved;

import jakarta.annotation.PreDestroy;

/**
 * 나가기 요청 없이 회의에 남은 사람을 정리해요: 팀에서 빠졌거나, 회의 화면이 사라진 채 돌아오지 않는 경우.
 *
 * <ul>
 *   <li>회의 화면은 /app/meetings/{id}/here 로 "여기 있어요"를 알려요. 서버는 그 연결이 살아 있는 동안
 *       {@value #REFRESH_SECONDS}초마다 DB 의 last_seen_at 을 갱신해요 (V61)</li>
 *   <li>갱신이 오래 끊긴 참여는 어느 서버든 내보내요. 그래서 서버가 꺼져도, 서버가 여러 대여도 정리돼요</li>
 *   <li>신호를 받은 적 없는 참여(예전 화면, V61 전)는 이 서버의 연결이 끊기고 {@value #GRACE_SECONDS}초 뒤에 정리해요</li>
 * </ul>
 */
@Component
public class MeetingPresence {

    private static final Logger log = LoggerFactory.getLogger(MeetingPresence.class);
    /** 새로고침·잠깐 끊김은 이 안에 다시 붙어요 */
    static final long GRACE_SECONDS = 30;
    static final long REFRESH_SECONDS = 15;
    static final long SWEEP_SECONDS = 30;
    /** 서버가 다시 켜지면 화면이 다시 붙어 갱신할 시간을 줘요 */
    static final long FIRST_SWEEP_SECONDS = 150;

    private record Here(long meetingId, long userId) {
    }

    private final MeetingService meetings;
    private final StompAuthInterceptor auth;
    private final LiveSessions live;
    private final boolean workerEnabled;
    /** 회의 화면이 열려 있는 연결: 세션 id → 어느 회의의 누구 */
    private final Map<String, Here> screens = new ConcurrentHashMap<>();
    /** 끊긴 사람마다 정리 예약 하나 */
    private final Map<String, ScheduledFuture<?>> pending = new ConcurrentHashMap<>();
    private final ScheduledExecutorService later = executor("meeting-presence");
    private final ScheduledExecutorService refresher = executor("meeting-seen");
    /** 정리가 오래 걸려도 갱신이 밀리지 않게 따로 돌아요 */
    private final ScheduledExecutorService sweeper = executor("meeting-sweep");

    public MeetingPresence(MeetingService meetings, StompAuthInterceptor auth, LiveSessions live,
                           @Value("${orbit.meeting.presence.worker:true}") boolean workerEnabled) {
        this.meetings = meetings;
        this.auth = auth;
        this.live = live;
        this.workerEnabled = workerEnabled;
    }

    private static ScheduledExecutorService executor(String name) {
        return Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name(name).daemon().factory());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!workerEnabled) {
            return;
        }
        refresher.scheduleWithFixedDelay(this::refresh, REFRESH_SECONDS, REFRESH_SECONDS, TimeUnit.SECONDS);
        sweeper.scheduleWithFixedDelay(this::sweep, FIRST_SWEEP_SECONDS, SWEEP_SECONDS, TimeUnit.SECONDS);
    }

    /** 회의 화면이 알려 줘요. here 가 false 면 화면을 닫았어요 */
    public void here(String sessionId, long userId, long meetingId, boolean here) {
        if (sessionId == null) {
            return;
        }
        Here screen = new Here(meetingId, userId);
        if (!here) {
            screens.remove(sessionId, screen);
            return;
        }
        screens.put(sessionId, screen);
        // 끊김 알림이 먼저 지나갔으면 남기지 않아요 (넣은 뒤에 봐야 놓치지 않아요)
        if (!live.isOpen(sessionId)) {
            screens.remove(sessionId, screen);
            return;
        }
        touch(screen);
    }

    /** 이 서버에 열려 있는 회의 화면들의 갱신 */
    void refresh() {
        screens.values().stream().distinct().forEach(this::touch);
    }

    private void touch(Here screen) {
        try {
            meetings.touch(screen.meetingId(), screen.userId());
        } catch (RuntimeException ex) {
            log.warn("회의 참여 갱신을 하지 못했어요 (meeting {}, user {})", screen.meetingId(), screen.userId(), ex);
        }
    }

    /** 남은 흔적 정리. 한 건이 한 트랜잭션이라, 하나가 실패해도 나머지는 계속해요 */
    void sweep() {
        try {
            if (!meetings.seenReady()) {
                return;
            }
            meetings.closeRowsOfEndedMeetings();
        } catch (RuntimeException ex) {
            log.warn("회의 정리를 하지 못했어요", ex);
        }
        each(meetings::unseenParticipants, p -> meetings.removeUnseen(p.meetingId(), p.userId()));
        each(meetings::expiredParticipants, p -> meetings.closeExpired(p.meetingId(), p.userId()));
        each(meetings::emptyMeetings, meetings::endIfEmpty);
    }

    private static <T> void each(Supplier<List<T>> find, Consumer<T> clean) {
        List<T> found;
        try {
            found = find.get();
        } catch (RuntimeException ex) {
            log.warn("정리할 회의를 찾지 못했어요", ex);
            return;
        }
        for (T item : found) {
            try {
                clean.accept(item);
            } catch (RuntimeException ex) {
                log.warn("회의를 정리하지 못했어요 ({})", item, ex);
            }
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTeamMemberRemoved(TeamMemberRemoved e) {
        try {
            meetings.removeFromTeamMeetings(e.teamId(), e.userId());
        } catch (RuntimeException ex) {
            log.warn("팀에서 빠진 사람을 회의에서 내보내지 못했어요 (team {}, user {})", e.teamId(), e.userId(), ex);
        }
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent e) {
        if (e.getSessionId() != null) {
            screens.remove(e.getSessionId());
        }
        Principal user = e.getUser();
        if (user == null) {
            return;
        }
        Instant disconnectedAt = Instant.now();
        // 새로 끊기면 앞의 예약을 버리고, 이번에 끊긴 때부터 다시 기다려요
        pending.compute(user.getName(), (name, before) -> {
            if (before != null) {
                before.cancel(false);
            }
            AtomicReference<ScheduledFuture<?>> self = new AtomicReference<>();
            try {
                self.set(later.schedule(() -> {
                    try {
                        removeIfStillGone(name, disconnectedAt);
                    } finally {
                        pending.remove(name, self.get());
                    }
                }, GRACE_SECONDS, TimeUnit.SECONDS));
            } catch (RejectedExecutionException ignored) {
                // 서버를 끄는 중
            }
            return self.get();
        });
    }

    void removeIfStillGone(String userName, Instant disconnectedAt) {
        try {
            long userId = Long.parseLong(userName);
            if (!auth.hasSession(userId)) {
                meetings.removeFromActiveMeetings(userId, disconnectedAt);
            }
        } catch (RuntimeException ex) {
            log.warn("끊긴 사람을 회의에서 내보내지 못했어요 (user {})", userName, ex);
        }
    }

    @PreDestroy
    void shutdown() {
        later.shutdownNow();
        refresher.shutdownNow();
        sweeper.shutdownNow();
    }
}

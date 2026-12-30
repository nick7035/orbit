package com.orbit.presence;

import java.security.Principal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.LiveSessions;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.common.realtime.ServerNotice;

import jakarta.annotation.PreDestroy;

/**
 * 누가 접속해 있는지 (온라인 · 자리 비움 · 오프라인). DB 에는 아무것도 저장하지 않아요.
 *
 * <ul>
 *   <li>이 서버에 붙은 웹소켓 연결(탭)마다 "자리 비움" 여부를 기억해요. 화면이 /app/presence 로 알려 줘요</li>
 *   <li>팀원마다 다른 서버에 붙을 수 있어서, 서버끼리 "내게 붙은 사람" 목록을 pg_notify 로 주고받아요
 *       ({@link RealtimeRelay#toServers}). 바뀔 때 바로, 그리고 {@value #SHARE_SECONDS}초마다 보내요.
 *       {@value #REMOTE_TTL_SECONDS}초 동안 소식이 없는 서버는 꺼진 것으로 봐요</li>
 *   <li>한 사람의 상태 = 모든 연결 중 가장 활발한 것 (하나라도 온라인이면 온라인)</li>
 *   <li>상태가 바뀌면 그 사람이 속한 팀의 /topic/teams/{teamId}/presence 로 {userId, status} 를 보내요.
 *       각 서버가 같은 목록을 갖고 있어서, 자기에게 붙은 화면에만 보내요 (relay 로 보내면 겹쳐요)</li>
 *   <li>연결이 끊겨도 {@value #GRACE_SECONDS}초는 기다려요. 새로고침 때 오프라인으로 깜빡이지 않게요</li>
 * </ul>
 */
@Component
public class PresenceService {

    private static final Logger log = LoggerFactory.getLogger(PresenceService.class);

    public static final String ONLINE = "online";
    public static final String AWAY = "away";
    public static final String OFFLINE = "offline";

    static final long GRACE_SECONDS = 5;
    static final long SHARE_SECONDS = 20;
    static final long REMOTE_TTL_SECONDS = 50;
    static final String NOTICE_STATE = "presence";
    static final String NOTICE_HELLO = "presence-hello";

    private record Conn(long userId, boolean away) {
    }

    private record Remote(Map<Long, String> users, long receivedAt) {
    }

    private final String serverId = UUID.randomUUID().toString();
    /** 이 서버의 연결: 세션 id → 누구, 자리 비움인지 */
    private final Map<String, Conn> local = new ConcurrentHashMap<>();
    /** 다른 서버들이 알려 준 목록 */
    private final Map<String, Remote> remote = new ConcurrentHashMap<>();
    /** 마지막으로 화면에 알린 상태 (오프라인은 없음) */
    private final Map<Long, String> announced = new HashMap<>();
    /** 다른 서버에 마지막으로 보낸 내 목록. timer 스레드에서만 써요 */
    private Map<Long, String> lastShared = Map.of();
    private final LiveSessions live;

    private final TeamLookup teams;
    private final JdbcTemplate jdbc;
    private final RealtimeRelay relay;
    private final SimpMessagingTemplate ws;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("presence").daemon().factory());

    public PresenceService(TeamLookup teams, JdbcTemplate jdbc, RealtimeRelay relay, SimpMessagingTemplate ws,
                           LiveSessions live) {
        this.live = live;
        this.teams = teams;
        this.jdbc = jdbc;
        this.relay = relay;
        this.ws = ws;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        timer.scheduleWithFixedDelay(this::tick, SHARE_SECONDS, SHARE_SECONDS, TimeUnit.SECONDS);
        // 이미 켜져 있는 서버들에게 목록을 바로 보내 달라고 해요
        later(() -> relay.toServers(NOTICE_HELLO, Map.of("server", serverId)), 0);
    }

    // ── 이 서버의 연결 ──

    @EventListener
    public void onConnected(SessionConnectedEvent e) {
        Principal user = e.getUser();
        String sessionId = StompHeaderAccessor.wrap(e.getMessage()).getSessionId();
        if (user == null || sessionId == null) {
            return;
        }
        long userId;
        try {
            userId = Long.parseLong(user.getName());
        } catch (NumberFormatException ex) {
            return;
        }
        local.put(sessionId, new Conn(userId, false));
        // 끊김이 먼저 지나갔으면 남기지 않아요 (넣은 뒤에 봐야 놓치지 않아요)
        if (!live.isOpen(sessionId)) {
            local.remove(sessionId);
            return;
        }
        later(() -> changed(Set.of(userId), true), 0);
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent e) {
        String sessionId = e.getSessionId();
        if (sessionId == null || !local.containsKey(sessionId)) {
            return;
        }
        // 잠깐 기다렸다 지워요. 그사이 새 연결이 붙으면 상태가 그대로라 아무것도 안 보내요
        later(() -> {
            Conn gone = local.remove(sessionId);
            if (gone != null) {
                changed(Set.of(gone.userId()), true);
            }
        }, GRACE_SECONDS);
    }

    /** 화면이 알려 준 자리 비움 여부 (탭을 안 보거나 오래 움직임이 없을 때) */
    public void setAway(String sessionId, long userId, boolean away) {
        if (sessionId == null) {
            return;
        }
        boolean[] changed = {false};
        // 있는 것만 한 번에 바꿔요. 그 사이 지운 연결을 되살리지 않게요
        local.computeIfPresent(sessionId, (id, before) -> {
            if (before.userId() != userId || before.away() == away) {
                return before;
            }
            changed[0] = true;
            return new Conn(userId, away);
        });
        if (changed[0]) {
            later(() -> changed(Set.of(userId), true), 0);
        }
    }

    // ── 서버끼리 ──

    @EventListener
    public void onServerNotice(ServerNotice notice) {
        Object from = notice.data().get("server");
        if (!(from instanceof String server) || serverId.equals(server)) {
            return; // 내가 보낸 것
        }
        if (NOTICE_HELLO.equals(notice.type())) {
            later(this::share, 0);
        } else if (NOTICE_STATE.equals(notice.type())) {
            Map<Long, String> users = new HashMap<>();
            if (notice.data().get("users") instanceof Map<?, ?> raw) {
                raw.forEach((k, v) -> {
                    try {
                        if (ONLINE.equals(v) || AWAY.equals(v)) {
                            users.put(Long.parseLong(String.valueOf(k)), (String) v);
                        }
                    } catch (NumberFormatException ignored) {
                        // 모르는 값은 버려요
                    }
                });
            }
            later(() -> {
                Remote before = remote.put(server, new Remote(users, System.currentTimeMillis()));
                Set<Long> touched = new HashSet<>(users.keySet());
                if (before != null) {
                    touched.addAll(before.users().keySet());
                }
                changed(touched, false);
            }, 0);
        }
    }

    private void tick() {
        try {
            long cutoff = System.currentTimeMillis() - TimeUnit.SECONDS.toMillis(REMOTE_TTL_SECONDS);
            Set<Long> touched = new HashSet<>();
            remote.entrySet().removeIf(e -> {
                if (e.getValue().receivedAt() < cutoff) {
                    touched.addAll(e.getValue().users().keySet());
                    return true;
                }
                return false;
            });
            if (!touched.isEmpty()) {
                changed(touched, false);
            }
            share();
        } catch (RuntimeException ex) {
            log.warn("접속 상태를 정리하지 못했어요", ex);
        }
    }

    /** 내게 붙은 사람 목록을 다른 서버에 알려요 */
    private void share() {
        Map<Long, String> mine = localStatuses();
        Map<String, Object> users = new HashMap<>();
        mine.forEach((id, status) -> users.put(Long.toString(id), status));
        relay.toServers(NOTICE_STATE, Map.of("server", serverId, "users", users));
        lastShared = mine; // 보내기에 성공한 뒤에
    }

    // ── 상태 계산 ──

    private Map<Long, String> localStatuses() {
        Map<Long, String> out = new HashMap<>();
        local.values().forEach(c -> out.merge(c.userId(), c.away() ? AWAY : ONLINE, PresenceService::better));
        return out;
    }

    private static String better(String a, String b) {
        return ONLINE.equals(a) || ONLINE.equals(b) ? ONLINE : AWAY;
    }

    /** 모든 서버를 합친 한 사람의 상태 */
    public String statusOf(long userId) {
        String s = OFFLINE;
        for (Conn c : local.values()) {
            if (c.userId() == userId) {
                s = merge(s, c.away() ? AWAY : ONLINE);
            }
        }
        for (Remote r : remote.values()) {
            String v = r.users().get(userId);
            if (v != null) {
                s = merge(s, v);
            }
        }
        return s;
    }

    private static String merge(String a, String b) {
        if (OFFLINE.equals(a)) {
            return b;
        }
        return better(a, b);
    }

    /** 팀원 중 접속한 사람만: userId → online|away */
    public Map<Long, String> forTeam(long teamId, long viewerId) {
        teams.requireMember(teamId, viewerId);
        Map<Long, String> out = new HashMap<>();
        for (TeamLookup.UserBrief m : teams.members(teamId)) {
            String s = statusOf(m.id());
            if (!OFFLINE.equals(s)) {
                out.put(m.id(), s);
            }
        }
        return out;
    }

    /** 바뀐 사람들의 상태를 다시 계산해서, 달라졌으면 그 사람의 팀들에 알려요. timer 스레드에서만 불러요 */
    private void changed(Set<Long> userIds, boolean shareWithServers) {
        boolean any = false;
        for (long userId : userIds) {
            String now = statusOf(userId);
            String before = announced.getOrDefault(userId, OFFLINE);
            if (now.equals(before)) {
                continue;
            }
            any = true;
            if (OFFLINE.equals(now)) {
                announced.remove(userId);
            } else {
                announced.put(userId, now);
            }
            Map<String, Object> event = Map.of("type", "PRESENCE", "userId", userId, "status", now);
            for (long teamId : teamIdsOf(userId)) {
                ws.convertAndSend("/topic/teams/" + teamId + "/presence", (Object) event);
            }
        }
        // 합친 상태가 그대로여도 내 목록이 달라졌으면 알려요. 안 그러면 다른 서버는 다음 주기까지 예전 목록을 믿어요
        if (shareWithServers && (any || !localStatuses().equals(lastShared))) {
            share();
        }
    }

    private List<Long> teamIdsOf(long userId) {
        return jdbc.queryForList("select team_id from team_members where user_id = ?", Long.class, userId);
    }

    /** 상태 바꾸기는 모두 한 스레드에서 차례로 해요 (announced 를 잠그지 않아도 돼요) */
    private void later(Runnable task, long delaySeconds) {
        try {
            timer.schedule(() -> {
                try {
                    task.run();
                } catch (RuntimeException ex) {
                    log.warn("접속 상태를 알리지 못했어요", ex);
                }
            }, delaySeconds, TimeUnit.SECONDS);
        } catch (RejectedExecutionException ignored) {
            // 서버를 끄는 중
        }
    }

    @PreDestroy
    void shutdown() {
        timer.shutdownNow();
    }
}

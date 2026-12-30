package com.orbit.push;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.orbit.notification.Notice;
import com.orbit.notification.NotificationDtos.NotificationDto;
import com.orbit.notification.NotificationType;
import com.orbit.push.PushSubscriptionRepository.*;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PushService {
    private static final Logger log = LoggerFactory.getLogger(PushService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int LIMIT = 10_000;
    // 급한 @부름과 1:1만 빨리 보내되, 기다리는 사이 읽었으면 보내지 않아요.
    private static final int MENTION_AND_DM_DELAY_SECONDS = 3;
    private static final int DEFAULT_DELAY_SECONDS = 10;
    private final PushSubscriptionRepository repo;
    private final PushSender sender;
    private final Clock clock;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService http = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<Group, Batch> waiting = new LinkedHashMap<>();
    private int pending;
    private final Map<Group, Work> urgent = new LinkedHashMap<>();
    private final Map<Group, Work> normal = new LinkedHashMap<>();
    private final Map<Group, Work> active = new HashMap<>();

    public PushService(PushSubscriptionRepository repo, PushSender sender, Clock clock) {
        this.repo = repo;
        this.sender = sender;
        this.clock = clock;
    }

    @PostConstruct
    void start() {
        if (sender.key() != null) worker.scheduleAtFixedRate(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
        http.shutdownNow();
    }

    record Group(long uid, String tag, Long device) {}
    record Item(long uid, Long team, Long actor, Long nid, Long room, String roomName, Long msg, Long thread,
                NotificationType type, String text) {
        long number() {
            return msg == null ? nid : msg;
        }

        Group group(Long device) {
            return new Group(uid, tag(), device);
        }

        boolean high() {
            return thread != null || type == NotificationType.MENTION || type == NotificationType.MEETING;
        }

        boolean upload() {
            return type == NotificationType.FILE && "파일을 올렸어요".equals(text);
        }

        String tag() {
            if (thread != null) return "dm-" + thread;
            if (room != null) return "chat-" + room;
            if (upload()) return "file-" + team;
            return "n-" + nid;
        }

        String phrase() {
            if (text != null && !text.isBlank()) return text;
            return switch (type) {
                case MENTION -> "회원님을 불렀어요";
                case TASK -> "할 일 알림이 있어요";
                case DEADLINE -> "마감 알림이 있어요";
                case FILE -> "파일 알림이 있어요";
                case MEETING -> "회의 알림이 있어요";
                case TEAM -> "팀 알림이 있어요";
                case COMMIT -> "커밋 알림이 있어요";
                case VOTE -> "투표 알림이 있어요";
                case MARKET, MARKET_REQUEST, MARKET_QUOTE, MARKET_DEVLOG -> "외주 알림이 있어요";
            };
        }

        Payload payload(Delivery d) {
            if (type != null && type.area() == NotificationType.Area.MARKET) {
                return new Payload("Orbit", "외주 알림이 있어요", tag(), false, nid, null, null, null, null);
            }
            String title = actor == null || d.actor() == null ? "Orbit" : d.actor();
            String teamName = d.team() == null ? "" : d.team() + " · ";
            String body;
            if (thread != null) body = "1:1 메시지 · " + d.team();
            else if (room != null) body = "# " + (d.meeting() ? "회의 대화" : roomName) + " · " + teamName + phrase();
            else body = teamName + phrase();
            // u 는 받는 사람. 계정을 바꾼 휴대폰에서 앞사람의 1:1 을 열지 않게 1:1 에만 넣어요.
            return new Payload(title, body, tag(), upload(), nid, team, thread == null ? null : actor, room,
                    thread == null ? null : uid);
        }
    }

    record Payload(String title, String body, String tag, boolean upload, Long n, Long t, Long dm, Long room, Long u) {}
    record Batch(long due, List<Item> items, Long device) {
        boolean newerThan(Item item) {
            return items.stream().anyMatch(i -> i.number() > item.number());
        }
    }
    record Work(Item item, Delivery delivery, boolean retry) {}
    record Check(int idx, long uid, Long team, Long actor, Long nid, Long room, Long msg, Long thread,
                 boolean applicant, boolean rejected, Long device) {}

    public void notices(Notice n, Map<Long, NotificationDto> saved) {
        if (sender.key() == null) return;
        int delay = n.type() == NotificationType.MENTION ? MENTION_AND_DM_DELAY_SECONDS : DEFAULT_DELAY_SECONDS;
        saved.forEach((uid, dto) -> {
            if (!dto.silent()) enqueue(new Item(uid, n.teamId(), n.hidden() || n.type().area() == NotificationType.Area.MARKET
                    ? null : n.actorId(), dto.id(), n.roomId(), n.roomName(), n.messageId(), null,
                    n.type(), n.pushText()), null, delay);
        });
    }

    public void direct(long uid, long team, long actor, long thread, long msg) {
        if (sender.key() != null && uid != actor) {
            enqueue(new Item(uid, team, actor, null, null, null, msg, thread, null, null), null, MENTION_AND_DM_DELAY_SECONDS);
        }
    }

    private synchronized void enqueue(Item item, Device device, long seconds) {
        Group key = item.group(device == null ? null : device.id());
        Batch batch = waiting.get(key);
        if (device != null && newerWaiting(item)) return;
        // 1:1은 마지막 번호만, 재시도는 기기마다 최신 한 건만 남겨요.
        if (batch != null && (item.thread() != null || device != null)) {
            if (item.number() <= batch.items().getFirst().number()) return;
            if (device == null) {
                batch.items().set(0, item);
                return;
            }
            waiting.remove(key);
            pending--;
        }
        if (pending >= LIMIT) {
            log.warn("푸시 대기 한도를 넘었어요");
            return;
        }
        waiting.computeIfAbsent(key, k -> new Batch(clock.millis() + seconds * 1000, new ArrayList<>(), k.device()))
                .items().add(item);
        pending++;
    }

    private synchronized boolean newerWaiting(Item item) {
        Batch fresh = waiting.get(item.group(null));
        return fresh != null && fresh.newerThan(item);
    }

    private synchronized List<Batch> due(boolean highOnly) {
        long now = clock.millis();
        List<Batch> result = new ArrayList<>();
        for (boolean high : new boolean[]{true, false}) {
            if (!high && highOnly) break;
            var it = waiting.values().iterator();
            while (it.hasNext() && result.size() < 64) {
                Batch b = it.next();
                Item item = b.items().getFirst();
                if (b.due() > now || item.high() != high) continue;
                it.remove();
                pending -= b.items().size();
                if (b.device() == null || !newerWaiting(item)) result.add(b);
            }
        }
        return result;
    }

    // 보통 알림이 밀려도 급한 알림은 빈 자리에 먼저 넣어요.
    void tick() {
        if (active.size() >= 16 || worker.isShutdown()) return;
        try {
            // 기기가 없는 묶음은 전송 완료 콜백이 없어서 여기서 다음 묶음까지 확인해요.
            while (urgent.size() < 16 && !worker.isShutdown()) {
                List<Batch> batches = due(urgent.size() + normal.size() >= 16);
                if (batches.isEmpty() || !repo.ready()) break;
                fill(batches);
                if (urgent.size() + normal.size() >= 16) break;
            }
        } catch (RuntimeException e) {
            log.warn("푸시 대기 목록을 처리하지 못했어요");
        }
        dispatch();
    }

    private void fill(List<Batch> batches) {
        List<Item> items = new ArrayList<>();
        List<Check> checks = new ArrayList<>();
        for (Batch b : batches) {
            for (Item i : b.items()) {
                checks.add(new Check(items.size(), i.uid(), i.team(), i.actor(), i.nid(), i.room(), i.msg(),
                        i.thread(), "가입을 신청했어요".equals(i.text()), "가입 신청이 거절됐어요".equals(i.text()),
                        b.device()));
                items.add(i);
            }
        }
        for (Delivery d : repo.eligible(JSON.writeValueAsString(checks), sender.key())) {
            Item i = items.get(d.idx());
            Group key = i.group(d.device().id());
            Work running = active.get(key);
            if (running != null && running.item().number() >= i.number()) continue;
            synchronized (this) {
                Batch retry = waiting.get(key);
                if (retry != null && retry.newerThan(i)) continue;
                if (waiting.remove(key) != null) pending--;
            }
            Work work = new Work(i, d, checks.get(d.idx()).device() != null);
            (i.high() ? urgent : normal).merge(key, work,
                    (old, next) -> old.item().number() >= next.item().number() ? old : next);
        }
    }

    private void dispatch() {
        for (var queue : List.of(urgent, normal)) {
            var it = queue.entrySet().iterator();
            while (active.size() < 16 && it.hasNext()) {
                var entry = it.next();
                if (active.containsKey(entry.getKey())) continue;
                Work work = entry.getValue();
                Group key = entry.getKey();
                it.remove();
                if (work.retry() && newerWaiting(work.item())) continue;
                active.put(key, work);
                send(work);
            }
        }
    }

    private void send(Work w) {
        Item i = w.item();
        Device d = w.delivery().device();
        byte[] body = JSON.writeValueAsBytes(i.payload(w.delivery()));
        http.execute(() -> {
            var reply = sender.send(d, body, i.tag(), i.high(), i.type() == NotificationType.MEETING);
            try {
                worker.execute(() -> complete(w, reply));
            } catch (RejectedExecutionException stopped) {
                // 서버가 꺼지는 중이면 결과를 기다리지 않아요.
            }
        });
    }

    private void complete(Work work, PushSender.Reply reply) {
        Device device = work.delivery().device();
        Group key = work.item().group(device.id());
        active.remove(key);
        try {
            if (reply.retry() && !work.retry()) {
                if (!urgent.containsKey(key) && !normal.containsKey(key)) {
                    enqueue(work.item(), device, reply.delay());
                }
            } else if (Set.of(200, 201, 404, 410).contains(reply.status())) {
                repo.finish(device, reply.status());
            } else {
                log.warn("푸시 구독 {} 응답 {}", device.id(), reply.status());
            }
        } catch (RuntimeException e) {
            log.warn("푸시 구독 {} 처리 실패", device.id());
        }
        tick();
    }
}

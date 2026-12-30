package com.orbit.common.realtime;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.AfterCommit;

import jakarta.annotation.PreDestroy;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실시간(웹소켓) 보내기는 모두 여기를 거쳐요.
 *
 * <h2>왜 필요한가</h2>
 * 개발할 때는 팀원마다 자기 PC 에서 서버를 켜고 같은 공용 DB 에 붙어요. 웹소켓 연결은 서버마다 따로라서,
 * A 가 서버 1 로 멘션을 보내면 서버 1 에 붙은 사람에게만 바로 가고, 서버 2 에 붙은 B 는 새로고침해야 보였어요.
 *
 * <h2>어떻게 하나</h2>
 * <ol>
 *   <li>내 서버에 붙은 사람에게는 바로 보내요 (DB 저장이 끝난 뒤)</li>
 *   <li>같은 내용을 PostgreSQL {@code pg_notify} 로 DB 에 알려요. 저장(commit)이 끝난 뒤 따로 보내서, 알리기가 실패해도 저장은 그대로예요</li>
 *   <li>같은 DB 를 쓰는 다른 서버들의 {@link RealtimeListener} 가 받아서 자기에게 붙은 사람에게 보내요</li>
 * </ol>
 * pg_notify 한 번에 실을 수 있는 크기는 8000 바이트라, 그보다 큰 것(회의 연결 정보, 긴 채팅 메시지)은 gzip+base64 로
 * 줄여 {@code {"z": "..."}} 모양으로 보내요. 줄여도 크면 보내지 않아요. 그 경우에도 화면이 다시 연결되거나 방을 다시 열면 보여요.
 */
@Component
public class RealtimeRelay {

    static final String CHANNEL = "orbit_realtime";
    /** pg_notify 최대 8000 바이트. 조금 여유를 둬요 */
    static final int MAX_BYTES = 7900;
    private static final int MAX_WAITING = 10_000;

    private static final Logger log = LoggerFactory.getLogger(RealtimeRelay.class);

    /** 이 서버를 구분하는 값. 내가 보낸 것은 RealtimeListener 가 다시 보내지 않아요 */
    final String instanceId = UUID.randomUUID().toString();

    private final SimpMessagingTemplate ws;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;
    private final boolean enabled;
    /** 다른 서버에 알리는 일은 한 줄로 서서 차례대로 해요 (보낸 순서가 바뀌지 않게) */
    private final Executor sender;

    @Autowired
    public RealtimeRelay(SimpMessagingTemplate ws, JdbcTemplate jdbc, JsonMapper json, ApplicationEventPublisher events,
                         @Value("${orbit.realtime.relay:true}") boolean enabled) {
        this(ws, jdbc, json, events, enabled, oneByOne());
    }

    RealtimeRelay(SimpMessagingTemplate ws, JdbcTemplate jdbc, JsonMapper json, ApplicationEventPublisher events,
                  boolean enabled, Executor sender) {
        this.sender = sender;
        this.ws = ws;
        this.jdbc = jdbc;
        this.json = json;
        this.events = events;
        this.enabled = enabled;
    }

    private static Executor oneByOne() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(MAX_WAITING),
                Thread.ofPlatform().name("realtime-relay").daemon(true).factory(),
                (task, pool) -> log.warn("실시간 전달이 밀려서 다른 서버로 보내지 못했어요"));
    }

    /** 서버를 끌 때 줄에 남은 것은 3초까지만 기다려요 */
    @PreDestroy
    void stop() throws InterruptedException {
        if (sender instanceof ThreadPoolExecutor pool) {
            pool.shutdown();
            pool.awaitTermination(3, TimeUnit.SECONDS);
        }
    }

    /** 여러 사람이 구독하는 주소로 (예: /topic/rooms/3) */
    public void toTopic(String destination, Object payload) {
        AfterCommit.run(() -> ws.convertAndSend(destination, payload));
        Map<String, Object> msg = envelope("topic", destination);
        msg.put("p", payload);
        publish(msg);
    }

    /** 한 사람에게 (예: /queue/notifications → 화면은 /user/queue/notifications 를 구독) */
    public void toUser(long userId, String destination, Object payload) {
        AfterCommit.run(() -> ws.convertAndSendToUser(Long.toString(userId), destination, payload));
        Map<String, Object> msg = envelope("user", destination);
        msg.put("u", userId);
        msg.put("p", payload);
        publish(msg);
    }

    /**
     * 모든 서버에 알리기 (화면에는 안 보내요). 이 서버는 commit 뒤에, 다른 서버는 그 뒤 pg_notify 로 받아
     * {@link ServerNotice} 이벤트가 돼요. 트랜잭션 안에서 불러도 돼요 (commit 전에 부르세요)
     */
    public void toServers(String type, Map<String, Object> data) {
        AfterCommit.run(() -> events.publishEvent(new ServerNotice(type, data)));
        Map<String, Object> msg = envelope("sys", type);
        msg.put("p", data);
        publish(msg);
    }

    static String compress(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    static String decompress(String base64) {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(base64)))) {
            return new String(gzip.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Map<String, Object> envelope(String kind, String destination) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("o", instanceId);
        msg.put("k", kind);
        msg.put("d", destination);
        return msg;
    }

    /**
     * 다른 서버에 알리기. 트랜잭션 안이면 commit 된 뒤에 보내고, 되돌려지면 보내지 않아요.
     * 저장과 다른 연결로 따로 보내서, 실패해도 원래 작업(메시지 저장 등)은 그대로예요. 놓친 것은 화면을 다시 열면 보여요.
     */
    private void publish(Map<String, Object> msg) {
        if (!enabled) {
            return;
        }
        String text;
        try {
            text = json.writeValueAsString(msg);
            if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
                text = json.writeValueAsString(Map.of("z", compress(text)));
            }
        } catch (RuntimeException e) {
            log.warn("실시간 전달 내용을 만들지 못했어요: {}", e.getMessage());
            return;
        }
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            log.debug("실시간 전달 내용이 커서 다른 서버로는 보내지 않아요: {}", msg.get("d"));
            return;
        }
        String ready = text;
        AfterCommit.run(() -> sender.execute(() -> send(ready)));
    }

    private void send(String text) {
        try {
            jdbc.query("select pg_notify(?, ?)", (RowCallbackHandler) rs -> { }, CHANNEL, text);
        } catch (RuntimeException e) {
            log.warn("다른 서버에 실시간 내용을 보내지 못했어요: {}", e.getMessage());
        }
    }
}

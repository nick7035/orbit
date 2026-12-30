package com.orbit.common.realtime;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.Properties;

import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 다른 서버가 {@link RealtimeRelay} 로 알린 것을 받아, 이 서버에 붙은 사람에게 웹소켓으로 보내요.
 *
 * <p>DB 연결 하나를 따로 열어 {@code LISTEN orbit_realtime} 하고 기다려요. 연결이 끊기면 3초 뒤 다시 붙어요.
 * {@code orbit.realtime.relay=false}(.env 의 REALTIME_RELAY=false)면 켜지 않아요.
 */
@Component
public class RealtimeListener implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RealtimeListener.class);
    private static final int WAIT_MS = 5_000;
    private static final long PING_EVERY_MS = 30_000;
    private static final long RETRY_MS = 3_000;
    /** 응답이 이만큼 없으면 끊긴 것으로 봐요 (WAIT_MS 보다 넉넉히) */
    private static final int SOCKET_TIMEOUT_SECONDS = 60;

    private final RealtimeRelay relay;
    private final SimpMessagingTemplate ws;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;
    private final String url;
    private final String username;
    private final String password;
    private final boolean enabled;

    private volatile boolean running;
    private volatile Connection connection;
    private Thread thread;

    public RealtimeListener(RealtimeRelay relay, SimpMessagingTemplate ws, JsonMapper json, ApplicationEventPublisher events,
                            @Value("${spring.datasource.url}") String url,
                            @Value("${spring.datasource.username}") String username,
                            @Value("${spring.datasource.password}") String password,
                            @Value("${orbit.realtime.relay:true}") boolean enabled) {
        this.relay = relay;
        this.ws = ws;
        this.json = json;
        this.events = events;
        this.url = url;
        this.username = username;
        this.password = password;
        this.enabled = enabled;
    }

    @Override
    public void start() {
        if (!enabled || !url.startsWith("jdbc:postgresql:")) {
            return;
        }
        running = true;
        thread = Thread.ofPlatform().name("realtime-listener").daemon().start(this::loop);
    }

    @Override
    public void stop() {
        running = false;
        closeQuietly();
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void loop() {
        while (running) {
            try (Connection c = DriverManager.getConnection(url, connectionProperties())) {
                connection = c;
                try (Statement st = c.createStatement()) {
                    st.execute("LISTEN " + RealtimeRelay.CHANNEL);
                }
                log.info("다른 서버의 실시간 알림을 기다려요 (LISTEN {})", RealtimeRelay.CHANNEL);
                PGConnection pg = c.unwrap(PGConnection.class);
                long lastPing = System.currentTimeMillis();
                while (running) {
                    PGNotification[] list = pg.getNotifications(WAIT_MS);
                    if (list != null) {
                        for (PGNotification n : list) {
                            deliver(n.getParameter());
                        }
                    }
                    // 조용히 끊긴 연결을 알아채려고 가끔 한 번씩 물어봐요
                    if (System.currentTimeMillis() - lastPing > PING_EVERY_MS) {
                        try (Statement st = c.createStatement()) {
                            st.execute("select 1");
                        }
                        lastPing = System.currentTimeMillis();
                    }
                }
            } catch (SQLException | RuntimeException e) { // 어떤 오류든 스레드가 죽지 않고 다시 붙어요
                if (running) {
                    log.warn("실시간 알림 연결이 끊겼어요. {}초 뒤 다시 붙어요: {}", RETRY_MS / 1000, e.getMessage());
                    sleepQuietly();
                }
            } finally {
                connection = null;
            }
        }
    }

    private Properties connectionProperties() {
        Properties props = new Properties();
        props.setProperty("user", username);
        props.setProperty("password", password);
        props.setProperty("tcpKeepAlive", "true");
        props.setProperty("socketTimeout", Integer.toString(SOCKET_TIMEOUT_SECONDS));
        return props;
    }

    /** 받은 것을 이 서버에 붙은 사람에게 보내요. 내가 보낸 것은 이미 보냈으니 건너뛰어요 */
    void deliver(String text) {
        try {
            JsonNode msg = json.readTree(text);
            if (msg.has("z")) {
                msg = json.readTree(RealtimeRelay.decompress(msg.path("z").asString()));
            }
            if (relay.instanceId.equals(msg.path("o").asString())) {
                return;
            }
            String destination = msg.path("d").asString();
            Object payload = json.treeToValue(msg.get("p"), Object.class);
            switch (msg.path("k").asString()) {
                case "topic" -> ws.convertAndSend(destination, payload);
                case "user" -> ws.convertAndSendToUser(Long.toString(msg.path("u").asLong()), destination, payload);
                case "sys" -> events.publishEvent(new ServerNotice(destination, asMap(payload)));
                default -> log.debug("모르는 실시간 알림 종류: {}", text);
            }
        } catch (RuntimeException e) {
            log.warn("다른 서버의 실시간 알림을 보내지 못했어요: {}", e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object payload) {
        return payload instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private void closeQuietly() {
        Connection c = connection;
        if (c != null) {
            try {
                c.close();
            } catch (SQLException ignored) {
                // 끄는 중이라 무시해요
            }
        }
    }

    private void sleepQuietly() {
        try {
            Thread.sleep(RETRY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

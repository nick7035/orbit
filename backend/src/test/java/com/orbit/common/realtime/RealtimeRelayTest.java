package com.orbit.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import tools.jackson.databind.json.JsonMapper;

/** 서버끼리 실시간 전달 규칙 (DB 없이 돌아가요) */
class RealtimeRelayTest {

    JsonMapper json = JsonMapper.builder().build();
    SimpMessagingTemplate ws;
    JdbcTemplate jdbc;
    RealtimeRelay relay;
    RealtimeListener listener;
    ApplicationEventPublisher events;

    @BeforeEach
    void setUp() {
        ws = mock(SimpMessagingTemplate.class);
        jdbc = mock(JdbcTemplate.class);
        events = mock(ApplicationEventPublisher.class);
        relay = new RealtimeRelay(ws, jdbc, json, events, true, Runnable::run);
        listener = new RealtimeListener(relay, ws, json, events, "jdbc:postgresql://x/orbit", "u", "p", true);
    }

    @Test
    void 내_서버에_바로_보내고_다른_서버에도_알린다() {
        relay.toUser(12, "/queue/notifications", Map.of("title", "불렀어요"));

        verify(ws).convertAndSendToUser("12", "/queue/notifications", Map.of("title", "불렀어요"));
        ArgumentCaptor<Object> text = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).query(eq("select pg_notify(?, ?)"), any(RowCallbackHandler.class), eq(RealtimeRelay.CHANNEL),
                text.capture());
        assertThat((String) text.getValue()).contains("\"u\":12").contains("불렀어요");
    }

    @Test
    void 줄여도_너무_크면_다른_서버로는_보내지_않는다() {
        byte[] noise = new byte[20_000]; // 무작위라 압축해도 줄지 않아요
        new java.util.Random(1).nextBytes(noise);
        relay.toTopic("/topic/rooms/1", Map.of("content", java.util.Base64.getEncoder().encodeToString(noise)));

        verify(ws).convertAndSend(eq("/topic/rooms/1"), any(Object.class));
        verify(jdbc, never()).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
    }

    @Test
    void 큰_내용은_줄여_보내고_받는_서버가_풀어요() {
        Map<String, Object> payload = Map.of("sdp", "a=candidate 한글\r\n".repeat(600));
        relay.toUser(12, "/queue/meetings", payload);

        ArgumentCaptor<Object> text = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).query(eq("select pg_notify(?, ?)"), any(RowCallbackHandler.class), eq(RealtimeRelay.CHANNEL),
                text.capture());
        String sent = (String) text.getValue();
        assertThat(sent).startsWith("{\"z\":");
        assertThat(sent.length()).isLessThan(RealtimeRelay.MAX_BYTES);

        // 다른 서버가 받은 것처럼
        SimpMessagingTemplate otherWs = mock(SimpMessagingTemplate.class);
        new RealtimeListener(new RealtimeRelay(otherWs, jdbc, json, events, true), otherWs, json, events,
                "jdbc:postgresql://x/orbit", "u", "p", true).deliver(sent);
        verify(otherWs).convertAndSendToUser("12", "/queue/meetings", payload);
    }

    @Test
    void 다른_서버가_보낸_것은_내_서버에_붙은_사람에게_보낸다() {
        listener.deliver("""
                {"o":"other","k":"user","d":"/queue/notifications","u":12,"p":{"title":"불렀어요"}}""");
        listener.deliver("""
                {"o":"other","k":"topic","d":"/topic/rooms/3","p":{"event":"MESSAGE_CREATED"}}""");

        verify(ws).convertAndSendToUser("12", "/queue/notifications", Map.of("title", "불렀어요"));
        verify(ws).convertAndSend("/topic/rooms/3", (Object) Map.of("event", "MESSAGE_CREATED"));
    }

    @Test
    void 서버끼리_알림은_이_서버와_다른_서버에서_이벤트가_된다() {
        relay.toServers("member-removed", Map.of("userId", 7));
        verify(events).publishEvent(new ServerNotice("member-removed", Map.of("userId", 7)));

        ArgumentCaptor<Object> text = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).query(eq("select pg_notify(?, ?)"), any(RowCallbackHandler.class), eq(RealtimeRelay.CHANNEL),
                text.capture());
        ApplicationEventPublisher other = mock(ApplicationEventPublisher.class);
        new RealtimeListener(new RealtimeRelay(ws, jdbc, json, other, true), ws, json, other,
                "jdbc:postgresql://x/orbit", "u", "p", true).deliver((String) text.getValue());
        verify(other).publishEvent(new ServerNotice("member-removed", Map.of("userId", 7)));
        verify(ws, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void 내가_보낸_것은_다시_보내지_않는다() {
        listener.deliver("{\"o\":\"" + relay.instanceId + "\",\"k\":\"topic\",\"d\":\"/topic/rooms/3\",\"p\":{}}");

        verify(ws, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void 다른_서버에는_저장이_끝난_뒤에_알리고_실패해도_괜찮아요() {
        org.mockito.Mockito.doThrow(new IllegalStateException("DB 끊김")).when(jdbc)
                .query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            relay.toUser(12, "/queue/notifications", Map.of("title", "불렀어요"));
            verify(jdbc, never()).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));

            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                    .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            verify(jdbc).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }
}

package com.orbit.chat.ws;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.orbit.common.realtime.LiveSessions;
import com.orbit.phonepass.PhonePassService;

import jakarta.annotation.PreDestroy;

/**
 * 출입증이 끝났거나 비밀번호가 바뀐 웹소켓 연결을 끊어요. 끊지 않으면 화면은 연결된 줄 알고 아무것도 못 받아요.
 * 끊긴 화면은 다시 붙다가 "로그인이 필요해요"를 받고 로그인을 확인해요.
 * 등록이 풀린 휴대폰의 연결도 여기서 끊어요 (웹소켓은 붙은 뒤에는 입구를 다시 지나지 않아요).
 */
@Component
public class SessionExpiry {

    private static final Logger log = LoggerFactory.getLogger(SessionExpiry.class);
    static final long EVERY_SECONDS = 30;

    private final StompAuthInterceptor auth;
    private final LiveSessions live;
    private final PhonePassService phones;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("ws-expiry").daemon().factory());

    public SessionExpiry(StompAuthInterceptor auth, LiveSessions live, PhonePassService phones) {
        this.phones = phones;
        this.auth = auth;
        this.live = live;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        timer.scheduleWithFixedDelay(this::sweep, EVERY_SECONDS, EVERY_SECONDS, TimeUnit.SECONDS);
    }

    void sweep() {
        auth.connected().forEach((sessionId, principal) -> {
            try {
                if (!auth.stillValid(principal)) {
                    live.close(sessionId);
                }
            } catch (RuntimeException e) {
                // DB 오류처럼 확인을 못 한 것은 끊지 않아요
                log.warn("로그인을 확인하지 못했어요 (회원 {}): {}", principal.userId(), e.toString());
            }
        });
        sweepPhones();
    }

    private void sweepPhones() {
        Map<String, String> passes = live.passes();
        if (passes.isEmpty()) {
            return;
        }
        try {
            Set<String> alive = phones.live(Set.copyOf(passes.values()));
            passes.forEach((sessionId, hash) -> {
                if (!alive.contains(hash)) {
                    live.close(sessionId);
                }
            });
        } catch (RuntimeException e) {
            // DB 오류처럼 확인을 못 한 것은 끊지 않아요
            log.warn("휴대폰 등록을 확인하지 못했어요: {}", e.toString());
        }
    }

    @PreDestroy
    void shutdown() {
        timer.shutdownNow();
    }
}

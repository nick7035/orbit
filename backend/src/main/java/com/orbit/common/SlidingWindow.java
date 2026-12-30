package com.orbit.common;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * "이 시간 동안 몇 번까지" 세기 (AI 호출, 로그인 시도). 메모리에만 두어서 서버를 다시 켜면 처음부터예요.
 * 오래된 기록은 가끔 지워요.
 */
public class SlidingWindow {

    private static final Logger log = LoggerFactory.getLogger(SlidingWindow.class);

    private final long windowMillis;
    private final LongSupplier clock;
    /** 기억하는 키 개수 상한. 0 이하면 상한 없음 */
    private final int maxKeys;
    private boolean warnedFull;
    private final Map<String, Deque<Long>> calls = new HashMap<>();
    private long lastCleanup;

    public SlidingWindow(Duration window) {
        this(window, System::currentTimeMillis);
    }

    /** 키 개수 상한을 둔 세기. 상한이 차면 새 키는 세지 않고 통과시켜요 (메모리를 지키는 게 먼저) */
    public SlidingWindow(Duration window, int maxKeys) {
        this(window, System::currentTimeMillis, maxKeys);
    }

    public SlidingWindow(Duration window, LongSupplier clock) {
        this(window, clock, 0);
    }

    public SlidingWindow(Duration window, LongSupplier clock, int maxKeys) {
        this.windowMillis = window.toMillis();
        this.clock = clock;
        this.maxKeys = maxKeys;
        this.lastCleanup = clock.getAsLong();
    }

    /** 최근 시간 안의 횟수가 max 보다 적으면 한 번 세고 true. 이미 다 썼으면 세지 않고 false */
    public synchronized boolean tryAcquire(String key, int max) {
        long now = clock.getAsLong();
        if (now - lastCleanup > windowMillis) {
            calls.values().removeIf(q -> q.isEmpty() || now - q.peekLast() > windowMillis);
            lastCleanup = now;
        }
        Deque<Long> q = calls.get(key);
        if (q == null) {
            if (maxKeys > 0 && calls.size() >= maxKeys) {
                calls.values().removeIf(d -> d.isEmpty() || now - d.peekLast() > windowMillis);
                lastCleanup = now;
                if (calls.size() >= maxKeys) {
                    if (!warnedFull) {
                        warnedFull = true;
                        log.warn("요청 수 기록이 가득 찼어요({}개). 새 주소는 세지 않고 통과시켜요", maxKeys);
                    }
                    return true;
                }
            }
            q = new ArrayDeque<>();
            calls.put(key, q);
        }
        while (!q.isEmpty() && now - q.peekFirst() > windowMillis) {
            q.pollFirst();
        }
        if (q.size() >= max) {
            return false;
        }
        q.addLast(now);
        return true;
    }

    /** 세지 않고 확인만: 최근 시간 안의 횟수가 max 보다 적으면 true. 기록도 빈 항목도 만들지 않아요 */
    public synchronized boolean hasRoom(String key, int max) {
        Deque<Long> q = calls.get(key);
        if (q == null) {
            return max > 0;
        }
        long now = clock.getAsLong();
        long recent = q.stream().filter(at -> now - at <= windowMillis).count();
        return recent < max;
    }

    /** 방금 센 것 하나를 없던 일로 해요 (로그인에 성공해서 "실패"가 아니게 됐을 때) */
    public synchronized void undo(String key) {
        Deque<Long> q = calls.get(key);
        if (q != null) {
            q.pollLast();
        }
    }

    public synchronized void clear(String key) {
        calls.remove(key);
    }
}

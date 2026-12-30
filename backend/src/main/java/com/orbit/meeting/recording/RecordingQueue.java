package com.orbit.meeting.recording;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/** 음성 변환 스레드 하나. 오래 걸려서 자료 요약(FileAiQueue)과 따로 둬요. 대기 목록은 DB 에 있어요 */
@Component
public class RecordingQueue {

    private static final Logger log = LoggerFactory.getLogger(RecordingQueue.class);

    private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("meeting-stt").daemon().factory());
    /** 정리(sweep)는 따로 돌아요. 오래 걸리는 작업 뒤에 줄 서지 않게요 */
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("meeting-stt-sweep").daemon().factory());
    private final Set<Long> waiting = ConcurrentHashMap.newKeySet();

    /** 작업 스레드에 넣어요. 같은 id 가 이미 기다리고 있으면 넣지 않아요 */
    public void submit(long id, Runnable task) {
        if (!waiting.add(id)) {
            return;
        }
        execute(exec, () -> {
            waiting.remove(id); // 시작하면 표시를 지워요
            task.run();
        });
    }

    /** 정리 스레드에서 한 번 */
    public void soon(Runnable task) {
        execute(sweeper, task);
    }

    /** 정리 스레드에서 주기마다 */
    public void every(Duration initialDelay, Duration period, Runnable task) {
        sweeper.scheduleWithFixedDelay(() -> quietly(task), initialDelay.toMillis(), period.toMillis(),
                TimeUnit.MILLISECONDS);
    }

    private static void execute(ScheduledExecutorService target, Runnable task) {
        try {
            target.execute(() -> quietly(task));
        } catch (RejectedExecutionException ignored) {
            // 서버를 끄는 중. 다음에 켜면 이어서 해요
        }
    }

    private static void quietly(Runnable task) {
        try {
            task.run();
        } catch (Throwable e) {
            log.error("회의 음성 변환 중 오류", e);
        }
    }

    @PreDestroy
    void shutdown() {
        sweeper.shutdownNow();
        exec.shutdownNow();
    }
}

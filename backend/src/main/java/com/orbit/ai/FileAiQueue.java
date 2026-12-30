package com.orbit.ai;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/**
 * 자료 요약 대기열. 스레드 하나로 한 번에 한 파일씩 순서대로 처리해요 (기획서: "큐에서 순서대로").
 * 대기 목록 자체는 DB(files.ai_status = 'PENDING')에 있어서, 서버를 껐다 켜도 잃어버리지 않아요.
 * 여기는 "지금 이 서버에서 처리할 차례"만 담아요.
 */
@Component
public class FileAiQueue {

    private static final Logger log = LoggerFactory.getLogger(FileAiQueue.class);

    private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "file-ai");
        t.setDaemon(true);
        return t;
    });
    /** 줄 서 있는(아직 시작 안 한) 파일. 같은 파일이 두 번 줄 서지 않게 해요 */
    private final Set<Long> waiting = ConcurrentHashMap.newKeySet();

    public void submit(long fileId, LongConsumer job) {
        if (!waiting.add(fileId)) {
            return;
        }
        exec.execute(() -> {
            // 시작하면서 빼요. 처리 중에 새 버전이 올라오면 다시 줄 설 수 있게
            waiting.remove(fileId);
            try {
                job.accept(fileId);
            } catch (Throwable e) {
                // 예약 실행기는 잡지 않은 예외를 조용히 삼켜요. Error 까지 꼭 남겨요
                // (처리 중으로 남은 파일은 5분 뒤 resetStuck 이 다시 대기로 돌려요)
                log.error("자료 요약 처리 중 오류 (파일 {})", fileId, e);
            }
        });
    }

    /** 주기적으로 할 일 (서버가 꺼져서 남은 대기 파일 다시 줄 세우기) */
    public void every(Duration initialDelay, Duration period, Runnable task) {
        exec.scheduleWithFixedDelay(() -> {
            try {
                task.run();
            } catch (Throwable e) {
                // 여기서 예외가 밖으로 나가면 주기 실행이 멈춰요
                log.error("자료 요약 대기열 확인 중 오류", e);
            }
        }, initialDelay.toMillis(), period.toMillis(), TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void shutdown() {
        exec.shutdownNow();
    }
}

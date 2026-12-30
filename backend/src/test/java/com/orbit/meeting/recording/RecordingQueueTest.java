package com.orbit.meeting.recording;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 음성 변환 대기열의 스레드 */
class RecordingQueueTest {

    final RecordingQueue queue = new RecordingQueue();
    final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        release.countDown();
        queue.shutdown();
    }

    /** 변환 스레드를 release 까지 붙잡아요 */
    private void busy() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        queue.submit(1, () -> {
            started.countDown();
            await(release);
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void 오래_걸리는_변환_중에도_정리는_돌아요() throws InterruptedException {
        busy();
        CountDownLatch swept = new CountDownLatch(2);

        queue.every(Duration.ZERO, Duration.ofMillis(10), swept::countDown);
        assertThat(swept.await(5, TimeUnit.SECONDS)).isTrue();

        CountDownLatch once = new CountDownLatch(1);
        queue.soon(once::countDown);
        assertThat(once.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void 기다리는_조각은_다시_넣지_않고_시작한_뒤에는_넣을_수_있어요() throws InterruptedException {
        busy();
        AtomicInteger runs = new AtomicInteger();

        queue.submit(2, runs::incrementAndGet);
        queue.submit(2, runs::incrementAndGet);
        queue.submit(1, runs::incrementAndGet); // 1 은 이미 시작해서 다시 넣을 수 있어요
        release.countDown();

        CountDownLatch done = new CountDownLatch(1);
        queue.submit(3, done::countDown);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(runs).hasValue(2);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

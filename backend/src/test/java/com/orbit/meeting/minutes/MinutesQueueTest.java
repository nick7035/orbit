package com.orbit.meeting.minutes;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 회의록 대기열의 스레드 */
class MinutesQueueTest {

    final MinutesQueue queue = new MinutesQueue();
    final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        release.countDown();
        queue.shutdown();
    }

    @Test
    void 작성_중에도_정리는_돌고_기다리는_회의는_다시_넣지_않아요() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        queue.submit(1, () -> {
            started.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        CountDownLatch swept = new CountDownLatch(1);
        queue.every(Duration.ZERO, Duration.ofMinutes(1), swept::countDown);
        assertThat(swept.await(5, TimeUnit.SECONDS)).isTrue();

        AtomicInteger runs = new AtomicInteger();
        queue.submit(2, runs::incrementAndGet);
        queue.submit(2, runs::incrementAndGet);
        release.countDown();

        CountDownLatch done = new CountDownLatch(1);
        queue.submit(3, done::countDown);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(runs).hasValue(1);
    }
}

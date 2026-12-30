package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/** 표가 없으면 1분에 한 번만 다시 보고, 있으면 계속 기억해요 */
class TableCheckTest {

    Instant now = Instant.parse("2026-11-26T00:00:00Z");
    AtomicBoolean exists = new AtomicBoolean(false);
    AtomicInteger asked = new AtomicInteger();

    Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    TableCheck check = new TableCheck("t", "시험", () -> {
        asked.incrementAndGet();
        return exists.get();
    }, clock);

    @Test
    void 없으면_1분_뒤에_다시_보고_생기면_켜진다() {
        assertThat(check.ready()).isFalse();
        exists.set(true);
        assertThat(check.ready()).isFalse(); // 아직 1분 안 됨
        assertThat(asked).hasValue(1);

        now = now.plus(Duration.ofSeconds(61));
        assertThat(check.ready()).isTrue();
        assertThat(check.ready()).isTrue();
        assertThat(asked).hasValue(2);
    }

    @Test
    void 확인하다_오류가_나면_없는_것으로_본다() {
        var broken = new TableCheck("t", "시험", () -> {
            throw new IllegalStateException("DB 끊김");
        }, clock);

        assertThat(broken.ready()).isFalse();
    }

    @Test
    void 권한을_가르는_표는_확인하다_오류가_나면_던지고_바로_다시_확인한다() {
        var down = new AtomicBoolean(true);
        var check = new TableCheck("t", "시험", () -> {
            if (down.get()) {
                throw new IllegalStateException("DB 끊김");
            }
            return true;
        }, clock);

        assertThatThrownBy(check::readyOrThrow).isInstanceOf(IllegalStateException.class);
        down.set(false);
        assertThat(check.readyOrThrow()).isTrue(); // 1분을 기다리지 않아요
    }

    @Test
    void 확인하는_동안_들어온_요청도_표가_있으면_true를_받아요() throws Exception {
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var slow = new TableCheck("t", "시험", () -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return true;
        }, clock);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(slow::ready);
            started.await(); // 첫 확인이 멈춰 있는 중에
            var second = pool.submit(slow::ready);
            Thread.sleep(100);
            release.countDown();

            assertThat(first.get()).isTrue();
            assertThat(second.get()).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }
}

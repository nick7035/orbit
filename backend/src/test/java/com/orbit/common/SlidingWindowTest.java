package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class SlidingWindowTest {

    private final AtomicLong now = new AtomicLong(1_000);
    private final SlidingWindow window = new SlidingWindow(Duration.ofMinutes(10), now::get);

    @Test
    void 정한_횟수까지만_되고_시간이_지나면_다시_돼요() {
        for (int i = 0; i < 10; i++) {
            assertThat(window.tryAcquire("a", 10)).isTrue();
        }
        assertThat(window.tryAcquire("a", 10)).isFalse();
        assertThat(window.tryAcquire("b", 10)).isTrue();

        now.addAndGet(Duration.ofMinutes(10).toMillis() + 1);
        assertThat(window.tryAcquire("a", 10)).isTrue();
    }

    @Test
    void 지우면_처음부터_세요() {
        window.tryAcquire("a", 1);
        assertThat(window.tryAcquire("a", 1)).isFalse();
        window.clear("a");
        assertThat(window.tryAcquire("a", 1)).isTrue();
    }

    @Test
    void 확인만_하는_hasRoom_은_세지도_항목을_만들지도_않아요() {
        assertThat(window.hasRoom("a", 1)).isTrue();
        assertThat(window.hasRoom("a", 1)).isTrue(); // 확인만 해서 몇 번을 물어도 그대로예요
        assertThat(window.tryAcquire("a", 1)).isTrue();
        assertThat(window.hasRoom("a", 1)).isFalse();
        assertThat(window.hasRoom("a", 2)).isTrue();
        assertThat(window.hasRoom("b", 0)).isFalse();

        now.addAndGet(Duration.ofMinutes(10).toMillis() + 1);
        assertThat(window.hasRoom("a", 1)).isTrue();
    }

    @Test
    void 키_상한이_차면_오래된_기록을_정리하고_그래도_차면_세지_않고_통과() {
        SlidingWindow limited = new SlidingWindow(Duration.ofMinutes(1), now::get, 2);
        assertThat(limited.tryAcquire("a", 1)).isTrue();
        assertThat(limited.tryAcquire("b", 1)).isTrue();
        // 상한(2)이 찼고 정리할 오래된 기록도 없어요: 새 키는 세지 않고 통과, 기록도 안 남아요
        assertThat(limited.tryAcquire("c", 1)).isTrue();
        assertThat(limited.tryAcquire("c", 1)).isTrue();
        // 이미 있는 키는 그대로 세요
        assertThat(limited.tryAcquire("a", 1)).isFalse();

        // 시간이 지나 a · b 가 오래되면 정리하고 c 를 새로 세요
        now.addAndGet(Duration.ofMinutes(1).toMillis() + 1);
        assertThat(limited.tryAcquire("c", 1)).isTrue();
        assertThat(limited.tryAcquire("c", 1)).isFalse();
    }

    @Test
    void 상한을_안_주면_키가_얼마든_세요() {
        for (int i = 0; i < 1000; i++) {
            assertThat(window.tryAcquire("k" + i, 1)).isTrue();
        }
        assertThat(window.tryAcquire("k0", 1)).isFalse();
    }
}

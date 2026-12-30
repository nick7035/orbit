package com.orbit.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 요청 제한: 시계를 가짜로 돌려서 분당·시간당 */
class AssistantLimiterTest {

    final AtomicLong now = new AtomicLong(10_000_000);
    final AssistantLimiter limiter = new AssistantLimiter(now::get);

    void limited(long user) {
        assertThatThrownBy(() -> limiter.acquire(user)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_RATE_LIMITED));
    }

    /** 10분 간격으로 10번씩 6묶음: 한 시간 한도(60번)를 다 써요. 끝나면 첫 묶음으로부터 정확히 한 시간이 지난 때예요 */
    void useUpHour(long user) {
        for (int burst = 0; burst < 6; burst++) {
            for (int i = 0; i < AssistantLimiter.PER_MINUTE; i++) {
                limiter.acquire(user).close();
            }
            now.addAndGet(10 * 60_000);
        }
    }

    @Test
    void 분당_열_번을_넘으면_막고_1분_뒤에_풀려요() {
        for (int i = 0; i < AssistantLimiter.PER_MINUTE; i++) {
            limiter.acquire(1).close();
        }
        limited(1);
        now.addAndGet(61_000);
        limiter.acquire(1).close();
    }

    @Test
    void 시간당_육십_번을_넘으면_막고_한_시간_뒤에_풀려요() {
        useUpHour(2);
        limited(2);
        now.addAndGet(1_000); // 첫 묶음이 한 시간 밖으로 나가요
        limiter.acquire(2).close();
    }

    @Test
    void 시간당이_다_찬_뒤_막힌_요청은_분당_칸을_쓰지_않아요() {
        useUpHour(3);
        for (int i = 0; i < 5; i++) {
            limited(3);
        }
        now.addAndGet(1_000); // 첫 묶음(10번)이 한 시간 밖으로 나가요. 막힌 요청 5번이 분당 칸을 먹었다면 5번만 돼요
        for (int i = 0; i < AssistantLimiter.PER_MINUTE; i++) {
            limiter.acquire(3).close(); // 막혔던 5번이 분당 칸을 먹었다면 여기서 모자라요
        }
    }

    @Test
    void 분당에서_막힌_요청은_시간당_횟수를_쓰지_않아요() {
        for (int i = 0; i < AssistantLimiter.PER_MINUTE; i++) {
            limiter.acquire(5).close();
        }
        for (int i = 0; i < AssistantLimiter.PER_HOUR; i++) {
            limited(5); // 분당에 걸린 요청이 시간당 칸을 먹었다면 한 시간 한도가 이미 차요
        }
        now.addAndGet(61_000);
        for (int i = 0; i < AssistantLimiter.PER_MINUTE; i++) {
            limiter.acquire(5).close();
        }
    }

    @Test
    void 허가를_두_번_닫아도_다음_요청의_진행_표시를_지우지_않아요() {
        var first = limiter.acquire(4);
        first.close();
        var second = limiter.acquire(4);
        first.close(); // 이미 닫은 허가를 또 닫음

        limited(4);
        second.close();
        limiter.acquire(4).close();
    }
}

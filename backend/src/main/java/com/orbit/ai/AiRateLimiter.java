package com.orbit.ai;

import java.time.Duration;

import org.springframework.stereotype.Component;

import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 사람마다 한 시간에 AI 를 부를 수 있는 횟수 (비용 관리). 기능마다 따로 세요 */
@Component
public class AiRateLimiter {

    private final SlidingWindow window = new SlidingWindow(Duration.ofHours(1));

    /** AI 를 부르기 전에 불러요. 다 썼으면 AI_RATE_LIMITED */
    public void check(String feature, long userId, int perHour) {
        if (!window.tryAcquire(feature + ":" + userId, perHour)) {
            throw new BusinessException(ErrorCode.AI_RATE_LIMITED,
                    "AI 는 한 시간에 " + perHour + "번까지 쓸 수 있어요. 잠시 후 다시 시도해 주세요");
        }
    }
}

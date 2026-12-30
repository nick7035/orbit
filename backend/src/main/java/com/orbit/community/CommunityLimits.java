package com.orbit.community;

import java.time.Duration;

import org.springframework.stereotype.Component;

import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 회원별 쓰기 횟수 제한. 넘으면 429 */
@Component
public class CommunityLimits {

    public enum Action {
        CREATE(10, true), UPDATE(30, true), IMAGE(60, true), NICKNAME(10, true), AVATAR(30, true), COMMENT(30, false),
        AI_CHECK(60, false),
        SECRET_CHECK(60, false), REPORT(20, true), CONTEST(30, true), IMPORT(30, true), VOTE(30, true),
        RESULT(20, true);

        private final int max;
        private final boolean hourly;

        Action(int max, boolean hourly) {
            this.max = max;
            this.hourly = hourly;
        }
    }

    private final SlidingWindow hour = new SlidingWindow(Duration.ofHours(1));
    private final SlidingWindow tenMinutes = new SlidingWindow(Duration.ofMinutes(10));

    /** 한 번 세요 */
    public void count(Action action, long userId) {
        SlidingWindow window = action.hourly ? hour : tenMinutes;
        if (!window.tryAcquire(action.name() + ":" + userId, action.max)) {
            throw new BusinessException(ErrorCode.COMMUNITY_RATE_LIMITED);
        }
    }
}

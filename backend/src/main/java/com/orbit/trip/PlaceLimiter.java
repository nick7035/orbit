package com.orbit.trip;

import java.time.Duration;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 장소 찾기 횟수 제한. 카카오·관광공사의 하루 호출 한도를 모든 팀이 함께 써서, 한 사람이 다 쓰지 못하게 해요.
 * 화면은 글자를 치는 동안 종류마다 한 번씩(최대 11번) 불러서, 평소에는 닿지 않을 만큼 넉넉하게 잡았어요.
 * 메모리에만 두어서 서버를 다시 켜면 처음부터예요.
 */
@Component
public class PlaceLimiter {

    static final int SEARCH_PER_MINUTE = 150;
    static final int SEARCH_PER_HOUR = 1500;
    static final int DETAIL_PER_MINUTE = 20;
    static final int DETAIL_PER_HOUR = 100;

    private final SlidingWindow minute;
    private final SlidingWindow hour;

    @Autowired
    public PlaceLimiter() {
        this(System::currentTimeMillis);
    }

    PlaceLimiter(LongSupplier clock) {
        this.minute = new SlidingWindow(Duration.ofMinutes(1), clock);
        this.hour = new SlidingWindow(Duration.ofHours(1), clock);
    }

    /** 카카오를 부르기 전에 */
    public void search(long userId) {
        check("search:" + userId, SEARCH_PER_MINUTE, SEARCH_PER_HOUR);
    }

    /** 관광공사를 부르기 전에 (기억해 둔 상세는 세지 않아요) */
    public void detail(long userId) {
        check("detail:" + userId, DETAIL_PER_MINUTE, DETAIL_PER_HOUR);
    }

    private void check(String key, int perMinute, int perHour) {
        if (!minute.tryAcquire(key, perMinute) || !hour.tryAcquire(key, perHour)) {
            throw new BusinessException(ErrorCode.PLACE_RATE_LIMITED);
        }
    }
}

package com.orbit.assistant;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * AI 비서 요청 제한 (비용 보호): 사람마다 분당 10번 · 시간당 60번, 그리고 한 번에 하나만.
 * 진행 중인 요청이 끝나기 전에 또 보내면 429 예요. 메모리에만 두어서 서버를 다시 켜면 처음부터예요.
 */
@Component
public class AssistantLimiter {

    static final int PER_MINUTE = 10;
    static final int PER_HOUR = 60;

    /** try-with-resources 로 쓰면 끝날 때 "진행 중" 표시가 풀려요 */
    public interface Permit extends AutoCloseable {
        @Override
        void close();
    }

    private final SlidingWindow minute;
    private final SlidingWindow hour;
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

    @Autowired
    public AssistantLimiter() {
        this(System::currentTimeMillis);
    }

    AssistantLimiter(LongSupplier clock) {
        this.minute = new SlidingWindow(Duration.ofMinutes(1), clock);
        this.hour = new SlidingWindow(Duration.ofHours(1), clock);
    }

    public Permit acquire(long userId) {
        if (!inFlight.add(userId)) {
            throw new BusinessException(ErrorCode.AI_RATE_LIMITED, "앞선 질문에 아직 답하고 있어요. 잠시 뒤에 다시 물어봐 주세요");
        }
        boolean ok = false;
        try {
            String key = "assistant:" + userId;
            // 분당 제한에 걸려 거절된 요청이 시간당 횟수를 쓰지 않게, 시간은 확인만 먼저 하고 마지막에 세요.
            // 같은 사람은 inFlight 로 한 번에 하나라 확인과 세기 사이에 다른 요청이 끼어들지 않아요
            if (!hour.hasRoom(key, PER_HOUR)) {
                throw new BusinessException(ErrorCode.AI_RATE_LIMITED, "AI 비서는 한 시간에 " + PER_HOUR + "번까지 쓸 수 있어요. 잠시 뒤에 다시 시도해 주세요");
            }
            if (!minute.tryAcquire(key, PER_MINUTE)) {
                throw new BusinessException(ErrorCode.AI_RATE_LIMITED, "너무 빨리 물어보고 있어요. 1분 뒤에 다시 물어봐 주세요");
            }
            hour.tryAcquire(key, PER_HOUR);
            ok = true;
            AtomicBoolean released = new AtomicBoolean();
            return () -> {
                if (released.compareAndSet(false, true)) {
                    inFlight.remove(userId);
                }
            };
        } finally {
            if (!ok) {
                inFlight.remove(userId);
            }
        }
    }
}

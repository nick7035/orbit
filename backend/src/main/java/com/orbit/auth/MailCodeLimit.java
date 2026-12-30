package com.orbit.auth;

import java.time.Duration;

import org.springframework.stereotype.Component;

import com.orbit.common.ClientAddress;
import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 로그인 없이 부르는 인증 메일(가입 · 비밀번호 찾기)을 주소(IP)마다 세요.
 * 하루에 보낼 수 있는 메일이 정해져 있어서, 한 사람이 다 써 버리면 모두의 가입과 비밀번호 찾기가 막혀요 (검수 H-26).
 * 학교 · 사무실처럼 여러 사람이 한 주소를 쓰는 곳을 생각해 넉넉하게 잡았어요.
 */
@Component
public class MailCodeLimit {

    static final int PER_TEN_MINUTES = 20;
    static final int PER_DAY = 40;
    private static final int MAX_KEYS = 20_000;

    private final SlidingWindow shortly = new SlidingWindow(Duration.ofMinutes(10), MAX_KEYS);
    private final SlidingWindow daily = new SlidingWindow(Duration.ofDays(1), MAX_KEYS);

    /** 가입한 이메일인지 보기 전에 불러요 (한도에 걸리는지로 가입 여부가 드러나지 않게) */
    public void count(String address) {
        String key = ClientAddress.key(address);
        if (!daily.hasRoom(key, PER_DAY) || !shortly.tryAcquire(key, PER_TEN_MINUTES)) {
            throw new BusinessException(ErrorCode.EMAIL_CODE_RATE_LIMITED);
        }
        daily.tryAcquire(key, PER_DAY);
    }
}

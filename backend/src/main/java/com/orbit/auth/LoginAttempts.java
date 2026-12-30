package com.orbit.auth;

import java.time.Duration;

import org.springframework.stereotype.Component;

import com.orbit.common.ClientAddress;
import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.UserService;

/**
 * 비밀번호를 계속 대입해 보지 못하게: (원격 주소, 이메일)마다 10분에 10번까지, 이메일을 바꿔 가며 해도 주소마다 100번까지.
 * 비밀번호를 확인하기 전에 세고 성공하면 지워서, 남는 것은 실패한 횟수예요 (동시에 여러 개를 보내도 넘지 못해요).
 */
@Component
public class LoginAttempts {

    static final int MAX_FAILURES = 10;

    /** 한 주소에서 틀릴 수 있는 횟수. 학교 · 사무실은 여러 사람이 한 주소를 써서 넉넉하게 잡아요 */
    static final int MAX_PER_ADDRESS = 100;
    /** 기억하는 키 개수. 주소마다 100번이라 넘기 어렵지만, 넘어도 메모리가 계속 늘지 않게 막아요 */
    private static final int MAX_KEYS = 50_000;

    private final SlidingWindow window = new SlidingWindow(Duration.ofMinutes(10), MAX_KEYS);
    private final SlidingWindow addresses = new SlidingWindow(Duration.ofMinutes(10), MAX_KEYS);

    public void check(String address, String email) {
        // 주소를 먼저 봐요. 이메일을 바꿔 가며 보내도 여기서 멈춰서 키가 끝없이 늘지 않아요
        if (!addresses.tryAcquire(ClientAddress.key(address), MAX_PER_ADDRESS)
                || !window.tryAcquire(key(address, email), MAX_FAILURES)) {
            throw new BusinessException(ErrorCode.LOGIN_RATE_LIMITED);
        }
    }

    /** 로그인에 성공했을 때 */
    public void succeeded(String address, String email) {
        window.clear(key(address, email));
        addresses.undo(ClientAddress.key(address));
    }

    /** 비밀번호를 다시 설정했을 때. 잊어서 여러 번 틀린 사람이 바로 로그인할 수 있게 해요 */
    public void reset(String address, String email) {
        window.clear(key(address, email));
    }

    private static String key(String address, String email) {
        return ClientAddress.key(address) + "|" + UserService.normalizeEmail(email);
    }
}

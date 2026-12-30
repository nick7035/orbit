package com.orbit.community;

import java.time.Duration;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import com.orbit.common.ClientAddress;
import com.orbit.common.SlidingWindow;
import com.orbit.common.auth.BearerToken;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 커뮤니티에서 로그인 안 한 요청을 주소(IP)별로 세어요. 1분에 {@code orbit.community.anon-per-minute} 번, 넘으면 429.
 * 유효한 출입증이 있으면 세지 않아요. 단 사진 보기와 링크 미리보기(og)는 출입증이 있어도 항상 주소로 세요. 0 이하면 끄는 거예요.
 */
@Component
public class CommunityAnonLimit {

    private static final String IMAGES = "/api/community/images/";
    private static final String OG = "/api/community/og";

    private final UserTokens tokens;
    private final int perMinute;
    private final SlidingWindow window = new SlidingWindow(Duration.ofMinutes(1), 50_000);

    public CommunityAnonLimit(UserTokens tokens,
                              @Value("${orbit.community.anon-per-minute:300}") int perMinute) {
        this.tokens = tokens;
        this.perMinute = perMinute;
    }

    /** 넘으면 Retry-After 를 넣고 429 */
    public void check(HttpServletRequest request, HttpServletResponse response) {
        if (perMinute <= 0) {
            return;
        }
        String uri = request.getRequestURI();
        boolean always = "GET".equals(request.getMethod()) && (uri.startsWith(IMAGES) || uri.startsWith(OG));
        if (!always && loggedIn(request)) {
            return;
        }
        if (!window.tryAcquire(key(request.getRemoteAddr()), perMinute)) {
            response.setHeader(HttpHeaders.RETRY_AFTER, "60");
            throw new BusinessException(ErrorCode.COMMUNITY_RATE_LIMITED);
        }
    }

    private boolean loggedIn(HttpServletRequest request) {
        Optional<String> token = BearerToken.from(request.getHeader(HttpHeaders.AUTHORIZATION));
        return token.isPresent() && tokens.verify(token.get()).isPresent();
    }

    static String key(String address) {
        return ClientAddress.key(address);
    }
}

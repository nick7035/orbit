package com.orbit.common.auth;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.orbit.common.ApiException;

/**
 * 지금 요청을 보낸 사용자 id 를 알려 줘요. 채팅·클라우드·투표는 이 클래스만 써요.
 *
 * <p>로그인 출입증(Authorization: Bearer JWT)에서 읽어요. 새 컨트롤러는 {@code @LoginUser Long userId} 를 써도 돼요.
 */
@Component
public class CurrentUser {

    public static final String DEV_HEADER = "X-User-Id";

    private final UserTokenResolver resolver;

    public CurrentUser(UserTokenResolver resolver) {
        this.resolver = resolver;
    }

    /** 로그인한 사용자 id. 로그인하지 않았으면 401 */
    public long id() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            throw ApiException.unauthorized();
        }
        HttpServletRequest req = attrs.getRequest();
        return resolver.resolve(req.getHeader(DEV_HEADER), req.getHeader("Authorization"));
    }
}

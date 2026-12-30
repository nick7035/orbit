package com.orbit.common.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.ApiException;

/**
 * HTTP 요청과 웹소켓 연결이 같은 방법으로 사용자를 알아내도록 한곳에 모았어요. (채팅·클라우드·투표가 써요)
 *
 * <p>기본은 로그인 출입증(Authorization: Bearer JWT)이에요. {@link UserTokens} 로 확인해요.
 * <p>orbit.auth.dev-header=true(.env 의 DEV_AUTH=true)일 때만 예전 임시 로그인(X-User-Id 헤더)도 받아요.
 * 남인 척할 수 있으니 공용 DB·배포에서는 켜지 마세요.
 */
@Component
public class UserTokenResolver {

    private final JdbcTemplate jdbc;
    private final UserTokens tokens;
    private final boolean devHeader;

    public UserTokenResolver(JdbcTemplate jdbc, UserTokens tokens,
                             @Value("${orbit.auth.dev-header:false}") boolean devHeader) {
        this.jdbc = jdbc;
        this.tokens = tokens;
        this.devHeader = devHeader;
    }

    public long resolve(String devUserId, String authorization) {
        return session(devUserId, authorization).userId();
    }

    /** 이 로그인이 아직 살아 있는지 */
    public boolean stillValid(UserTokens.Session session) {
        return tokens.matches(session);
    }

    public UserTokens.Session session(String devUserId, String authorization) {
        if (authorization != null && !authorization.isBlank()) {
            return BearerToken.from(authorization)
                    .flatMap(tokens::verify)
                    .orElseThrow(ApiException::unauthorized);
        }
        if (devHeader && devUserId != null && !devUserId.isBlank()) {
            long id;
            try {
                id = Long.parseLong(devUserId.trim());
            } catch (NumberFormatException e) {
                throw ApiException.unauthorized();
            }
            Integer n = jdbc.queryForObject("select count(*) from users where id = ?", Integer.class, id);
            if (n == null || n == 0) {
                throw ApiException.unauthorized();
            }
            return new UserTokens.Session(id, tokens.currentVersion(id), null);
        }
        throw ApiException.unauthorized();
    }
}

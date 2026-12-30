package com.orbit.auth;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.UserService;

/**
 * 소셜 연결(GitHub · 카카오)을 끊어도 로그인할 방법이 남는지 확인해요.
 * 마지막 방법을 끊으면 그 계정에 다시 들어올 수 없어요.
 */
@Component
public class LoginMethods {

    static final String NO_OTHER = "다른 로그인 방법이 없어서 끊을 수 없어요. "
            + "다른 계정(GitHub·카카오)을 먼저 연결하거나 비밀번호를 만들어 주세요.";

    private final JdbcTemplate jdbc;
    private final EmailVerificationRepository verification;

    public LoginMethods(JdbcTemplate jdbc, EmailVerificationRepository verification) {
        this.jdbc = jdbc;
        this.verification = verification;
    }

    /**
     * provider(GITHUB · KAKAO) 를 끊어도 로그인할 방법이 남아야 해요. 없으면 400.
     * 트랜잭션 안에서 회원 행을 잠근 뒤({@code UserTokens.lockVersion}) 불러요.
     *
     * <p>남는 방법: 비밀번호가 있음, 또는 다른 소셜 연결이 있음,
     * 또는 실제 이메일이고 메일 인증을 쓸 수 있음 (비밀번호 찾기로 비밀번호를 만들 수 있어요)
     */
    public void requireAnother(long userId, String provider) {
        List<Object[]> rows = jdbc.query("select password_hash is not null, email from users where id = ?",
                (rs, i) -> new Object[] {rs.getBoolean(1), rs.getString(2)}, userId);
        if (rows.isEmpty()) {
            return;
        }
        if (Boolean.TRUE.equals(rows.get(0)[0])) {
            return;
        }
        Integer others = jdbc.queryForObject("""
                select count(*) from user_oauth_accounts
                 where user_id = ? and provider in ('GITHUB', 'KAKAO') and provider <> ?
                """, Integer.class, userId, provider);
        if (others != null && others > 0) {
            return;
        }
        String email = (String) rows.get(0)[1];
        if (email != null && !UserService.isPlaceholderEmail(email) && verification.ready()) {
            return;
        }
        throw new BusinessException(ErrorCode.INVALID_INPUT, NO_OTHER);
    }
}

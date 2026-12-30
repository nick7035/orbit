package com.orbit.market.admin;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 마켓 관리자인지 확인해요. 관리자 = 서버 설정 orbit.market.admin-emails (.env 의 ORBIT_MARKET_ADMIN_EMAILS) 에 적힌 이메일 */
@Component
public class MarketAdmins {

    private final JdbcTemplate jdbc;
    private final Set<String> emails;

    public MarketAdmins(JdbcTemplate jdbc, @Value("${orbit.market.admin-emails:}") String emails) {
        this.jdbc = jdbc;
        this.emails = Arrays.stream(emails.split(","))
                .map(s -> s.strip().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean isAdmin(Long userId) {
        if (userId == null || emails.isEmpty()) {
            return false;
        }
        return jdbc.queryForList("select lower(email) from orbit.users where id = ?", String.class, userId)
                .stream().anyMatch(emails::contains);
    }

    /** 관리자들의 회원 번호 (새 문의를 바로 알릴 때) */
    public java.util.List<Long> userIds() {
        return emails.isEmpty() ? java.util.List.of()
                : jdbc.queryForList("select id from orbit.users where lower(email) = any (?)", Long.class, (Object) emails.toArray(String[]::new));
    }

    /** 관리자가 아니면 403 */
    public void requireAdmin(Long userId) {
        if (!isAdmin(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "관리자만 볼 수 있어요");
        }
    }
}

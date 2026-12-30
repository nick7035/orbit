package com.orbit.community;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 커뮤니티 운영자 판단. 서버 설정의 이메일 목록과 회원 이메일을 견줘요 */
@Component
public class CommunityAdmins {

    private final JdbcTemplate jdbc;
    private final Set<String> emails;

    public CommunityAdmins(JdbcTemplate jdbc, @Value("${orbit.community.admin-emails:}") String emails) {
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

    public void requireAdmin(long userId) {
        if (!isAdmin(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "운영자만 할 수 있어요");
        }
    }
}

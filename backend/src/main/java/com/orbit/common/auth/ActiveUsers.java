package com.orbit.common.auth;

import java.time.Clock;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.TableCheck;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 저장하기 직전에 "아직 회원인지"를 다시 봐요.
 *
 * <p>출입증 확인과 저장 사이에 다른 화면에서 탈퇴가 끝날 수 있어요. 탈퇴해도 회원 행은 익명으로 남아서,
 * 그냥 저장하면 지운 이름 · 사진 · 팀원 자리가 다시 생겨요. 탈퇴는 회원 행을 for update 로 잠그니,
 * 여기서 key share 로 잠그면 탈퇴와 차례가 생겨요. <b>다른 행보다 먼저</b> 부르세요 (팀 가입 QR 과 같은 순서).
 */
@Component
public class ActiveUsers {

    private final JdbcTemplate jdbc;
    private final TableCheck withdrawals;

    public ActiveUsers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.withdrawals = new TableCheck("account_withdrawals", "탈퇴한 회원 확인",
                () -> TableCheck.exists(jdbc, "account_withdrawals"), Clock.systemDefaultZone());
    }

    /** 내 회원 행을 잠그고, 그사이 탈퇴했으면 401. 쓰기 트랜잭션 안에서만 부르세요 */
    public void lock(long userId) {
        lockRows(userId, userId);
        if (withdrawn(userId)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }

    /** 두 사람을 번호 순서로 잠가요 (수락하는 사람 · 신청한 사람). 탈퇴했는지는 {@link #withdrawn} 로 보세요 */
    public void lockRows(long one, long other) {
        jdbc.queryForList("select id from users where id in (?, ?) order by id for key share", Long.class, one, other);
    }

    /** 탈퇴한 회원인지. 탈퇴 표가 없는 DB 면 항상 false */
    public boolean withdrawn(long userId) {
        return withdrawals.ready() && Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from account_withdrawals where user_id = ?)", Boolean.class, userId));
    }
}

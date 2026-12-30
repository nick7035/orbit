package com.orbit.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 기여도 그래프의 재료(activity_logs)를 남겨요. AI·기여도 담당은 이 테이블을 읽기만 하면 돼요.
 * type: CHAT, UPLOAD, TASK_DONE, VOTE, COMMIT, REVIEW, CODE_EDIT
 */
@Component
public class ActivityRecorder {

    private final JdbcTemplate jdbc;

    public ActivityRecorder(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(long teamId, long userId, String type, String refType, long refId) {
        jdbc.update("insert into activity_logs (team_id, user_id, type, ref_type, ref_id) values (?, ?, ?, ?, ?)",
                teamId, userId, type, refType, refId);
    }

    /**
     * 같은 사람이 같은 대상에 남긴 기록이 없을 때만 남겨요.
     * 동시에 부르면 둘 다 남을 수 있어서, 부르는 쪽이 대상 행을 잠그고 불러요.
     */
    public void recordOnce(long teamId, long userId, String type, String refType, long refId) {
        jdbc.update("""
                insert into activity_logs (team_id, user_id, type, ref_type, ref_id)
                select ?, ?, ?, ?, ?
                 where not exists (select 1 from activity_logs
                                    where team_id = ? and user_id = ? and type = ? and ref_type = ? and ref_id = ?)""",
                teamId, userId, type, refType, refId, teamId, userId, type, refType, refId);
    }
}

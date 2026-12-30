package com.orbit.meeting;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 예약 회의 취소를 진짜 DB 로 확인해요 (meetings · 회의 채팅방 · meeting_participants 가 실제로 지워지는지).
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요. 없으면 건너뛰어요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret"
})
class MeetingCancelDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired MeetingService service;

    long user(String email) {
        return jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', '취소테스트') returning id", Long.class, email);
    }

    /** 팀 + 팀장(만든 사람) + 팀의 회의 채팅방 + 예약 회의 + 참여 기록 하나 */
    long[] reservedMeeting(long leaderId, String suffix, boolean started) {
        long team = jdbc.queryForObject("insert into teams (name, template) values (?, 'DEV') returning id", Long.class, "취소팀" + suffix);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, leaderId);
        long room = jdbc.queryForObject("insert into chat_rooms (team_id, type, name) values (?, 'MEETING', '예약 회의') returning id", Long.class, team);
        long meeting = jdbc.queryForObject(
                "insert into meetings (team_id, room_id, title, scheduled_at, started_at, created_by) "
                        + "values (?, ?, '예약 회의', now() + interval '1 day', " + (started ? "now()" : "null") + ", ?) returning id",
                Long.class, team, room, leaderId);
        jdbc.update("insert into meeting_participants (meeting_id, user_id) values (?, ?)", meeting, leaderId);
        return new long[] {team, room, meeting};
    }

    long count(String table, String column, long id) {
        return jdbc.queryForObject("select count(*) from " + table + " where " + column + " = ?", Long.class, id);
    }

    @Test
    void 취소하면_회의와_회의_채팅방과_참여_기록이_실제로_지워져요() {
        long leader = user("cancel-a-" + System.nanoTime() + "@test.local");
        long[] ids = reservedMeeting(leader, "A", false);

        service.cancel(ids[2], leader);

        assertThat(count("meetings", "id", ids[2])).isZero();
        assertThat(count("meeting_participants", "meeting_id", ids[2])).isZero();
        assertThat(count("chat_rooms", "id", ids[1])).isZero();
        assertThat(count("teams", "id", ids[0])).isEqualTo(1); // 팀은 그대로
    }

    @Test
    void 이미_시작한_회의는_거절되고_아무것도_지워지지_않아요() {
        long leader = user("cancel-b-" + System.nanoTime() + "@test.local");
        long[] ids = reservedMeeting(leader, "B", true);

        org.junit.jupiter.api.Assertions.assertThrows(com.orbit.common.ApiException.class, () -> service.cancel(ids[2], leader));

        assertThat(count("meetings", "id", ids[2])).isEqualTo(1);
        assertThat(count("chat_rooms", "id", ids[1])).isEqualTo(1);
        assertThat(count("meeting_participants", "meeting_id", ids[2])).isEqualTo(1);
    }
}

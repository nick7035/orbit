package com.orbit.meeting.minutes;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.orbit.ai.AiRateLimiter;
import com.orbit.common.error.BusinessException;

/**
 * 회의록 대기열을 진짜 DB·트랜잭션으로 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요. 없으면 건너뛰어요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.ai.stt.worker=false", "orbit.ai.minutes.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret"
})
class MinutesDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired MeetingMinutesService service;
    @Autowired MinutesRepository repo;
    @Autowired AiRateLimiter limiter;

    long user;

    /** 채팅이 남아 있는 끝난 회의 */
    long endedMeeting() {
        user = jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', '회의록') returning id",
                Long.class, "min-" + System.nanoTime() + "@test.local");
        long team = jdbc.queryForObject("insert into teams (name, template) values ('회의록팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, user);
        long room = jdbc.queryForObject("insert into chat_rooms (team_id, type, name) values (?, 'MEETING', '회의') returning id",
                Long.class, team);
        long meeting = jdbc.queryForObject("insert into meetings (team_id, room_id, title, started_at, ended_at, created_by) "
                + "values (?, ?, '회의', now() - interval '1 hour', now(), ?) returning id", Long.class, team, room, user);
        jdbc.update("insert into chat_messages (room_id, sender_id, type, content) values (?, ?, 'TEXT', ?)", room, user,
                "중간 발표 순서랑 역할 분담을 확정하고 다음 주 일정까지 같이 정리해 봅시다. 초안은 금요일까지요.");
        return meeting;
    }

    @Test
    void 한도를_넘으면_대기열_등록도_없던_일이_돼요() {
        long meeting = endedMeeting();
        for (int i = 0; i < MeetingMinutesService.MINUTES_PER_HOUR; i++) {
            limiter.check("meeting-minutes", user, MeetingMinutesService.MINUTES_PER_HOUR);
        }

        org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class, () -> service.generate(meeting, user));

        assertThat(repo.find(meeting)).isEmpty();
    }

    @Test
    void 가져갈_때_실제_시도_횟수를_돌려줘요() {
        long meeting = endedMeeting();
        repo.enqueue(meeting, user, null);

        assertThat(repo.claim(meeting)).contains(1);
        assertThat(repo.claim(meeting)).isEmpty(); // 이미 작성 중
        repo.fail(meeting, "실패", true);
        assertThat(repo.claim(meeting)).contains(2);
    }
}

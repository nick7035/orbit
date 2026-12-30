package com.orbit.vote;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.orbit.vote.dto.CreateVoteRequest;

/**
 * 투표 참여 기록(activity_logs)을 진짜 DB 로 확인해요.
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
class VoteActivityDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired VoteService service;

    @Test
    void 고르고_취소하기를_반복해도_참여_기록은_하나예요() {
        long user = jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', '투표') returning id",
                Long.class, "vote-" + System.nanoTime() + "@test.local");
        long team = jdbc.queryForObject("insert into teams (name, template) values ('투표팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, user);
        long room = jdbc.queryForObject("insert into chat_rooms (team_id, type, name) values (?, 'TEAM', '방') returning id",
                Long.class, team);
        long vote = service.create(room, user, new CreateVoteRequest("점심", List.of("김밥", "국수"), false, false, null))
                .vote().id();
        long option = jdbc.queryForObject("select min(id) from vote_options where vote_id = ?", Long.class, vote);

        for (int i = 0; i < 3; i++) {
            service.choose(vote, user, List.of(option));
            service.choose(vote, user, List.of());
        }

        assertThat(jdbc.queryForObject("select count(*) from activity_logs where user_id = ? and type = 'VOTE' "
                + "and ref_type = 'VOTE' and ref_id = ?", Long.class, user, vote)).isEqualTo(1);
    }

    @Test
    void 선택지는_200자를_넘어도_그대로_저장돼요() {
        long user = jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', '투표') returning id",
                Long.class, "vote-long-" + System.nanoTime() + "@test.local");
        long team = jdbc.queryForObject("insert into teams (name, template) values ('긴투표팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, user);
        long room = jdbc.queryForObject("insert into chat_rooms (team_id, type, name) values (?, 'TEAM', '방') returning id",
                Long.class, team);
        String longLabel = "가나다라마".repeat(1000);

        var vote = service.create(room, user, new CreateVoteRequest("긴 선택지", List.of(longLabel, "짧은 것"), false, false, null))
                .vote();

        assertThat(service.get(vote.id(), user).options().getFirst().label()).isEqualTo(longLabel);
    }
}

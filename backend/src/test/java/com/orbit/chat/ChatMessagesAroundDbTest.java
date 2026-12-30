package com.orbit.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.orbit.chat.dto.ChatDtos.MessageDto;

/**
 * 검색 결과로 건너가기(aroundId)를 진짜 DB 로 확인해요.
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
class ChatMessagesAroundDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired ChatService service;

    long user;
    long room;
    final List<Long> ids = new ArrayList<>();

    @BeforeEach
    void setUp() {
        user = jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', '채팅') returning id",
                Long.class, "around-" + System.nanoTime() + "@test.local");
        long team = jdbc.queryForObject("insert into teams (name, template) values ('조회팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, user);
        room = jdbc.queryForObject("insert into chat_rooms (team_id, type, name) values (?, 'TEAM', '방') returning id",
                Long.class, team);
        ids.clear();
        for (int i = 0; i < 4; i++) {
            ids.add(jdbc.queryForObject("insert into chat_messages (room_id, sender_id, type, content) "
                    + "values (?, ?, 'TEXT', '안녕') returning id", Long.class, room, user));
        }
    }

    List<Long> around(long aroundId, int size) {
        return service.messages(room, user, null, null, aroundId, size).stream().map(MessageDto::id).toList();
    }

    @Test
    void 크기가_0이나_1이면_그_메시지_하나만_줘요() {
        assertThat(around(ids.get(1), 0)).containsExactly(ids.get(1));
        assertThat(around(ids.get(1), 1)).containsExactly(ids.get(1));
    }

    @Test
    void 그_메시지를_가운데에_두고_앞뒤로_줘요() {
        assertThat(around(ids.get(1), 4)).containsExactly(ids.get(0), ids.get(1), ids.get(2), ids.get(3));
    }

    @Test
    void 가장_큰_번호를_보내도_넘치지_않고_최신_쪽을_줘요() {
        assertThat(around(Long.MAX_VALUE, 4)).containsExactly(ids.get(2), ids.get(3));
        assertThat(around(Long.MAX_VALUE, 1)).containsExactly(ids.get(3));
    }
}

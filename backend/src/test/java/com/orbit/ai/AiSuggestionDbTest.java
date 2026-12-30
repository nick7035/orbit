package com.orbit.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * AI 할 일 제안은 그 제안이 나온 방에 들어갈 수 있는 사람만 보고 처리해요. 진짜 DB 로 확인해요.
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
class AiSuggestionDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired AiService service;
    @MockitoBean AiClient aiClient;

    long team;
    long leader;
    long member;
    long insider;
    long openRoom;
    long privateRoom;

    @BeforeEach
    void setUp() {
        leader = user("leader");
        member = user("member");
        insider = user("insider");
        team = jdbc.queryForObject("insert into teams (name, template) values ('제안팀', 'DEV') returning id", Long.class);
        // 수락하면 카드가 들어갈 보드 칸
        jdbc.update("insert into task_columns (team_id, name, position, is_done, stage) "
                + "select ?, c.name, c.position, c.is_done, c.stage from template_columns c "
                + "join templates t on t.id = c.template_id where t.code = 'DEV'", team);
        join(leader, "LEADER");
        join(member, "MEMBER");
        join(insider, "MEMBER");
        openRoom = room(false);
        privateRoom = room(true);
        jdbc.update("insert into chat_room_members (room_id, user_id) values (?, ?)", privateRoom, insider);
    }

    long user(String name) {
        return jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', ?) returning id",
                Long.class, "ai-" + name + "-" + System.nanoTime() + "@test.local", name);
    }

    void join(long userId, String role) {
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, ?)", team, userId, role);
    }

    long room(boolean isPrivate) {
        return jdbc.queryForObject(
                "insert into chat_rooms (team_id, type, name, is_private) values (?, 'TEAM', '방', ?) returning id",
                Long.class, team, isPrivate);
    }

    long message(long roomId) {
        return jdbc.queryForObject("insert into chat_messages (room_id, sender_id, type, content) "
                + "values (?, ?, 'TEXT', '자료 올려 주세요') returning id", Long.class, roomId, insider);
    }

    /** roomId·source 가 null 이면 그 값이 없는 예전 행이에요 */
    long suggestion(Long roomId, Long sourceMessageId, OffsetDateTime at) {
        String payload = roomId == null ? "{\"title\":\"할 일\"}" : "{\"title\":\"할 일\",\"roomId\":" + roomId + "}";
        return jdbc.queryForObject("insert into ai_task_suggestions (team_id, source_message_id, payload, created_at) "
                        + "values (?, ?, ?::jsonb, coalesce(?, now())) returning id",
                Long.class, team, sourceMessageId, payload, at);
    }

    void summary(long roomId, OffsetDateTime at) {
        jdbc.update("insert into ai_summaries (room_id, content, created_at) values (?, ?::jsonb, ?)", roomId,
                "{\"decided\":[],\"discussing\":[],\"requests\":[],\"messageCount\":1}", at);
    }

    List<Long> visible(long userId) {
        return service.suggestions(team, null, userId).stream().map(AiDtos.SuggestionView::id).toList();
    }

    void assertHidden(long suggestionId, long userId) {
        assertThat(visible(userId)).doesNotContain(suggestionId);
        assertNotFound(() -> service.accept(team, suggestionId, null, userId));
        assertNotFound(() -> service.reject(team, suggestionId, userId));
    }

    void assertNotFound(Runnable run) {
        assertThatThrownBy(run::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_SUGGESTION_NOT_FOUND));
    }

    @Test
    void 비공개_방의_제안은_참여자만_보고_처리해요() {
        long first = suggestion(privateRoom, null, null);
        long second = suggestion(privateRoom, null, null);

        assertThat(visible(insider)).contains(first, second);
        assertHidden(first, leader);
        assertHidden(first, member);

        assertThat(service.accept(team, first, null, insider).status()).isEqualTo(AiRepository.ACCEPTED);
        assertThat(service.reject(team, second, insider).status()).isEqualTo(AiRepository.REJECTED);
        // 이미 처리된 것도 "처리됐다"고 알려 주지 않아요
        assertNotFound(() -> service.reject(team, first, leader));
    }

    @Test
    void 공개_방의_제안은_모두_봐요() {
        long id = suggestion(openRoom, null, null);

        assertThat(visible(leader)).contains(id);
        assertThat(visible(member)).contains(id);
        assertThat(visible(insider)).contains(id);
        assertThat(service.reject(team, id, member).status()).isEqualTo(AiRepository.REJECTED);
    }

    @Test
    void 방_번호가_없는_예전_행은_근거_메시지의_방을_따라요() {
        long id = suggestion(null, message(privateRoom), null);

        assertThat(visible(insider)).contains(id);
        assertHidden(id, leader);
    }

    @Test
    void 근거_메시지도_없는_예전_행은_같은_시각의_요약_방을_따라요() {
        OffsetDateTime at = OffsetDateTime.now().minusDays(3).withNano(123_456_000);
        summary(privateRoom, at);
        long id = suggestion(null, null, at);

        assertThat(visible(insider)).contains(id);
        assertHidden(id, member);
    }

    @Test
    void 시각이_같은_요약이_두_방에_있으면_예전_제안은_아무에게도_안_보여요() {
        OffsetDateTime at = OffsetDateTime.now().minusDays(5).withNano(111_222_000);
        summary(openRoom, at);
        summary(privateRoom, at);
        long id = suggestion(null, null, at);

        assertHidden(id, insider);
        assertHidden(id, member);
        assertHidden(id, leader);
    }

    @Test
    void 어느_방인지_모르거나_방이_지워졌으면_숨겨요() {
        long unknown = suggestion(null, null, OffsetDateTime.now().minusDays(9));
        long gone = suggestion(openRoom, message(openRoom), null);
        jdbc.update("delete from chat_rooms where id = ?", openRoom);

        assertHidden(unknown, insider);
        assertHidden(gone, insider);
    }

    @Test
    void 못_보는_제안이_100개를_넘어도_볼_수_있는_것이_나와요() {
        long mine = suggestion(openRoom, null, null);
        for (int i = 0; i < 101; i++) {
            suggestion(privateRoom, null, null);
        }

        assertThat(visible(member)).containsExactly(mine);
        assertThat(service.suggestions(team, AiRepository.PENDING, member)).extracting(AiDtos.SuggestionView::id)
                .containsExactly(mine);
        assertThat(visible(insider)).hasSize(100);
    }

    @Test
    void 같은_시각에_만든_다른_방의_제안은_요약에_섞이지_않아요() {
        OffsetDateTime at = OffsetDateTime.now().minusHours(1).withNano(654_321_000);
        summary(openRoom, at);
        long open = suggestion(openRoom, null, at);
        suggestion(privateRoom, null, at);

        assertThat(service.latest(openRoom, member).suggestions()).extracting(AiDtos.SuggestionView::id)
                .containsExactly(open);
    }

    @Test
    void 요약을_기다리는_사이_방에서_나가면_남의_요약도_받지_못해요() {
        message(privateRoom);
        when(aiClient.summarize(any())).thenAnswer(call -> {
            // AI 가 답하는 사이: 방에서 빠지고, 남은 사람이 먼저 요약했어요
            jdbc.update("delete from chat_room_members where room_id = ? and user_id = ?", privateRoom, insider);
            summary(privateRoom, OffsetDateTime.now());
            return new AiDtos.AiResult(List.of(), List.of(), List.of(), List.of(), "m");
        });

        assertThatThrownBy(() -> service.summarize(privateRoom, insider)).hasMessageContaining("참여");
        assertThat(jdbc.queryForObject("select count(*) from ai_summaries where room_id = ?", Integer.class, privateRoom)).isOne();
    }

    @Test
    void 요약은_긴_메시지를_자르고_너무_많으면_앞에서부터_담을_수_있는_데까지만_보내요() {
        var at = OffsetDateTime.now();
        var one = AiService.fit(List.of(new AiRepository.Message(1, "가", "x".repeat(50_000), at)));
        assertThat(one.getFirst().content()).hasSizeLessThan(AiService.MAX_MESSAGE_CHARS + 20).endsWith("(뒤는 생략)");

        var many = java.util.stream.LongStream.rangeClosed(1, 300)
                .mapToObj(i -> new AiRepository.Message(i, "가", "y".repeat(4_000), at)).toList();
        assertThat(AiService.fit(many)).hasSize(AiService.MAX_TOTAL_CHARS / 4_000)
                .first().extracting(AiRepository.Message::id).isEqualTo(1L);
    }

    @Test
    void 요약하면_제안에_방_번호가_남아요() {
        message(privateRoom);
        when(aiClient.summarize(any())).thenReturn(new AiDtos.AiResult(List.of(), List.of(), List.of(),
                List.of(new AiDtos.AiTask("자료 올리기", null, null, null, null, "부탁함")), "m"));

        long id = service.summarize(privateRoom, insider).suggestions().getFirst().id();

        assertThat(jdbc.queryForObject("select (payload ->> 'roomId')::bigint from ai_task_suggestions where id = ?",
                Long.class, id)).isEqualTo(privateRoom);
        assertHidden(id, leader);
    }
}

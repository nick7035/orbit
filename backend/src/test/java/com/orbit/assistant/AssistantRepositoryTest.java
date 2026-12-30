package com.orbit.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * AI 비서가 읽는 SQL 을 진짜 DB 로 확인해요.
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
class AssistantRepositoryTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired AssistantRepository repository;

    /** 팀 하나와 4칸 보드를 직접 넣어요 (테스트 DB 는 버리는 DB 라 따로 지우지 않아요) */
    long newTeam(String createdAtSeoul, String finalDeadline) {
        Long id = jdbc.queryForObject(
                "insert into teams (name, template, created_at, final_deadline) values ('비서팀', 'DEV', ?::timestamptz, ?::date) returning id",
                Long.class, createdAtSeoul, finalDeadline);
        String[][] cols = {{"할 일", "TODO", "false"}, {"진행 중", "IN_PROGRESS", "false"}, {"검토 중", "REVIEW", "false"}, {"완료", "DONE", "true"}};
        for (int i = 0; i < cols.length; i++) {
            jdbc.update("insert into task_columns (team_id, name, position, is_done, stage) values (?, ?, ?, ?::boolean, ?)",
                    id, cols[i][0], i, cols[i][2], cols[i][1]);
        }
        return id;
    }

    long column(long teamId, String stage) {
        return jdbc.queryForObject("select id from task_columns where team_id = ? and stage = ?", Long.class, teamId, stage);
    }

    void task(long teamId, int number, String title, String stage) {
        jdbc.update("insert into tasks (team_id, number, column_id, title) values (?, ?, ?, ?)",
                teamId, number, column(teamId, stage), title);
    }

    @Test
    void 팀_시작일은_만든_날짜_서울_기준이고_열_순서가_맞아요() {
        // UTC 로는 11/30 15:30 이지만 서울로는 12/1 00:30
        long team = newTeam("2026-12-01T00:30:00+09:00", "2026-12-20");

        var row = repository.team(team);

        assertThat(row.name()).isEqualTo("비서팀");
        assertThat(row.template()).isEqualTo("DEV");
        assertThat(row.startDate()).isEqualTo(java.time.LocalDate.of(2026, 12, 1));
        assertThat(row.finalDeadline()).isEqualTo(java.time.LocalDate.of(2026, 12, 20));
    }

    @Test
    void 안_끝난_카드만_stage와_함께_읽어요() {
        long team = newTeam("2026-12-01T09:00:00+09:00", "2026-12-20");
        task(team, 1, "시작 전", "TODO");
        task(team, 2, "하는 중", "IN_PROGRESS");
        task(team, 3, "검토 대기", "REVIEW");
        task(team, 4, "끝난 일", "DONE");

        var rows = repository.openTasks(team);

        assertThat(rows).extracting(AssistantRepository.TaskRow::title).containsExactly("검토 대기", "하는 중", "시작 전"); // 최근 번호 순
        assertThat(rows).extracting(AssistantRepository.TaskRow::stage).containsExactly("REVIEW", "IN_PROGRESS", "TODO");
    }

    @Test
    void 일정은_범위에_걸친_것만_읽고_끝난_회의는_빼요() {
        long team = newTeam("2026-12-01T09:00:00+09:00", null);
        jdbc.update("insert into calendar_events (team_id, title, starts_at, ends_at, all_day) values (?, '범위 안', '2026-12-03T10:00:00+09:00', '2026-12-03T11:00:00+09:00', false)", team);
        jdbc.update("insert into calendar_events (team_id, title, starts_at, ends_at, all_day) values (?, '범위 밖', '2027-06-01T10:00:00+09:00', '2027-06-01T11:00:00+09:00', false)", team);
        jdbc.update("insert into meetings (team_id, title, scheduled_at) values (?, '예정 회의', '2026-12-04T09:00:00+09:00')", team);
        jdbc.update("insert into meetings (team_id, title, scheduled_at, ended_at) values (?, '끝난 회의', '2026-12-04T13:00:00+09:00', '2026-12-04T14:00:00+09:00')", team);

        jdbc.update("insert into meetings (team_id, title, scheduled_at, started_at) values (?, '시작한 회의', '2026-12-04T11:00:00+09:00', '2026-12-04T11:01:00+09:00')", team);
        Long meetingId = jdbc.queryForObject("select id from meetings where team_id = ? and title = '예정 회의'", Long.class, team);
        Long eventId = jdbc.queryForObject("select id from calendar_events where team_id = ? and title = '범위 안'", Long.class, team);

        var rows = repository.events(team, java.time.OffsetDateTime.parse("2026-11-25T00:00:00+09:00"), java.time.OffsetDateTime.parse("2027-02-01T00:00:00+09:00"));

        assertThat(rows).extracting(AssistantRepository.EventRow::title).containsExactly("범위 안", "예정 회의", "시작한 회의");
        assertThat(rows).extracting(AssistantRepository.EventRow::meeting).containsExactly(false, true, true);
        assertThat(rows).extracting(AssistantRepository.EventRow::started).containsExactly(false, false, true); // 시작한 회의는 취소 못 해요
        assertThat(rows.get(0).id()).isEqualTo(eventId);
        assertThat(rows.get(1).id()).isEqualTo(meetingId);
    }

    @Test
    void 자정에_끝난_일정은_다음_날부터_안_읽고_지문은_캘린더와_같아요() {
        long team = newTeam("2026-12-01T09:00:00+09:00", null);
        jdbc.update("insert into calendar_events (team_id, title, starts_at, ends_at) values (?, '밤샘', '2026-12-06T23:00:00+09:00', '2026-12-07T00:00:00+09:00')", team);
        jdbc.update("insert into calendar_events (team_id, title, starts_at, ends_at) values (?, '자정 알림', '2026-12-07T00:00:00+09:00', '2026-12-07T00:00:00+09:00')", team);
        var to = java.time.OffsetDateTime.parse("2027-02-01T00:00:00+09:00");

        assertThat(repository.events(team, java.time.OffsetDateTime.parse("2026-12-07T00:00:00+09:00"), to))
                .extracting(AssistantRepository.EventRow::title).containsExactly("자정 알림");

        var row = repository.events(team, java.time.OffsetDateTime.parse("2026-12-06T00:00:00+09:00"), to).getFirst();
        assertThat(row.lastDay()).isEqualTo(java.time.LocalDate.of(2026, 12, 6));
        var owner = new com.orbit.calendar.CalendarRepository(jdbc);
        assertThat(row.version()).isNotNull().isEqualTo(owner.findOwner(team, row.id()).orElseThrow().version());
        jdbc.update("update calendar_events set location = '도서관' where id = ?", row.id());
        assertThat(owner.findOwner(team, row.id()).orElseThrow().version()).isNotEqualTo(row.version());
    }
}

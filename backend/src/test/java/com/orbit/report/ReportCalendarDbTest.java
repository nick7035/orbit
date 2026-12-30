package com.orbit.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.DriverManager;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.ai.AiClient;
import com.orbit.calendar.CalendarDtos;
import com.orbit.calendar.CalendarRepository;
import com.orbit.common.ClusterLock;
import com.orbit.common.error.BusinessException;
import com.orbit.notification.AlertDtos.QuietHoursSetting;
import com.orbit.notification.AlertDtos.Settings;
import com.orbit.notification.NotificationSettingsService;

/**
 * 주간 리포트·캘린더·방해 금지 시간을 진짜 DB 로 확인해요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_report" DB 를 새로 만들어 써요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.report.ai-comment=true", "orbit.ai.file-summary.worker=false",
        "orbit.ai.stt.worker=false"
})
class ReportCalendarDbTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_report";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    @Autowired ReportService reports;
    @Autowired ReportRepository reportRepository;
    @Autowired CalendarRepository calendar;
    @Autowired NotificationSettingsService settings;
    @Autowired ClusterLock lock;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @MockitoBean AiClient ai;

    private long me;
    private long team;
    private long done;
    /** 이번 주 월요일 */
    private LocalDate monday;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, teams restart identity cascade");
        me = jdbc.queryForObject("insert into users (email, name, nickname) values ('me@x.com', '본명', '별명') returning id",
                Long.class);
        team = jdbc.queryForObject("""
                insert into teams (name, template, created_at) values ('팀', 'DEV', now() - interval '60 days')
                returning id""", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, me);
        done = jdbc.queryForObject("""
                insert into task_columns (team_id, name, position, is_done, stage) values (?, '완료', 4, true, 'DONE')
                returning id""", Long.class, team);
        monday = ReportService.weekStartOf(LocalDate.now(SEOUL));
    }

    private OffsetDateTime at(LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(SEOUL).toOffsetDateTime();
    }

    private void card(int number, OffsetDateTime completed, OffsetDateTime approved) {
        jdbc.update("""
                insert into tasks (team_id, number, column_id, title, assignee_id, created_by, completed_at, approved_at)
                values (?, ?, ?, '카드', ?, ?, ?, ?)""", team, number, done, me, me, completed, approved);
    }

    // ── 리포트 ─────────────────────────────────────────

    @Test
    void 일요일에_내고_월요일에_승인한_카드는_이번_주에_한_번만_세요() {
        OffsetDateTime sunday = at(monday.minusDays(1), 22, 0);
        OffsetDateTime approved = at(monday, 0, 30);
        card(1, sunday, approved);
        OffsetDateTime from = at(monday, 0, 0);

        assertThat(reportRepository.findCompletedBetween(team, from.minusWeeks(1), from)).isEmpty();
        assertThat(reportRepository.findCompletedBetween(team, from, from.plusWeeks(1))).singleElement()
                .satisfies(t -> assertThat(t.completedAt().toInstant()).isEqualTo(approved.toInstant()));
        assertThat(reportRepository.memberStats(team, from.minusWeeks(1), from).get(0).done()).isZero();
        assertThat(reportRepository.memberStats(team, from, from.plusWeeks(1)).get(0).done()).isEqualTo(1);
    }

    @Test
    void 개인_공간과_보관한_팀은_자동_리포트를_만들지_않아요() {
        card(1, null, null);
        for (String set : List.of("personal = true, created_by = ?", "archived_at = now(), created_by = ?")) {
            long other = jdbc.queryForObject("insert into teams (name, template, created_at) values ('다른 팀', 'DEV', now() - interval '60 days') returning id", Long.class);
            jdbc.update("update teams set " + set + " where id = ?", me, other);
            long column = jdbc.queryForObject("insert into task_columns (team_id, name, position, stage) values (?, '할 일', 1, 'TODO') returning id", Long.class, other);
            jdbc.update("insert into tasks (team_id, number, column_id, title) values (?, 1, ?, '개인 할 일')", other, column);
        }

        assertThat(reportRepository.findTeamsWithoutReport(monday.minusWeeks(1), monday.atStartOfDay(SEOUL).toOffsetDateTime()))
                .containsExactly(team);
    }

    @Test
    void 한_서버가_저장하는_중이면_다른_서버는_AI_를_부르지_않아요() throws Exception {
        card(1, at(monday.minusDays(3), 10, 0), at(monday.minusDays(3), 11, 0));
        when(ai.reportComment(any())).thenReturn(new ReportDtos.AiCommentResult("잘했어요", null));
        CountDownLatch saved = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        LocalDate week = monday.minusWeeks(1);
        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            assertThat(reports.save(team, week)).isPresent();
            saved.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }));
        assertThat(saved.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Boolean> second = CompletableFuture.supplyAsync(() -> reports.generate(team, week).isPresent());
        Thread.sleep(500);
        release.countDown();
        first.get(20, TimeUnit.SECONDS);

        assertThat(second.get(20, TimeUnit.SECONDS)).isFalse();
        verify(ai, times(0)).reportComment(any());
    }

    @Test
    void 밀린_선행_작업과_검토와_마일스톤과_회의_이야기를_찾아서_저장해요() {
        long doing = jdbc.queryForObject("""
                insert into task_columns (team_id, name, position, is_done, stage) values (?, '진행 중', 2, false, 'IN_PROGRESS')
                returning id""", Long.class, team);
        long review = jdbc.queryForObject("""
                insert into task_columns (team_id, name, position, is_done, stage) values (?, '검토', 3, false, 'REVIEW')
                returning id""", Long.class, team);
        String insert = """
                insert into tasks (team_id, number, column_id, title, due_at, stage_changed_at) values (?, ?, ?, ?, ?, ?) returning id""";
        OffsetDateTime old = at(monday.minusDays(6), 10, 0);
        long api = jdbc.queryForObject(insert, Long.class, team, 1, doing, "로그인 API", at(monday.minusDays(5), 23, 59), old);
        long page = jdbc.queryForObject(insert, Long.class, team, 2, doing, "로그인 화면", null, old);
        long ended = jdbc.queryForObject(insert, Long.class, team, 3, done, "끝난 일", null, old);
        jdbc.queryForObject(insert, Long.class, team, 4, review, "검토 기다리는 일", null, old);
        jdbc.update("insert into task_dependencies (task_id, depends_on_id) values (?, ?), (?, ?)", page, api, ended, api);
        long milestone = jdbc.queryForObject("""
                insert into task_milestones (team_id, title, start_date, end_date) values (?, '기획안', ?, ?) returning id""",
                Long.class, team, monday.minusDays(7), monday.plusDays(2));
        jdbc.update("update tasks set milestone_id = ? where id in (?, ?)", milestone, page, ended);
        long meeting = jdbc.queryForObject("insert into meetings (team_id, title, started_at) values (?, '정기 회의', ?) returning id",
                Long.class, team, at(monday.minusDays(4), 14, 0));
        jdbc.update("insert into meeting_minutes (meeting_id, summary) values (?, cast(? as jsonb))", meeting,
                "{\"discussing\": [\"발표 순서\", \" \"]}");
        when(ai.reportComment(any())).thenAnswer(inv -> {
            ReportDtos.AiCommentRequest sent = inv.getArgument(0);
            return new ReportDtos.AiCommentResult("한마디", sent.signals().stream()
                    .map(s -> new ReportDtos.AiInsight("RISK", s.text(), List.of(s.id()))).toList());
        });

        long id = reports.generate(team, monday.minusWeeks(1)).orElseThrow().id();
        List<ReportDtos.Insight> saved = reports.get(team, id, me).content().insights();

        assertThat(saved).hasSize(5);
        assertThat(saved.get(0).text()).contains("로그인 API", "5일", "1개");
        assertThat(saved.get(0).cards()).extracting(ReportDtos.CardRef::taskId).containsExactly(api, page);
        assertThat(saved.get(1).action()).isEqualTo("ASSIGN"); // 담당자 없는 넘어온 일
        assertThat(saved.get(2).cards()).extracting(ReportDtos.CardRef::taskId).containsExactly(page);
        assertThat(saved.get(3).cards()).extracting(ReportDtos.CardRef::title).containsExactly("검토 기다리는 일");
        assertThat(saved.get(4).meetingId()).isEqualTo(meeting);
        assertThat(saved.get(4).text()).contains("발표 순서");
    }

    @Test
    void 정기_작업은_잠금을_푼_뒤에_AI_한마디를_채워요() {
        card(1, at(monday.minusDays(3), 10, 0), at(monday.minusDays(3), 11, 0));
        ReportScheduler scheduler = new ReportScheduler(reports, lock, 0);
        AtomicBoolean lockWasFree = new AtomicBoolean();
        when(ai.reportComment(any())).thenAnswer(inv -> {
            // AI 를 기다리는 사이에 다른 서버의 차례: 잠금을 잡을 수 있고, 할 일은 없어요
            lockWasFree.set(CompletableFuture
                    .supplyAsync(() -> lock.runIfFree(ClusterLock.Job.WEEKLY_REPORT, () -> { })).get(5, TimeUnit.SECONDS));
            ReflectionTestUtils.invokeMethod(scheduler, "run");
            return new ReportDtos.AiCommentResult("잘했어요", null);
        });

        ReflectionTestUtils.invokeMethod(scheduler, "run");

        assertThat(lockWasFree).isTrue();
        verify(ai, times(1)).reportComment(any());
        assertThat(jdbc.queryForObject("select content->>'aiComment' from weekly_reports where team_id = ?",
                String.class, team)).isEqualTo("잘했어요");
        // 다른 내용은 그대로예요
        assertThat(jdbc.queryForObject("select content->'summary'->>'done' from weekly_reports where team_id = ?",
                String.class, team)).isEqualTo("1");
    }

    // ── 캘린더 ─────────────────────────────────────────

    private List<CalendarDtos.Item> on(LocalDate day) {
        return calendar.findBetween(team, day, day);
    }

    private void meeting(String title, OffsetDateTime scheduled, OffsetDateTime started, OffsetDateTime ended) {
        jdbc.update("insert into meetings (team_id, title, scheduled_at, started_at, ended_at, created_by) values (?, ?, ?, ?, ?, ?)",
                team, title, scheduled, started, ended, me);
    }

    private void event(String title, OffsetDateTime starts, OffsetDateTime ends) {
        jdbc.update("insert into calendar_events (team_id, title, type, starts_at, ends_at, created_by) values (?, ?, 'ETC', ?, ?, ?)",
                team, title, starts, ends, me);
    }

    @Test
    void 예약보다_일찍_끝난_회의는_실제_시간에_보여요() {
        LocalDate d1 = LocalDate.of(2026, 12, 1);
        LocalDate d2 = d1.plusDays(1);
        meeting("일찍 끝남", at(d2, 10, 0), at(d1, 15, 0), at(d1, 16, 0));
        meeting("안 끝남", at(d2, 14, 0), null, null);

        assertThat(on(d1)).singleElement().satisfies(i -> {
            assertThat(i.startsAt().toInstant()).isEqualTo(at(d1, 15, 0).toInstant());
            assertThat(i.endsAt().toInstant()).isEqualTo(at(d1, 16, 0).toInstant());
            assertThat(i.createdByName()).isEqualTo("별명");
        });
        assertThat(on(d2)).singleElement().satisfies(i -> {
            assertThat(i.title()).isEqualTo("안 끝남");
            assertThat(i.endsAt().toInstant()).isEqualTo(at(d2, 15, 0).toInstant());
        });
    }

    @Test
    void 자정에_끝난_일정은_다음_날에_안_보이고_길이_0_일정은_그날에_보여요() {
        LocalDate d1 = LocalDate.of(2026, 12, 1);
        LocalDate d2 = d1.plusDays(1);
        event("자정까지", at(d1, 22, 0), at(d2, 0, 0));
        event("0시 정각", at(d2, 0, 0), at(d2, 0, 0));

        assertThat(on(d1)).extracting(CalendarDtos.Item::title).containsExactly("자정까지");
        assertThat(on(d2)).extracting(CalendarDtos.Item::title).containsExactly("0시 정각");
        assertThat(on(d2).get(0).createdByName()).isEqualTo("별명");
    }

    // ── 방해 금지 ─────────────────────────────────────────

    private Settings quiet(LocalTime start, LocalTime end) {
        return new Settings(List.of(), new QuietHoursSetting(true, start, end, Set.of(DayOfWeek.MONDAY), true));
    }

    @Test
    void 방해_금지_시각은_분_단위로_저장하고_그대로_읽어요() {
        Settings saved = settings.update(me, com.orbit.notification.NotificationType.Area.ORBIT, quiet(LocalTime.of(23, 0, 30), LocalTime.of(7, 15, 59)));

        assertThat(saved.quietHours().start()).isEqualTo(LocalTime.of(23, 0));
        assertThat(saved.quietHours().end()).isEqualTo(LocalTime.of(7, 15));
        assertThatThrownBy(() -> settings.update(me, com.orbit.notification.NotificationType.Area.ORBIT, quiet(LocalTime.of(8, 0, 1), LocalTime.of(8, 0, 59))))
                .isInstanceOf(BusinessException.class).hasMessage("방해 금지 시작과 끝 시각이 같아요");
    }
}

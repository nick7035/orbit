package com.orbit.meeting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.orbit.chat.ChatService;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.meeting.MeetingDtos.MeetingEvent;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;

/**
 * 겹쳐서 들어온 요청을 진짜 DB 로 확인해요. 앞 요청을 회의를 잠근 직후에 멈춰 두고 뒤 요청을 보내요.
 * 잠금이 없으면 뒤 요청이 그 사이에 끝나 버려서 실패해요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.ai.stt.worker=false", "orbit.ai.minutes.worker=false", "orbit.meeting.presence.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret"
})
class MeetingConcurrencyDbTest {

    private static final String PAUSED = "paused-request";

    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired MeetingService service;
    @Autowired ChatService chat;
    @MockitoSpyBean TeamLookup teams;
    @MockitoSpyBean NotificationService notifications;
    @MockitoSpyBean RealtimeRelay realtime;

    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void 끄기() {
        pool.shutdownNow();
    }

    record Outcome(Throwable first, Throwable second) {
    }

    /** first 를 두 번째 팀원 확인(= 회의를 잠근 직후)에서 멈추고 second 를 보낸 뒤, 둘 다 끝낸 결과 */
    private Outcome overlap(Runnable first, Runnable second) throws Exception {
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicInteger checks = new AtomicInteger();
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (PAUSED.equals(Thread.currentThread().getName()) && checks.incrementAndGet() == 2) {
                reached.countDown();
                resume.await(20, TimeUnit.SECONDS);
            }
            return result;
        }).when(teams).requireMember(anyLong(), anyLong());

        CompletableFuture<Throwable> a = new CompletableFuture<>();
        new Thread(() -> a.complete(run(first)), PAUSED).start();
        assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Throwable> b = CompletableFuture.supplyAsync(() -> run(second), pool);
        try {
            b.get(1, TimeUnit.SECONDS); // 잠겨 있으면 여기서는 안 끝나요
        } catch (TimeoutException expected) {
            // 기다리는 중
        }
        resume.countDown();
        return new Outcome(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
    }

    private static Throwable run(Runnable task) {
        try {
            task.run();
            return null;
        } catch (Throwable e) {
            return e;
        }
    }

    private long user(String name) {
        return jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', ?) returning id",
                Long.class, "mc-" + System.nanoTime() + "@test.local", name);
    }

    private long team(long leader, long... members) {
        long team = jdbc.queryForObject("insert into teams (name, template) values ('동시팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, leader);
        for (long member : members) {
            jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", team, member);
        }
        return team;
    }

    private long meeting(long team, long creator, boolean started) {
        return jdbc.queryForObject("insert into meetings (team_id, title, scheduled_at, started_at, created_by) "
                + "values (?, '겹치는 회의', now(), " + (started ? "now()" : "null") + ", ?) returning id",
                Long.class, team, creator);
    }

    private long openRows(long meeting) {
        return jdbc.queryForObject("select count(*) from meeting_participants where meeting_id = ? and left_at is null",
                Long.class, meeting);
    }

    private boolean ended(long meeting) {
        return jdbc.queryForObject("select ended_at is not null from meetings where id = ?", Boolean.class, meeting);
    }

    private static void assertStatus(Throwable error, HttpStatus status) {
        assertThat(error).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(status));
    }

    @Test
    void 입장과_종료가_겹쳐도_끝난_회의에_아무도_남지_않아요() throws Exception {
        long leader = user("팀장"), member = user("팀원");
        long meeting = meeting(team(leader, member), leader, true);

        Outcome outcome = overlap(() -> service.join(meeting, member), () -> service.end(meeting, leader));

        assertThat(outcome.first()).isNull();
        assertThat(outcome.second()).isNull();
        assertThat(ended(meeting)).isTrue();
        assertThat(openRows(meeting)).isZero();
    }

    @Test
    void 입장이_먼저면_취소는_409() throws Exception {
        long leader = user("팀장"), member = user("팀원");
        long meeting = meeting(team(leader, member), leader, false);

        Outcome outcome = overlap(() -> service.join(meeting, member), () -> service.cancel(meeting, leader));

        assertThat(outcome.first()).isNull();
        assertStatus(outcome.second(), HttpStatus.CONFLICT);
        assertThat(openRows(meeting)).isEqualTo(1);
    }

    @Test
    void 취소가_먼저면_입장은_404() throws Exception {
        long leader = user("팀장"), member = user("팀원");
        long meeting = meeting(team(leader, member), leader, false);

        Outcome outcome = overlap(() -> service.cancel(meeting, leader), () -> service.join(meeting, member));

        assertThat(outcome.first()).isNull();
        assertStatus(outcome.second(), HttpStatus.NOT_FOUND);
    }

    @Test
    void 마지막_퇴장과_입장이_겹쳐도_회의가_끝나지_않아요() throws Exception {
        long leader = user("팀장"), member = user("팀원");
        long meeting = meeting(team(leader, member), leader, true);
        jdbc.update("insert into meeting_participants (meeting_id, user_id) values (?, ?)", meeting, leader);

        Outcome outcome = overlap(() -> service.join(meeting, member), () -> service.leave(meeting, leader, null));

        assertThat(outcome.first()).isNull();
        assertThat(outcome.second()).isNull();
        assertThat(ended(meeting)).isFalse();
        assertThat(openRows(meeting)).isEqualTo(1);
    }

    @Test
    void 다른_탭으로_새로_들어온_참여는_옛_탭이_나가도_그대로예요() {
        long leader = user("팀장");
        long meeting = meeting(team(leader), leader, false);
        long oldTab = service.join(meeting, leader).participationId();
        long newTab = service.join(meeting, leader).participationId();

        service.leave(meeting, leader, oldTab);
        assertThat(ended(meeting)).isFalse();
        assertThat(openRows(meeting)).isEqualTo(1);

        service.leave(meeting, leader, newTab);
        assertThat(ended(meeting)).isTrue();
    }

    @Test
    void 첫_입장_둘이_겹쳐도_시작_알림은_한_번이에요() throws Exception {
        long leader = user("팀장"), member = user("팀원");
        long team = team(leader, member);
        long meeting = meeting(team, leader, false);

        Outcome outcome = overlap(() -> service.join(meeting, member), () -> service.join(meeting, leader));

        assertThat(outcome.first()).isNull();
        assertThat(outcome.second()).isNull();
        verify(notifications, times(1)).send(argThat((Notice n) -> n != null && n.teamId() == team), anyCollection());
    }

    @Test
    void 추방과_입장이_겹쳐도_회의에_남지_않아요() throws Exception {
        long leader = user("팀장"), member = user("팀원");
        long team = team(leader, member);
        long meeting = meeting(team, leader, true);
        jdbc.update("insert into meeting_participants (meeting_id, user_id) values (?, ?)", meeting, leader);

        Outcome outcome = overlap(() -> service.join(meeting, member), () -> {
            jdbc.update("delete from team_members where team_id = ? and user_id = ?", team, member);
            service.removeFromTeamMeetings(team, member);
        });

        assertThat(outcome.first()).isNull();
        assertThat(outcome.second()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from meeting_participants "
                + "where meeting_id = ? and user_id = ? and left_at is null", Long.class, meeting, member)).isZero();
    }

    @Test
    void 팀에서_내보낸_사람의_회의_화면에도_알려요() {
        long leader = user("팀장"), member = user("팀원");
        long team = team(leader, member);
        long meeting = meeting(team, leader, true);
        service.join(meeting, leader);
        service.join(meeting, member);
        org.mockito.Mockito.clearInvocations(realtime);

        jdbc.update("delete from team_members where team_id = ? and user_id = ?", team, member);
        service.removeFromTeamMeetings(team, member);

        verify(realtime).toUser(org.mockito.ArgumentMatchers.eq(member), org.mockito.ArgumentMatchers.anyString(),
                argThat(e -> ((MeetingEvent) e).event().equals("MEETING_CHANGED")));
    }

    @Test
    void 기본_방을_동시에_만들어도_하나예요() throws Exception {
        long leader = user("팀장");
        long team = team(leader);
        CompletableFuture<Throwable> a;
        CompletableFuture<Throwable> b;
        // 팀 행을 잠가 두면 두 요청 모두 "방이 없어요"를 확인한 뒤에 멈춰요 (방 저장의 팀 참조 확인도 기다려요)
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement lock = holder.createStatement()) {
                lock.execute("select id from teams where id = " + team + " for update");
            }
            a = CompletableFuture.supplyAsync(() -> run(() -> chat.ensureDefaultRoom(team)), pool);
            b = CompletableFuture.supplyAsync(() -> run(() -> chat.ensureDefaultRoom(team)), pool);
            long deadline = System.currentTimeMillis() + 10_000;
            while (jdbc.queryForObject("select count(*) from pg_stat_activity "
                    + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class) < 2) {
                assertThat(System.currentTimeMillis()).isLessThan(deadline);
                Thread.sleep(50);
            }
            holder.commit();
        }

        assertThat(a.get(10, TimeUnit.SECONDS)).isNull();
        assertThat(b.get(10, TimeUnit.SECONDS)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from chat_rooms where team_id = ? and type = 'TEAM'",
                Long.class, team)).isEqualTo(1);
    }
}

package com.orbit.meeting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.NotificationService;

/** 회의 화면 신호(last_seen_at)와 남은 흔적 정리를 진짜 DB 로 확인해요 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.ai.stt.worker=false", "orbit.ai.minutes.worker=false", "orbit.meeting.presence.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret"
})
class MeetingSeenDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired NamedParameterJdbcTemplate named;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MeetingService service;
    @Autowired MeetingPresence presence;
    @Autowired TeamLookup teams;
    @Autowired NotificationService notifications;
    @MockitoSpyBean RealtimeRelay realtime;

    private long user() {
        return jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', '신호') returning id",
                Long.class, "ms-" + System.nanoTime() + "@test.local");
    }

    private long team(long... members) {
        long team = jdbc.queryForObject("insert into teams (name, template) values ('신호팀', 'DEV') returning id", Long.class);
        for (long member : members) {
            jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", team, member);
        }
        return team;
    }

    /** 시작한 지 minutes 분 된 회의 */
    private long meeting(long team, int minutes) {
        return jdbc.queryForObject("insert into meetings (team_id, title, started_at) "
                + "values (?, '신호 회의', now() - make_interval(mins => ?)) returning id", Long.class, team, minutes);
    }

    /** seenSecondsAgo 가 null 이면 신호를 받은 적이 없는 참여 */
    private void participant(long meeting, long user, int joinedMinutesAgo, Integer seenSecondsAgo) {
        jdbc.update("insert into meeting_participants (meeting_id, user_id, joined_at, last_seen_at) "
                + "values (?, ?, now() - make_interval(mins => ?), "
                + (seenSecondsAgo == null ? "null" : "now() - make_interval(secs => " + seenSecondsAgo + ")") + ")",
                meeting, user, joinedMinutesAgo);
    }

    private boolean open(long meeting, long user) {
        return jdbc.queryForObject("select count(*) > 0 from meeting_participants "
                + "where meeting_id = ? and user_id = ? and left_at is null", Boolean.class, meeting, user);
    }

    private boolean check(String condition, long meeting) {
        return jdbc.queryForObject("select " + condition + " from meetings m where m.id = ?", Boolean.class, meeting);
    }

    @Test
    void 신호가_150초_넘게_끊긴_참여만_내보내요() {
        long gone = user(), alive = user(), old = user();
        long meeting = meeting(team(gone, alive, old), 60);
        participant(meeting, gone, 60, 151);
        participant(meeting, alive, 60, 100);
        participant(meeting, old, 60, null); // 신호를 모르는 화면

        presence.sweep();

        assertThat(open(meeting, gone)).isFalse();
        assertThat(open(meeting, alive)).isTrue();
        assertThat(open(meeting, old)).isTrue();
        assertThat(check("ended_at is null", meeting)).isTrue();
    }

    @Test
    void 다른_서버가_그_사이_갱신했으면_내보내지_않아요() {
        long user = user();
        long meeting = meeting(team(user), 60);
        participant(meeting, user, 60, 300);
        List<MeetingService.Participant> found = service.unseenParticipants();
        assertThat(found).contains(new MeetingService.Participant(meeting, user));

        service.touch(meeting, user); // 목록을 만든 뒤에 다른 서버가 갱신
        service.removeUnseen(meeting, user);

        assertThat(open(meeting, user)).isTrue();
    }

    @Test
    void 팀에서_빠진_사람의_신호는_갱신하지_않아요() {
        long user = user();
        long team = team(user);
        long meeting = meeting(team, 60);
        participant(meeting, user, 60, 100);
        jdbc.update("delete from team_members where team_id = ?", team);

        service.touch(meeting, user);

        assertThat(jdbc.queryForObject("select last_seen_at < now() - interval '90 seconds' from meeting_participants "
                + "where meeting_id = ?", Boolean.class, meeting)).isTrue();
    }

    @Test
    void 여러_서버가_같이_정리해도_알림은_한_번이에요() {
        long gone = user(), watcher = user();
        long meeting = meeting(team(gone, watcher), 60);
        participant(meeting, gone, 60, 300);

        CompletableFuture.allOf(IntStream.range(0, 4)
                .mapToObj(i -> CompletableFuture.runAsync(() -> service.removeUnseen(meeting, gone)))
                .toArray(CompletableFuture[]::new)).join();

        assertThat(check("ended_at is not null", meeting)).isTrue();
        verify(realtime, times(1)).toUser(eq(watcher), any(), argThat(e -> e.toString().contains("MEETING_CHANGED")
                && e.toString().contains("meetingId=" + meeting)));
    }

    @Test
    void 예전_흔적을_정리해요() {
        long a = user(), b = user();
        long team = team(a, b);
        long stuck = meeting(team, 60 * 20); // 20시간 전에 시작해 13시간 된 참여가 남은 회의
        participant(stuck, a, 60 * 13, null);
        long left = meeting(team, 60); // 모두 나갔는데 안 끝난 회의
        participant(left, a, 60, null);
        jdbc.update("update meeting_participants set left_at = now() - interval '40 minutes' where meeting_id = ?", left);
        long nobody = meeting(team, 60); // 참여 기록이 없는 회의
        long fresh = meeting(team, 5); // 막 시작한 회의는 두어요
        long over = meeting(team, 60); // 끝났는데 열린 참여가 남은 회의
        participant(over, b, 50, null);
        jdbc.update("update meetings set ended_at = now() - interval '30 minutes' where id = ?", over);

        presence.sweep();

        assertThat(check("(select p.left_at = p.joined_at + interval '12 hours' from meeting_participants p "
                + "where p.meeting_id = m.id)", stuck)).isTrue();
        assertThat(check("m.ended_at = (select max(left_at) from meeting_participants p where p.meeting_id = m.id)",
                stuck)).isTrue();
        assertThat(check("m.ended_at = (select max(left_at) from meeting_participants p where p.meeting_id = m.id)",
                left)).isTrue();
        assertThat(check("m.ended_at = m.started_at", nobody)).isTrue();
        assertThat(check("m.ended_at is null", fresh)).isTrue();
        assertThat(check("(select p.left_at = m.ended_at from meeting_participants p where p.meeting_id = m.id)",
                over)).isTrue();
        verify(realtime, org.mockito.Mockito.atLeastOnce()).toUser(eq(a), any(),
                argThat(e -> e.toString().contains("meetingId=" + nobody)));
    }

    @Test
    void 칸이_없는_DB_에서도_입장과_퇴장이_돼요() {
        long user = user();
        long meeting = meeting(team(user), 1);
        TransactionTemplate tx = new TransactionTemplate(transactions);
        jdbc.execute("alter table meeting_participants drop column last_seen_at");
        try {
            MeetingService old = new MeetingService(jdbc, named, teams, realtime, notifications);
            assertThat(old.seenReady()).isFalse();

            tx.executeWithoutResult(s -> old.join(meeting, user));
            old.touch(meeting, user);
            assertThat(open(meeting, user)).isTrue();

            jdbc.update("update meeting_participants set joined_at = now() - interval '5 minutes' where meeting_id = ?", meeting);
            tx.executeWithoutResult(s -> old.removeFromActiveMeetings(user, java.time.Instant.now().minusSeconds(30)));
            assertThat(open(meeting, user)).isFalse();

            long second = meeting(team(user), 1);
            tx.executeWithoutResult(s -> old.join(second, user));
            tx.executeWithoutResult(s -> old.leave(second, user, null));
            assertThat(open(second, user)).isFalse();
        } finally {
            jdbc.execute("alter table meeting_participants add column if not exists last_seen_at timestamptz");
        }
    }
}

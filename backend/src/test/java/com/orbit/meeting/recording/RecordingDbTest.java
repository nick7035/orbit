package com.orbit.meeting.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ApiException;

/**
 * 녹음 조각 올리기를 진짜 DB·트랜잭션으로 확인해요.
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
class RecordingDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired MeetingRecordingService service;
    @Autowired RecordingRepository repo;
    @Autowired StorageService storage;
    @Autowired TransactionTemplate tx;

    long user;
    long meeting;
    long session;

    /** 1시간 전에 켜서 지금도 녹음 중인 회의 */
    @BeforeEach
    void setUp() {
        user = jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', '녹음') returning id",
                Long.class, "rec-" + System.nanoTime() + "@test.local");
        long team = jdbc.queryForObject("insert into teams (name, template) values ('녹음팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, user);
        meeting = jdbc.queryForObject("insert into meetings (team_id, title, started_at, created_by) "
                + "values (?, '회의', now() - interval '1 hour', ?) returning id", Long.class, team, user);
        jdbc.update("insert into meeting_participants (meeting_id, user_id, joined_at) "
                + "values (?, ?, now() - interval '1 hour')", meeting, user);
        session = jdbc.queryForObject("insert into meeting_recording_sessions (meeting_id, started_by, started_at) "
                + "values (?, ?, now() - interval '1 hour') returning id", Long.class, meeting, user);
    }

    void upload(String clientKey, long offsetMs) {
        service.addPart(meeting, session, user, clientKey, offsetMs, 60,
                new MockMultipartFile("file", "a.webm", "audio/webm", new byte[] {1, 2, 3}));
    }

    @Test
    void 저장이_롤백되면_음성_파일도_지워요() {
        String[] key = new String[1];
        tx.executeWithoutResult(status -> {
            upload("c1", 0);
            key[0] = jdbc.queryForObject("select storage_key from meeting_recordings where session_id = ?",
                    String.class, session);
            assertThat(storage.load(key[0]).exists()).isTrue();
            status.setRollbackOnly();
        });

        assertThat(repo.countParts(session, user)).isZero();
        assertThatThrownBy(() -> storage.load(key[0])).isInstanceOf(RuntimeException.class);
    }

    @Test
    void 같은_사람이_동시에_올려도_조각_상한을_넘지_않아요() throws Exception {
        for (int i = 0; i < MeetingRecordingService.MAX_PARTS - 1; i++) {
            repo.addPart(meeting, session, user, "old-" + i, 0, 1, "audio/webm", "none");
        }
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 첫 번째는 넣고 나서 저장을 끝내지 않은 채 기다려요
            Future<?> first = pool.submit(() -> tx.executeWithoutResult(status -> {
                upload("a", 0);
                inserted.countDown();
                await(commit);
            }));
            assertThat(inserted.await(20, TimeUnit.SECONDS)).isTrue();
            Future<?> second = pool.submit(() -> upload("b", 0));
            // 두 번째는 첫 번째가 끝날 때까지 기다려야 해요
            assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            commit.countDown();
            first.get(20, TimeUnit.SECONDS);
            assertThatThrownBy(() -> second.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class);
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(repo.countParts(session, user)).isEqualTo(MeetingRecordingService.MAX_PARTS);
    }

    @Test
    void 같은_조각이_상한_직전에_동시에_두_번_오면_늦은_쪽은_조용히_끝나요() throws Exception {
        for (int i = 0; i < MeetingRecordingService.MAX_PARTS - 1; i++) {
            repo.addPart(meeting, session, user, "old-" + i, 0, 1, "audio/webm", "none");
        }
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> tx.executeWithoutResult(status -> {
                upload("a", 0);
                inserted.countDown();
                await(commit);
            }));
            assertThat(inserted.await(20, TimeUnit.SECONDS)).isTrue();
            Future<?> second = pool.submit(() -> upload("a", 0));
            assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            commit.countDown();
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS); // 400 이 아니에요
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(repo.countParts(session, user)).isEqualTo(MeetingRecordingService.MAX_PARTS);
    }

    @Test
    void 끝난_회의에_늦게_시작된_녹음의_길이는_0이에요() {
        jdbc.update("update meetings set ended_at = (select started_at from meeting_recording_sessions where id = ?) "
                + "- interval '1 second' where id = ?", session, meeting);

        assertThat(repo.session(session).orElseThrow().elapsedMs()).isZero();
    }

    @Test
    void 끝난_녹음의_위치는_끝난_시각까지만_받아요() {
        // 1시간 전에 켜서 10분 뒤에 끈 녹음
        jdbc.update("update meeting_recording_sessions set ended_at = started_at + interval '10 minutes' where id = ?",
                session);

        assertThat(repo.session(session).orElseThrow().elapsedMs()).isEqualTo(600_000);
        upload("in", 600_000);
        assertThatThrownBy(() -> upload("out", 600_000 + 61_000)).isInstanceOf(ApiException.class);
    }

    @Test
    void 변환할_조각은_멈춘_때까지_남은_시간을_알아요() {
        upload("a", 540_000); // 켜고 9분 뒤에 시작한 조각
        long part = repo.parts(meeting).getFirst().id();
        assertThat(repo.job(part).orElseThrow().untilStopMs()).isNull(); // 아직 녹음 중

        jdbc.update("update meeting_recording_sessions set ended_at = started_at + interval '10 minutes' where id = ?",
                session);

        assertThat(repo.job(part).orElseThrow().untilStopMs()).isEqualTo(60_000);
    }

    @Test
    void 녹음을_안_끄고_회의가_끝났으면_회의가_끝난_시각까지예요() {
        jdbc.update("update meetings set ended_at = (select started_at from meeting_recording_sessions where id = ?) "
                + "+ interval '20 minutes' where id = ?", session, meeting);

        assertThat(repo.session(session).orElseThrow().elapsedMs()).isEqualTo(1_200_000);
        assertThatThrownBy(() -> upload("out", 1_200_000 + 61_000)).isInstanceOf(ApiException.class);
    }

    @Test
    void 가져갈_때_실제_시도_횟수를_돌려줘요() {
        long part = repo.addPart(meeting, session, user, "c1", 0, 1, "audio/webm", "none").orElseThrow();

        assertThat(repo.claim(part)).contains(1);
        assertThat(repo.claim(part)).isEmpty(); // 이미 변환 중
        repo.fail(part, "실패", true);
        assertThat(repo.claim(part)).contains(2);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

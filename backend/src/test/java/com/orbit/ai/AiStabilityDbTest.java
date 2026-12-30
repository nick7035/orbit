package com.orbit.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.meeting.minutes.MinutesRepository;
import com.orbit.meeting.minutes.MinutesRepository.ChatLine;
import com.orbit.meeting.recording.RecordingRepository;

/**
 * AI 연동에서 SQL 이 바뀐 곳을 진짜 PostgreSQL 로 확인해요:
 * 파일 요약 postpone·findJobForUpdate, 회의 녹음 postpone, 회의록 채팅 읽기(chatMessages).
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
class AiStabilityDbTest {

    static final String MISSING = "파일을 읽을 수 있는 서버가 없어요";
    static final Duration WAIT = Duration.ofMinutes(30);

    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired FileAiRepository files;
    @Autowired RecordingRepository recordings;
    @Autowired MinutesRepository minutes;

    // ── 준비 ──

    long user() {
        return jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', 'AI테스트') returning id",
                Long.class, "ai-" + System.nanoTime() + "@test.local");
    }

    long team(long leader) {
        long team = jdbc.queryForObject("insert into teams (name, template) values (?, 'DEV') returning id", Long.class,
                "AI팀" + System.nanoTime());
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, leader);
        return team;
    }

    /** {파일 id, 버전 id}. 요약 대기(PENDING) 상태 */
    long[] pendingFile() {
        long u = user();
        long team = team(u);
        long file = jdbc.queryForObject("insert into files (team_id, name) values (?, 'a.md') returning id", Long.class, team);
        long version = jdbc.queryForObject("""
                insert into file_versions (file_id, version_no, storage_key, size_bytes) values (?, 1, 'k', 10)
                returning id""", Long.class, file);
        jdbc.update("update files set current_version_id = ?, ai_status = 'PENDING', ai_attempts = 0 where id = ?",
                version, file);
        return new long[] {file, version};
    }

    FileAiRepository.Job job(long file, long version, String key) {
        return new FileAiRepository.Job(file, 0, "a.md", version, key, 10, "PENDING", 0, null, false);
    }

    /** 지금부터 몇 초 전인지 */
    double ageOf(String sql, long id) {
        return jdbc.queryForObject("select extract(epoch from now() - (" + sql + "))::float8", Double.class, id);
    }

    String text(String sql, long id) {
        return jdbc.queryForObject(sql, String.class, id);
    }

    // ── 같은 내용 다시 올리기 ──

    @Test
    void 내용이_같은_새_버전은_있던_요약을_쓰고_다른_내용이면_새로_요약해요() {
        long[] f = pendingFile();
        long team = jdbc.queryForObject("select team_id from files where id = ?", Long.class, f[0]);
        jdbc.update("update file_versions set content_hash = 'same' where id = ?", f[1]);
        jdbc.update("update files set ai_status = 'DONE', ai_summary = '요약', ai_tags = '[\"발표\"]'::jsonb, ai_version_id = ? where id = ?",
                f[1], f[0]);
        String add = "insert into file_versions (file_id, version_no, storage_key, size_bytes, content_hash) values (?, ?, 'k', 10, ?) returning id";
        long same = jdbc.queryForObject(add, Long.class, f[0], 2, "same");
        long other = jdbc.queryForObject(add, Long.class, f[0], 3, "other");

        assertThat(files.reuseSameContent(team, f[0], other)).isFalse();
        assertThat(files.reuseSameContent(team, f[0], same)).isTrue();
        assertThat(jdbc.queryForObject("select ai_version_id from files where id = ? and ai_status = 'DONE' and ai_summary = '요약'",
                Long.class, f[0])).isEqualTo(same);

        // 다른 팀의 요약은 가져오지 않아요
        long[] g = pendingFile();
        jdbc.update("update file_versions set content_hash = 'same' where id = ?", g[1]);
        assertThat(files.reuseSameContent(jdbc.queryForObject("select team_id from files where id = ?", Long.class, g[0]),
                g[0], g[1])).isFalse();
    }

    // ── 파일 요약 postpone ──

    @Test
    void 파일_postpone_은_같은_버전이라도_그사이_고친_글의_요약은_미루지_않는다() {
        long[] f = pendingFile();
        jdbc.update("update file_versions set storage_key = 'k2' where id = ?", f[1]);

        assertThat(files.postpone(job(f[0], f[1], "k"), MISSING, WAIT)).isFalse();
        assertThat(text("select ai_error from files where id = ?", f[0])).isNull();
    }

    @Test
    void 파일_postpone_은_처음엔_시계를_시작하고_시간_안에는_시계를_그대로_두고_넘으면_FAILED() {
        long[] f = pendingFile();
        long file = f[0];
        jdbc.update("update files set ai_updated_at = now() - interval '5 hours' where id = ?", file);

        // 처음 못 읽음: 문구를 넣고 시계(ai_updated_at)를 지금으로
        assertThat(files.postpone(job(file, f[1], "k"), MISSING, WAIT)).isFalse();
        assertThat(text("select ai_error from files where id = ?", file)).isEqualTo(MISSING);
        assertThat(ageOf("select ai_updated_at from files where id = ?", file)).isLessThan(60);
        assertThat(ageOf("select ai_started_at from files where id = ?", file)).isLessThan(60);
        assertThat(text("select ai_status from files where id = ?", file)).isEqualTo("PENDING");

        // 같은 문구로 다시, 시간 안: 시계는 그대로 (차례만 뒤로)
        jdbc.update("update files set ai_updated_at = now() - interval '10 minutes', "
                + "ai_started_at = now() - interval '1 hour' where id = ?", file);
        assertThat(files.postpone(job(file, f[1], "k"), MISSING, WAIT)).isFalse();
        assertThat(ageOf("select ai_updated_at from files where id = ?", file)).isBetween(590.0, 700.0);
        assertThat(ageOf("select ai_started_at from files where id = ?", file)).isLessThan(60);
        assertThat(text("select ai_status from files where id = ?", file)).isEqualTo("PENDING");

        // 30분을 넘기면 FAILED
        jdbc.update("update files set ai_updated_at = now() - interval '31 minutes' where id = ?", file);
        assertThat(files.postpone(job(file, f[1], "k"), MISSING, WAIT)).isTrue();
        assertThat(text("select ai_status from files where id = ?", file)).isEqualTo("FAILED");
        assertThat(text("select ai_error from files where id = ?", file)).isEqualTo(MISSING);
        assertThat(ageOf("select ai_updated_at from files where id = ?", file)).isLessThan(60);

        // 이미 FAILED 면 더 건드리지 않아요
        jdbc.update("update files set ai_updated_at = now() - interval '2 hours' where id = ?", file);
        assertThat(files.postpone(job(file, f[1], "k"), MISSING, WAIT)).isFalse();
        assertThat(ageOf("select ai_updated_at from files where id = ?", file)).isGreaterThan(7000);
    }

    @Test
    void 파일_postpone_은_다른_문구_이면_시계를_새로_시작하고_다시_요약하면_처음부터() {
        long[] f = pendingFile();
        long file = f[0];
        jdbc.update("update files set ai_error = '일시 오류', ai_updated_at = now() - interval '2 hours' where id = ?", file);

        assertThat(files.postpone(job(file, f[1], "k"), MISSING, WAIT)).isFalse(); // 오래된 시계여도 다른 문구면 FAILED 가 아니에요
        assertThat(text("select ai_status from files where id = ?", file)).isEqualTo("PENDING");
        assertThat(ageOf("select ai_updated_at from files where id = ?", file)).isLessThan(60);

        // 다시 요약(markPending)이 문구를 지우면 시계도 다시 시작해요
        jdbc.update("update files set ai_updated_at = now() - interval '2 hours' where id = ?", file);
        files.markPending(file);
        assertThat(files.postpone(job(file, f[1], "k"), MISSING, WAIT)).isFalse();
        assertThat(ageOf("select ai_updated_at from files where id = ?", file)).isLessThan(60);
    }

    @Test
    void 파일_postpone_은_새_버전이나_휴지통이나_대기가_아니면_아무것도_안_바꿔요() {
        long[] f = pendingFile();
        long file = f[0];
        jdbc.update("update files set ai_error = ?, ai_updated_at = now() - interval '2 hours' where id = ?", MISSING, file);

        assertThat(files.postpone(job(file, f[1] + 999, "k"), MISSING, WAIT)).isFalse(); // 그 사이 새 버전이 올라왔어요
        assertThat(text("select ai_status from files where id = ?", file)).isEqualTo("PENDING");

        jdbc.update("update files set deleted_at = now() where id = ?", file);
        assertThat(files.postpone(job(file, f[1], "k"), MISSING, WAIT)).isFalse();
        assertThat(text("select ai_status from files where id = ?", file)).isEqualTo("PENDING");

        jdbc.update("update files set deleted_at = null, ai_status = 'RUNNING' where id = ?", file);
        assertThat(files.postpone(job(file, f[1], "k"), MISSING, WAIT)).isFalse();
        assertThat(text("select ai_status from files where id = ?", file)).isEqualTo("RUNNING");
        assertThat(ageOf("select ai_updated_at from files where id = ?", file)).isGreaterThan(7000);
    }

    // ── findJobForUpdate: 두 트랜잭션이 실제로 기다리는지 ──

    @Test
    void findJobForUpdate_는_다른_트랜잭션이_잠근_동안_기다렸다가_바뀐_상태를_본다() throws Exception {
        long[] f = pendingFile();
        long file = f[0];
        jdbc.update("update files set ai_status = null where id = ?", file);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        CountDownLatch locked = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> holder = pool.submit(() -> tx.executeWithoutResult(status -> {
                assertThat(files.findJobForUpdate(file)).isPresent();
                locked.countDown();
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                files.markPending(file); // 먼저 누른 쪽이 대기 표시를 하고 커밋해요
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            // 잠그지 않는 findJob(워커용)은 기다리지 않아요
            long t0 = System.nanoTime();
            assertThat(files.findJob(file)).isPresent();
            assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofMillis(1000));

            // 잠그는 쪽은 앞 트랜잭션이 끝날 때까지 기다리고, 끝난 뒤의 상태(PENDING)를 봐요
            long t1 = System.nanoTime();
            FileAiRepository.Job job = tx.execute(status -> files.findJobForUpdate(file).orElseThrow());
            Duration waited = Duration.ofNanos(System.nanoTime() - t1);

            assertThat(waited).isGreaterThan(Duration.ofMillis(800));
            assertThat(job.status()).isEqualTo("PENDING");
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    // ── 회의 녹음 postpone ──

    /** 녹음 조각 하나 (PENDING). {조각 id} */
    long pendingPart() {
        long u = user();
        long team = team(u);
        long room = jdbc.queryForObject("insert into chat_rooms (team_id, type, name) values (?, 'MEETING', '회의') returning id",
                Long.class, team);
        long meeting = jdbc.queryForObject("""
                insert into meetings (team_id, room_id, title, scheduled_at, started_at, created_by)
                values (?, ?, '회의', now(), now(), ?) returning id""", Long.class, team, room, u);
        long session = jdbc.queryForObject("insert into meeting_recording_sessions (meeting_id, started_by) values (?, ?) returning id",
                Long.class, meeting, u);
        return jdbc.queryForObject("""
                insert into meeting_recordings (meeting_id, storage_key, session_id, user_id, client_key, offset_ms, status)
                values (?, 'k', ?, ?, 'c1', 0, 'PENDING') returning id""", Long.class, meeting, session, u);
    }

    @Test
    void 녹음_postpone_은_처음엔_시계를_시작하고_시간_안에는_그대로_두고_넘으면_FAILED() {
        long part = pendingPart();
        jdbc.update("update meeting_recordings set updated_at = now() - interval '5 hours', "
                + "claimed_at = now() - interval '1 hour' where id = ?", part);

        assertThat(recordings.postpone(part, MISSING, WAIT)).isFalse();
        assertThat(text("select error from meeting_recordings where id = ?", part)).isEqualTo(MISSING);
        assertThat(ageOf("select updated_at from meeting_recordings where id = ?", part)).isLessThan(60);
        assertThat(ageOf("select claimed_at from meeting_recordings where id = ?", part)).isLessThan(60);

        jdbc.update("update meeting_recordings set updated_at = now() - interval '10 minutes', "
                + "claimed_at = now() - interval '1 hour' where id = ?", part);
        assertThat(recordings.postpone(part, MISSING, WAIT)).isFalse();
        assertThat(ageOf("select updated_at from meeting_recordings where id = ?", part)).isBetween(590.0, 700.0);
        assertThat(ageOf("select claimed_at from meeting_recordings where id = ?", part)).isLessThan(60);
        assertThat(text("select status from meeting_recordings where id = ?", part)).isEqualTo("PENDING");

        jdbc.update("update meeting_recordings set updated_at = now() - interval '31 minutes' where id = ?", part);
        assertThat(recordings.postpone(part, MISSING, WAIT)).isTrue();
        assertThat(text("select status from meeting_recordings where id = ?", part)).isEqualTo("FAILED");
        assertThat(ageOf("select updated_at from meeting_recordings where id = ?", part)).isLessThan(60);

        // 사용자가 "다시 변환"(retryFailed)을 누르면 error 가 지워져서 시계가 다시 시작돼요
        long meeting = jdbc.queryForObject("select meeting_id from meeting_recordings where id = ?", Long.class, part);
        assertThat(recordings.retryFailed(meeting)).isEqualTo(1);
        assertThat(text("select coalesce(error, 'null') from meeting_recordings where id = ?", part)).isEqualTo("null");
        jdbc.update("update meeting_recordings set updated_at = now() - interval '2 hours' where id = ?", part);
        assertThat(recordings.postpone(part, MISSING, WAIT)).isFalse();
        assertThat(ageOf("select updated_at from meeting_recordings where id = ?", part)).isLessThan(60);
    }

    @Test
    void 녹음_postpone_은_다른_문구면_시계를_새로_시작하고_대기가_아니면_안_바꿔요() {
        long part = pendingPart();
        jdbc.update("update meeting_recordings set error = '못 읽어요', updated_at = now() - interval '2 hours' where id = ?", part);

        assertThat(recordings.postpone(part, MISSING, WAIT)).isFalse();
        assertThat(text("select status from meeting_recordings where id = ?", part)).isEqualTo("PENDING");
        assertThat(ageOf("select updated_at from meeting_recordings where id = ?", part)).isLessThan(60);

        jdbc.update("update meeting_recordings set status = 'RUNNING', updated_at = now() - interval '2 hours' where id = ?", part);
        assertThat(recordings.postpone(part, MISSING, WAIT)).isFalse();
        assertThat(text("select status from meeting_recordings where id = ?", part)).isEqualTo("RUNNING");
        assertThat(ageOf("select updated_at from meeting_recordings where id = ?", part)).isGreaterThan(7000);
    }

    // ── 회의록 채팅 읽기 ──

    @Test
    void 회의록_채팅은_시작_시각_이후만_읽고_시작_전_글이_상한을_차지하지_않아요() {
        long u = user();
        long team = team(u);
        long room = jdbc.queryForObject("insert into chat_rooms (team_id, type, name) values (?, 'MEETING', '회의') returning id",
                Long.class, team);
        OffsetDateTime start = jdbc.queryForObject("select date_trunc('second', now())", OffsetDateTime.class);
        for (int i = 0; i < 4; i++) { // 시작 전 글 4개
            insertChat(room, u, "TEXT", "전" + i, start.minusMinutes(60 - i), false);
        }
        insertChat(room, u, "TEXT", "딱 시작", start, false);
        insertChat(room, u, "SYSTEM", "입장했어요", start.plusMinutes(1), false);
        insertChat(room, u, "TEXT", "지운 글", start.plusMinutes(2), true);
        insertChat(room, u, "TEXT", "후1", start.plusMinutes(3), false);
        insertChat(room, u, "TEXT", "후2", start.plusMinutes(4), false);

        List<ChatLine> after = minutes.chatMessages(room, start, 2);
        assertThat(after).extracting(ChatLine::content).containsExactly("딱 시작", "후1"); // 전 4개가 상한을 먹지 않아요

        assertThat(minutes.chatMessages(room, start, 500)).extracting(ChatLine::content)
                .containsExactly("딱 시작", "후1", "후2");
        assertThat(minutes.chatMessages(room, null, 500)).extracting(ChatLine::content)
                .containsExactly("전0", "전1", "전2", "전3", "딱 시작", "후1", "후2");
    }

    void insertChat(long room, long sender, String type, String content, OffsetDateTime at, boolean deleted) {
        jdbc.update("insert into chat_messages (room_id, sender_id, type, content, created_at, deleted_at) "
                + "values (?, ?, ?, ?, ?, " + (deleted ? "now()" : "null") + ")", room, sender, type, content, at);
    }
}

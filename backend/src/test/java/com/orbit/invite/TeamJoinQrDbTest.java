package com.orbit.invite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.invite.InviteDtos.Membership;
import com.orbit.invite.TeamJoinQrDtos.CreatedResponse;
import com.orbit.invite.TeamJoinQrDtos.JoinResponse;
import com.orbit.invite.TeamJoinQrDtos.JoinedMember;
import com.orbit.invite.TeamJoinQrDtos.PreviewResponse;
import com.orbit.invite.TeamJoinQrDtos.State;
import com.orbit.team.TeamMemberService;
import com.orbit.team.TeamService;
import com.orbit.user.leave.AccountLeaveDtos.Reason;
import com.orbit.user.leave.AccountLeaveDtos.Request;
import com.orbit.user.leave.AccountLeaveService;

/** 팀 가입 QR (설계 8장). ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
@Import(TeamJoinQrDbTest.Config.class)
@Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class TeamJoinQrDbTest {

    private static final String PASSWORD = "qr-test-1";

    /** 지금 시각을 테스트가 정할 수 있는 시계 */
    static class TestClock extends Clock {
        volatile Instant fixed;

        @Override
        public Instant instant() {
            return fixed == null ? Instant.now() : fixed;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.ofHours(9);
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired TeamJoinQrService qrs;
    @Autowired JoinRequestService requests;
    @Autowired TeamMemberService members;
    @Autowired TeamService teams;
    @Autowired AccountLeaveService leaving;
    @Autowired PasswordEncoder encoder;
    @Autowired UserTokens tokens;
    @Autowired TestClock clock;
    @Value("${local.server.port}") int port;

    private final ExecutorService pool = Executors.newCachedThreadPool();
    private long leader;
    private long manager;
    private long member;
    private long joiner;
    private long team;

    @BeforeEach
    void setUp() {
        leader = user("팀장");
        manager = user("관리자");
        member = user("팀원");
        joiner = user("새사람");
        team = team();
        add(team, manager, "MANAGER");
        add(team, member, "MEMBER");
    }

    @AfterEach
    void stop() {
        clock.fixed = null;
        pool.shutdownNow();
    }

    // ── 도우미 ──────────────────────────────────────

    private long user(String name) {
        return jdbc.queryForObject("insert into users (email, name, password_hash) values (?, ?, ?) returning id",
                Long.class, UUID.randomUUID() + "@x.com", name, encoder.encode(PASSWORD));
    }

    private long team() {
        long id = jdbc.queryForObject("""
                insert into teams (name, template, created_by, slug) values ('QR 팀', 'DEV', ?, ?) returning id""",
                Long.class, leader, "qr-" + UUID.randomUUID().toString().substring(0, 12));
        add(id, leader, "LEADER");
        return id;
    }

    private void add(long teamId, long userId, String role) {
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, ?)", teamId, userId, role);
    }

    private String make(long by) {
        return qrs.create(team, by).token();
    }

    private String role(long userId) {
        return jdbc.queryForList("select role from team_members where team_id = ? and user_id = ?", String.class,
                team, userId).stream().findFirst().orElse(null);
    }

    private int count(String from, Object... args) {
        return jdbc.queryForObject("select count(*) from " + from, Integer.class, args);
    }

    private int joinedLogs(long userId) {
        return count("team_member_logs where team_id = ? and target_id = ? and action = 'JOINED'", team, userId);
    }

    private int pending(long userId) {
        return count("team_join_requests where team_id = ? and user_id = ? and status = 'PENDING'", team, userId);
    }

    private static ErrorCode code(Throwable e) {
        return e instanceof BusinessException b ? b.getErrorCode() : null;
    }

    private static void assertFails(Runnable task, ErrorCode expected) {
        assertThatThrownBy(task::run).extracting(TeamJoinQrDbTest::code).isEqualTo(expected);
    }

    private PreviewResponse preview(String token, Long userId) {
        return qrs.preview(token, userId, "192.0.2." + UUID.randomUUID());
    }

    private long workspace() {
        long profile = jdbc.queryForObject("""
                insert into market_profiles (owner_type, user_id, headline, bio, is_public)
                values ('USER', ?, '소개', '자세한 소개', true) returning id""", Long.class, user("작업자"));
        return jdbc.queryForObject("""
                insert into contracts (client_id, profile_id, source, total_amount, status, title, pay_mode, workspace_team_id)
                values (?, ?, 'QUOTE', 100000, 'CANCELLED', '로고', 'ESCROW', ?) returning id""",
                Long.class, user("의뢰인"), profile, team);
    }

    private HttpResponse<String> http(String method, String path, Long userId, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (userId != null) {
            request.header("Authorization", "Bearer " + tokens.issue(userId).value());
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    // ── 권한 ────────────────────────────────────────

    @Test
    void 팀장과_관리자만_만들고_끄고_들어온_사람을_봐요() {
        String since = OffsetDateTime.now().toString();
        for (long who : List.of(leader, manager)) {
            assertThat(make(who)).hasSize(43);
            qrs.joined(team, who, since, null);
            qrs.revoke(team, who);
            qrs.revoke(team, who); // 켜진 것이 없어도 성공
        }
        for (Runnable task : actions(team, member, since)) {
            assertFails(task, ErrorCode.MANAGER_ONLY);
        }
        for (Runnable task : actions(team, joiner, since)) {
            assertFails(task, ErrorCode.NOT_TEAM_MEMBER);
        }
    }

    private List<Runnable> actions(long teamId, long who, String since) {
        return List.of(() -> qrs.create(teamId, who), () -> qrs.revoke(teamId, who),
                () -> qrs.joined(teamId, who, since, null));
    }

    @Test
    void 개인_공간은_없는_팀과_같아요() {
        long personal = jdbc.queryForObject("""
                insert into teams (name, template, created_by, slug, personal) values ('개인', 'DEV', ?, ?, true)
                returning id""", Long.class, leader, "me-" + UUID.randomUUID().toString().substring(0, 12));
        add(personal, leader, "LEADER");
        for (Runnable task : actions(personal, leader, OffsetDateTime.now().toString())) {
            assertFails(task, ErrorCode.TEAM_NOT_FOUND);
        }
    }

    @Test
    void 보관한_팀과_외주_작업공간은_만들_수_없어요() {
        jdbc.update("update teams set archived_at = now() where id = ?", team);
        assertFails(() -> make(leader), ErrorCode.TEAM_ARCHIVED_NO_QR);
        jdbc.update("update teams set archived_at = null where id = ?", team);
        long contract = workspace();
        try {
            assertFails(() -> make(leader), ErrorCode.WORKSPACE_NO_QR);
        } finally {
            jdbc.update("delete from contracts where id = ?", contract);
        }
    }

    @Test
    void 로그인_없이는_만들기도_가입도_401_이고_토큰_응답은_저장하지_않아요() throws Exception {
        assertThat(http("POST", "/api/teams/" + team + "/join-qr", null, null).statusCode()).isEqualTo(401);
        assertThat(http("DELETE", "/api/teams/" + team + "/join-qr", null, null).statusCode()).isEqualTo(401);
        assertThat(http("GET", "/api/teams/" + team + "/join-qr/joined?since=2026-01-01T00:00:00Z", null, null)
                .statusCode()).isEqualTo(401);
        assertThat(http("POST", "/api/join/qr", null, "{\"token\":\"x\"}").statusCode()).isEqualTo(401);
        HttpResponse<String> made = http("POST", "/api/teams/" + team + "/join-qr", leader, null);
        assertThat(made.statusCode()).isEqualTo(200);
        assertThat(made.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(made.body()).contains("\"expiresInSeconds\":600");
        assertThat(http("GET", "/api/teams/" + team + "/join-qr/joined?since=abc", leader, null).statusCode())
                .isEqualTo(400);
    }

    // ── 만들기 ──────────────────────────────────────

    @Test
    void 새로_만들면_내_이전_QR_만_끝나고_원문은_저장하지_않아요() {
        String first = make(leader);
        String other = make(manager);
        String second = make(leader);

        assertThat(preview(first, joiner).state()).isEqualTo(State.EXPIRED);
        assertThat(preview(second, joiner).state()).isEqualTo(State.ACTIVE);
        assertThat(preview(other, joiner).state()).isEqualTo(State.ACTIVE);
        assertThat(count("team_join_qrs where team_id = ? and created_by = ? and revoked_at is null", team, leader))
                .isOne();
        assertThat(count("team_join_qrs where token_hash in (?, ?, ?)", first, second, other)).isZero();
        assertThat(count("team_join_qrs where token_hash = ?", TeamJoinQrService.hash(second))).isOne();
    }

    @Test
    void 만들기는_10분에_20번까지예요() {
        for (int i = 0; i < 20; i++) {
            make(leader);
        }
        assertFails(() -> make(leader), ErrorCode.JOIN_QR_RATE_LIMITED);
    }

    @Test
    void 가입도_10분에_20번까지예요() {
        String token = make(leader);
        for (int i = 0; i < 20; i++) {
            qrs.join(token, joiner);
        }
        assertFails(() -> qrs.join(token, joiner), ErrorCode.JOIN_QR_RATE_LIMITED);
    }

    // ── 미리 보기 ────────────────────────────────────

    @Test
    void 쓸_수_있는_QR_은_팀_정보와_만든_사람을_보여_줘요() {
        String token = make(manager);
        PreviewResponse guest = preview(token, null);
        assertThat(guest.state()).isEqualTo(State.ACTIVE);
        assertThat(guest.membership()).isEqualTo(Membership.GUEST);
        assertThat(guest.teamName()).isEqualTo("QR 팀");
        assertThat(guest.memberCount()).isEqualTo(3);
        assertThat(guest.inviterName()).isEqualTo("관리자");
        assertThat(guest.teamId()).isNull();
        assertThat(guest.slug()).isNull();

        assertThat(preview(token, joiner).membership()).isEqualTo(Membership.NONE);
        requests.submit(jdbc.queryForObject("select slug from teams where id = ?", String.class, team), joiner);
        assertThat(preview(token, joiner).membership()).isEqualTo(Membership.PENDING);
    }

    @Test
    void 끝난_QR_은_가입_주소를_주고_팀원에게는_팀을_알려_줘요() {
        String token = make(leader);
        qrs.revoke(team, leader);
        PreviewResponse guest = preview(token, null);
        assertThat(guest.state()).isEqualTo(State.EXPIRED);
        assertThat(guest.slug()).startsWith("qr-");
        assertThat(guest.inviterName()).isNull();
        PreviewResponse mine = preview(token, member);
        assertThat(mine.membership()).isEqualTo(Membership.MEMBER);
        assertThat(mine.teamId()).isEqualTo(team);

        jdbc.update("update teams set archived_at = now() where id = ?", team);
        assertThat(preview(token, null).slug()).isNull();
    }

    @Test
    void 끝난_지_하루가_넘으면_없는_QR_이에요() {
        Instant start = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        clock.fixed = start;
        String token = make(leader);
        clock.fixed = start.plus(Duration.ofMinutes(10)).plus(Duration.ofDays(1));
        assertThat(preview(token, null).state()).isEqualTo(State.EXPIRED);
        clock.fixed = clock.fixed.plusSeconds(1);
        assertFails(() -> preview(token, null), ErrorCode.JOIN_QR_NOT_FOUND);
        assertFails(() -> qrs.join(token, joiner), ErrorCode.JOIN_QR_NOT_FOUND);
        // 새로 만들 때 내 하루 지난 행을 지워요
        make(leader);
        assertThat(count("team_join_qrs where team_id = ? and created_by = ?", team, leader)).isOne();
    }

    @Test
    void 로그인_안_한_미리_보기는_주소당_1분에_60번이에요() {
        String token = make(leader);
        String address = "198.51.100." + UUID.randomUUID();
        for (int i = 0; i < 60; i++) {
            qrs.preview(token, null, address);
        }
        assertFails(() -> qrs.preview(token, null, address), ErrorCode.JOIN_QR_RATE_LIMITED);
        qrs.preview(token, joiner, address); // 로그인한 요청은 세지 않아요
    }

    // ── 가입 ────────────────────────────────────────

    @Test
    void 수락_없이_팀원이_되고_팀장과_관리자가_알림을_받아요() {
        JoinResponse joined = qrs.join(make(manager), joiner);

        assertThat(joined.teamId()).isEqualTo(team);
        assertThat(joined.alreadyMember()).isFalse();
        assertThat(role(joiner)).isEqualTo("MEMBER");
        assertThat(joinedLogs(joiner)).isOne();
        assertThat(jdbc.queryForObject("select actor_id from team_member_logs where team_id = ? and target_id = ?",
                Long.class, team, joiner)).isEqualTo(manager);
        String mine = "notifications where team_id = ? and user_id = ? and title like '%QR 로 들어왔어요'";
        assertThat(count(mine, team, manager)).isOne(); // QR 을 만든 사람도 받아요
        assertThat(count(mine, team, leader)).isOne();
        assertThat(count(mine, team, member)).isZero();
        assertThat(count(mine, team, joiner)).isZero();
    }

    @Test
    void 인원_제한_없이_들어오고_이미_팀원이면_그대로_알려_줘요() {
        jdbc.update("update teams set member_limit = 3 where id = ?", team); // 예전 인원 제한 값이 남아 있어도 막지 않아요
        String token = make(leader);
        assertThat(qrs.join(token, joiner).alreadyMember()).isFalse();
        assertThat(role(joiner)).isEqualTo("MEMBER");
        long second = user("둘째");
        requests.approve(team, requests.submit(slug(), second).requestId(), leader);
        assertThat(role(second)).isEqualTo("MEMBER");
        assertThat(qrs.join(token, member).alreadyMember()).isTrue();
        assertThat(joinedLogs(member)).isZero();
    }

    @Test
    void 정확히_10분이_되면_끝나요() {
        Instant start = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        clock.fixed = start;
        String token = make(leader);
        clock.fixed = start.plus(Duration.ofMinutes(10)).minusMillis(1);
        assertThat(preview(token, joiner).state()).isEqualTo(State.ACTIVE);
        clock.fixed = start.plus(Duration.ofMinutes(10));
        assertThat(preview(token, joiner).state()).isEqualTo(State.EXPIRED);
        assertFails(() -> qrs.join(token, joiner), ErrorCode.JOIN_QR_EXPIRED);
    }

    @Test
    void 끄거나_만든_사람이_권한을_잃으면_들어올_수_없어요() {
        String off = make(leader);
        qrs.revoke(team, leader);
        assertFails(() -> qrs.join(off, joiner), ErrorCode.JOIN_QR_EXPIRED);

        String demoted = make(manager);
        members.changeRole(team, leader, manager, "MEMBER");
        assertThat(preview(demoted, joiner).state()).isEqualTo(State.EXPIRED);
        assertFails(() -> qrs.join(demoted, joiner), ErrorCode.JOIN_QR_EXPIRED);

        members.changeRole(team, leader, manager, "MANAGER");
        String kicked = make(manager);
        members.kick(team, leader, manager);
        assertFails(() -> qrs.join(kicked, joiner), ErrorCode.JOIN_QR_EXPIRED);

        add(team, manager, "MANAGER");
        String left = make(manager);
        members.leave(team, manager, null, null);
        assertFails(() -> qrs.join(left, joiner), ErrorCode.JOIN_QR_EXPIRED);
        assertThat(role(joiner)).isNull();
    }

    @Test
    void QR_뒤에_내보낸_사람은_막고_예전에_내보낸_사람은_들어와요() {
        add(team, joiner, "MEMBER");
        members.kick(team, leader, joiner);
        String token = make(leader);
        qrs.join(token, joiner);
        assertThat(role(joiner)).isEqualTo("MEMBER");

        members.kick(team, leader, joiner);
        assertThat(preview(token, joiner).state()).isEqualTo(State.EXPIRED);
        assertFails(() -> qrs.join(token, joiner), ErrorCode.JOIN_QR_EXPIRED);
        assertThat(role(joiner)).isNull();
        qrs.join(make(leader), joiner);
        assertThat(role(joiner)).isEqualTo("MEMBER");
    }

    @Test
    void 모르는_빈_너무_긴_토큰은_없는_QR_이에요() {
        for (String token : new String[] {null, "", "a".repeat(43), "a".repeat(5000), "한".repeat(43)}) {
            assertFails(() -> qrs.join(token, joiner), ErrorCode.JOIN_QR_NOT_FOUND);
            assertFails(() -> preview(token, null), ErrorCode.JOIN_QR_NOT_FOUND);
        }
    }

    @Test
    void 대기_중_신청이_있던_사람은_팀원이_되고_수락_목록에서_사라져요() {
        requests.submit(jdbc.queryForObject("select slug from teams where id = ?", String.class, team), joiner);
        qrs.join(make(manager), joiner);
        assertThat(requests.pending(team, leader)).isEmpty();
        assertThat(jdbc.queryForObject(
                "select reviewed_by from team_join_requests where team_id = ? and user_id = ? and status = 'APPROVED'",
                Long.class, team, joiner)).isEqualTo(manager);
    }

    @Test
    void 보관한_팀과_외주_작업공간에서도_끄고_들어온_사람을_볼_수_있어요() {
        String since = OffsetDateTime.now().toString();
        make(leader);
        jdbc.update("update teams set archived_at = now() where id = ?", team);
        qrs.joined(team, leader, since, null);
        qrs.revoke(team, leader);
        assertThat(count("team_join_qrs where team_id = ? and revoked_at is null", team)).isZero();

        jdbc.update("update teams set archived_at = null where id = ?", team);
        make(leader);
        long contract = workspace();
        try {
            qrs.joined(team, leader, since, null);
            qrs.revoke(team, leader);
            assertThat(count("team_join_qrs where team_id = ? and revoked_at is null", team)).isZero();
        } finally {
            jdbc.update("delete from contracts where id = ?", contract);
        }
    }

    /** 이 팀의 table 에 event 가 일어나면 실패하게 해 두고 task 를 해요 */
    private void whileFailing(String table, String event, Runnable task) {
        jdbc.execute("create or replace function orbit.qr_test_fail() returns trigger language plpgsql as "
                + "$$ begin raise exception 'qr test'; end $$");
        jdbc.execute("create trigger qr_test_fail before " + event + " on orbit." + table
                + " for each row when (new.team_id = " + team + ") execute function orbit.qr_test_fail()");
        try {
            task.run();
        } finally {
            jdbc.execute("drop trigger qr_test_fail on orbit." + table);
            jdbc.execute("drop function orbit.qr_test_fail()");
        }
    }

    @Test
    void 알림_저장이_실패해도_가입은_남아요() {
        String token = make(leader);
        whileFailing("notifications", "insert", () -> qrs.join(token, joiner));
        assertThat(role(joiner)).isEqualTo("MEMBER");
        assertThat(joinedLogs(joiner)).isOne();
        assertThat(count("notifications where team_id = ?", team)).isZero();
    }

    @Test
    void 가입_중간에_실패하면_팀원_기록_신청이_그대로예요() {
        requests.submit(slug(), joiner);
        String token = make(leader);
        whileFailing("team_join_requests", "update",
                () -> assertThatThrownBy(() -> qrs.join(token, joiner)).hasMessageContaining("qr test"));
        assertThat(role(joiner)).isNull();
        assertThat(joinedLogs(joiner)).isZero();
        assertThat(pending(joiner)).isOne();
    }

    // ── 들어온 사람 ──────────────────────────────────

    @Test
    void 들어온_사람은_30분_안에_들어와_지금도_팀원인_사람을_한_번씩_20명까지예요() {
        long old = user("예전");
        add(team, old, "MEMBER");
        log(old, OffsetDateTime.now().minusMinutes(31));
        long gone = user("나감");
        log(gone, OffsetDateTime.now().minusMinutes(5));
        long again = user("다시");
        add(team, again, "MEMBER");
        log(again, OffsetDateTime.now().minusMinutes(10));
        log(again, OffsetDateTime.now().minusMinutes(1));
        String longAgo = OffsetDateTime.now().minusDays(3).toString();

        List<JoinedMember> list = qrs.joined(team, leader, longAgo, null);
        assertThat(list).extracting(JoinedMember::userId).containsExactly(again);
        assertThat(list.getFirst().name()).isEqualTo("다시");
        assertThat(qrs.joined(team, leader, OffsetDateTime.now().toString(), null)).isEmpty();

        for (int i = 0; i < 21; i++) {
            long u = user("여럿" + i);
            add(team, u, "MEMBER");
            log(u, OffsetDateTime.now());
        }
        assertThat(qrs.joined(team, leader, longAgo, null)).hasSize(20);
        assertFails(() -> qrs.joined(team, leader, "어제", null), ErrorCode.INVALID_INPUT);
    }

    private void log(long userId, OffsetDateTime at) {
        jdbc.update("insert into team_member_logs (team_id, action, target_id, actor_id, created_at) "
                + "values (?, 'JOINED', ?, ?, ?)", team, userId, leader, at);
    }

    // ── 동시에 ──────────────────────────────────────

    private interface Task {
        void run() throws Exception;
    }

    /** 두 일을 같이 시작해서 실패를 돌려줘요 (성공은 null). 20초 안에 끝나지 않으면 멈춘 거예요 */
    private Throwable[] race(Task one, Task two) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        Future<Throwable> a = submit(start, one);
        Future<Throwable> b = submit(start, two);
        return new Throwable[] {a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)};
    }

    private Future<Throwable> submit(CyclicBarrier start, Task task) {
        return pool.submit(() -> {
            start.await(10, TimeUnit.SECONDS);
            try {
                task.run();
                return null;
            } catch (Throwable e) {
                return e;
            }
        });
    }

    /** 가입은 성공하거나 정해진 거절이어야 해요 (교착이나 500 은 안 돼요) */
    private static void okOr(Throwable e, ErrorCode... allowed) {
        if (e != null) {
            assertThat(code(e)).as(e.toString()).isIn((Object[]) allowed);
        }
    }

    @RepeatedTest(5)
    void 두_사람이_동시에_눌러도_모두_들어와요() throws Exception {
        long second = user("둘째");
        String token = make(leader);
        Throwable[] r = race(() -> qrs.join(token, joiner), () -> qrs.join(token, second));
        assertThat(r).containsOnlyNulls();
        assertThat(count("team_members where team_id = ?", team)).isEqualTo(5);
    }

    @RepeatedTest(5)
    void 같은_사람이_두_번_눌러도_한_번만_들어와요() throws Exception {
        String token = make(leader);
        AtomicReference<JoinResponse> a = new AtomicReference<>();
        AtomicReference<JoinResponse> b = new AtomicReference<>();
        Throwable[] r = race(() -> a.set(qrs.join(token, joiner)), () -> b.set(qrs.join(token, joiner)));
        assertThat(r).containsOnlyNulls();
        assertThat(List.of(a.get().alreadyMember(), b.get().alreadyMember())).containsExactlyInAnyOrder(true, false);
        assertThat(joinedLogs(joiner)).isOne();
    }

    @RepeatedTest(5)
    void 끄기와_겹쳐도_멈추지_않고_끈_뒤에는_못_들어와요() throws Exception {
        String token = make(leader);
        Throwable[] r = race(() -> qrs.join(token, joiner), () -> qrs.revoke(team, leader));
        okOr(r[0], ErrorCode.JOIN_QR_EXPIRED);
        assertThat(r[1]).isNull();
        assertThat(joinedLogs(joiner)).isEqualTo(r[0] == null ? 1 : 0);
        assertFails(() -> qrs.join(token, user("늦은 사람")), ErrorCode.JOIN_QR_EXPIRED);
    }

    @RepeatedTest(5)
    void 보관과_겹쳐도_멈추지_않아요() throws Exception {
        String token = make(leader);
        Throwable[] r = race(() -> qrs.join(token, joiner), () -> teams.setArchived(team, leader, true));
        okOr(r[0], ErrorCode.JOIN_QR_EXPIRED);
        assertThat(r[1]).isNull();
        assertThat(role(joiner) != null).isEqualTo(r[0] == null);
    }

    @RepeatedTest(5)
    void 팀_삭제와_겹쳐도_멈추지_않아요() throws Exception {
        String token = make(leader);
        jdbc.update("delete from team_members where team_id = ? and user_id <> ?", team, leader); // 혼자 남은 팀만 지워요
        Throwable[] r = race(() -> qrs.join(token, joiner), () -> teams.delete(team, leader));
        okOr(r[0], ErrorCode.JOIN_QR_EXPIRED, ErrorCode.JOIN_QR_NOT_FOUND);
        // 가입이 먼저면 팀원이 생겨서 지우기가 막히고, 지우기가 먼저면 가입이 안 돼요
        okOr(r[1], ErrorCode.TEAM_HAS_MEMBERS);
        assertThat(r[0] == null).isEqualTo(r[1] != null);
        assertThat(count("team_members where team_id = ?", team)).isEqualTo(r[0] == null ? 2 : 0);
    }

    @RepeatedTest(5)
    void 만든_사람_강등과_겹쳐도_멈추지_않아요() throws Exception {
        String token = make(manager);
        Throwable[] r = race(() -> qrs.join(token, joiner),
                () -> members.changeRole(team, leader, manager, "MEMBER"));
        okOr(r[0], ErrorCode.JOIN_QR_EXPIRED);
        assertThat(r[1]).isNull();
        assertThat(role(joiner) != null).isEqualTo(r[0] == null);
    }

    @RepeatedTest(5)
    void 만든_사람_탈퇴와_겹쳐도_멈추지_않아요() throws Exception {
        String token = make(manager);
        Throwable[] r = race(() -> qrs.join(token, joiner),
                () -> leaving.leave(manager, new Request(Reason.RARELY_USED, null, PASSWORD, null, null)));
        okOr(r[0], ErrorCode.JOIN_QR_EXPIRED);
        assertThat(r[1]).isNull();
        assertThat(role(joiner) != null).isEqualTo(r[0] == null);
    }

    @RepeatedTest(5)
    void 내_탈퇴와_겹쳐도_탈퇴한_사람이_팀원으로_남지_않아요() throws Exception {
        String token = make(leader);
        Throwable[] r = race(() -> qrs.join(token, joiner),
                () -> leaving.leave(joiner, new Request(Reason.RARELY_USED, null, PASSWORD, null, null)));
        okOr(r[0], ErrorCode.UNAUTHORIZED);
        assertThat(r[1]).isNull();
        assertThat(count("account_withdrawals where user_id = ?", joiner)).isOne();
        assertThat(role(joiner)).isNull();
    }

    @RepeatedTest(5)
    void 나를_내보내기와_겹쳐도_다시_들어오지_않아요() throws Exception {
        String token = make(leader);
        add(team, joiner, "MEMBER");
        Throwable[] r = race(() -> qrs.join(token, joiner), () -> members.kick(team, leader, joiner));
        okOr(r[0], ErrorCode.JOIN_QR_EXPIRED);
        assertThat(r[1]).isNull();
        assertThat(role(joiner)).isNull();
    }

    private String slug() {
        return jdbc.queryForObject("select slug from teams where id = ?", String.class, team);
    }

    @RepeatedTest(10)
    void 같은_사람의_신청하기와_겹쳐도_신청이_남지_않아요() throws Exception {
        String token = make(leader);
        String slug = slug();
        Throwable[] r = race(() -> qrs.join(token, joiner), () -> requests.submit(slug, joiner));
        assertThat(r[0]).isNull();
        okOr(r[1], ErrorCode.ALREADY_TEAM_MEMBER, ErrorCode.JOIN_REQUEST_ALREADY_PENDING);
        assertThat(pending(joiner)).isZero();
        assertThat(joinedLogs(joiner)).isOne();
    }

    @RepeatedTest(10)
    void 같은_사람의_수락과_겹쳐도_기록은_한_번이에요() throws Exception {
        String token = make(manager);
        long request = requests.submit(slug(), joiner).requestId();
        Throwable[] r = race(() -> qrs.join(token, joiner), () -> requests.approve(team, request, leader));
        assertThat(r[0]).isNull();
        okOr(r[1], ErrorCode.JOIN_REQUEST_ALREADY_REVIEWED);
        assertThat(joinedLogs(joiner)).isOne();
        assertThat(pending(joiner)).isZero();
    }

    @RepeatedTest(10)
    void 같은_사람의_거절과_겹쳐도_가입은_돼요() throws Exception {
        String token = make(manager);
        long request = requests.submit(slug(), joiner).requestId();
        Throwable[] r = race(() -> qrs.join(token, joiner), () -> requests.reject(team, request, leader));
        assertThat(r[0]).isNull();
        okOr(r[1], ErrorCode.JOIN_REQUEST_ALREADY_REVIEWED);
        assertThat(role(joiner)).isEqualTo("MEMBER");
        assertThat(pending(joiner)).isZero();
    }

    @RepeatedTest(5)
    void 두_관리자가_동시에_만들어도_멈추지_않아요() throws Exception {
        make(leader);
        make(manager);
        AtomicReference<CreatedResponse> a = new AtomicReference<>();
        AtomicReference<CreatedResponse> b = new AtomicReference<>();
        Throwable[] r = race(() -> a.set(qrs.create(team, leader)), () -> b.set(qrs.create(team, manager)));
        assertThat(r).containsOnlyNulls();
        assertThat(preview(a.get().token(), null).state()).isEqualTo(State.ACTIVE);
        assertThat(preview(b.get().token(), null).state()).isEqualTo(State.ACTIVE);
    }

    // ── 순서를 정해 겹치기 ────────────────────────────

    /** 팀 행을 쥔 다른 트랜잭션이 sql 을 하고, task 가 기다리기 시작한 뒤에 저장해요 */
    private Throwable whileTeamLocked(Task task, String... sql) throws Exception {
        try (Connection db = DriverManager.getConnection(System.getenv("ORBIT_TEST_DB"), "orbit", "orbit")) {
            db.setAutoCommit(false);
            execute(db, "select id from orbit.teams where id = " + team + " for update");
            CyclicBarrier start = new CyclicBarrier(1);
            Future<Throwable> running = submit(start, task);
            awaitBlocked();
            for (String s : sql) {
                execute(db, s);
            }
            db.commit();
            return running.get(20, TimeUnit.SECONDS);
        }
    }

    /** 팀장을 넘기는 트랜잭션이 끝나기 직전에 task 가 시작된 것처럼 */
    private Throwable whileLeaderChanges(Task task) throws Exception {
        try (Connection db = DriverManager.getConnection(System.getenv("ORBIT_TEST_DB"), "orbit", "orbit")) {
            db.setAutoCommit(false);
            execute(db, "update orbit.team_members set role = 'MEMBER' where team_id = " + team + " and user_id = " + leader);
            execute(db, "update orbit.team_members set role = 'LEADER' where team_id = " + team + " and user_id = " + manager);
            Future<Throwable> running = submit(new CyclicBarrier(1), task);
            awaitBlocked();
            db.commit();
            return running.get(20, TimeUnit.SECONDS);
        }
    }

    private static void execute(Connection db, String sql) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            statement.execute();
        }
    }

    private void awaitBlocked() throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (count("pg_stat_activity where datname = current_database() and wait_event_type = 'Lock'") == 0) {
            assertThat(System.nanoTime()).as("잠금을 기다리는 트랜잭션이 없어요").isLessThan(until);
            Thread.sleep(20);
        }
    }

    private String[] joinedByOther(long userId) {
        return new String[] {
                "insert into orbit.team_members (team_id, user_id, role) values (" + team + ", " + userId + ", 'MEMBER')",
                "insert into orbit.team_member_logs (team_id, action, target_id, actor_id) values (" + team
                        + ", 'JOINED', " + userId + ", " + leader + ")"};
    }

    /**
     * 내보내기가 번호를 받고 커밋하기 전에 다른 기록이 먼저 커밋돼도, QR 만들기는 내보내기가 끝날 때까지 기다려요.
     * 그래서 그 내보내기는 "QR 보다 먼저 끝난 것"(번호가 last_log_id 이하)이 되고 이 QR 로 다시 들어올 수 있어요.
     * 기다리지 않으면 QR 뒤에 커밋된 내보내기가 생겨요.
     */
    @Test
    void 커밋_전인_내보내기가_있으면_QR_만들기가_기다려요() throws Exception {
        add(team, joiner, "MEMBER");
        long kick;
        CreatedResponse made;
        try (Connection db = DriverManager.getConnection(System.getenv("ORBIT_TEST_DB"), "orbit", "orbit")) {
            db.setAutoCommit(false);
            execute(db, "delete from orbit.team_members where team_id = " + team + " and user_id = " + joiner);
            try (PreparedStatement insert = db.prepareStatement("insert into orbit.team_member_logs "
                    + "(team_id, action, target_id, actor_id) values (?, 'KICKED', ?, ?) returning id")) {
                insert.setLong(1, team);
                insert.setLong(2, joiner);
                insert.setLong(3, leader);
                try (ResultSet rs = insert.executeQuery()) {
                    rs.next();
                    kick = rs.getLong(1);
                }
            }
            log(member, OffsetDateTime.now()); // 번호가 더 큰 기록이 먼저 커밋돼요

            AtomicReference<CreatedResponse> result = new AtomicReference<>();
            Future<Throwable> creating = submit(new CyclicBarrier(1), () -> result.set(qrs.create(team, manager)));
            awaitBlocked();
            assertThat(creating.isDone()).isFalse();
            db.commit();
            assertThat(creating.get(20, TimeUnit.SECONDS)).isNull();
            made = result.get();
        }
        assertThat(jdbc.queryForObject("select last_log_id from team_join_qrs where token_hash = ?", Long.class,
                TeamJoinQrService.hash(made.token()))).isGreaterThan(kick);
        qrs.join(made.token(), joiner);
        assertThat(role(joiner)).isEqualTo("MEMBER");
    }

    @Test
    void 신청_저장이_기다리는_동안_가입했으면_신청하지_않아요() throws Exception {
        String slug = slug();
        Throwable failure = whileTeamLocked(() -> requests.submit(slug, joiner), joinedByOther(joiner));
        assertThat(code(failure)).isEqualTo(ErrorCode.ALREADY_TEAM_MEMBER);
        assertThat(pending(joiner)).isZero();
    }

    @Test
    void 수락이_기다리는_동안_가입했으면_기록은_한_번이에요() throws Exception {
        long request = requests.submit(slug(), joiner).requestId();
        Throwable failure = whileTeamLocked(() -> requests.approve(team, request, leader), joinedByOther(joiner));
        assertThat(failure).isNull();
        assertThat(joinedLogs(joiner)).isOne();
        assertThat(pending(joiner)).isZero();
    }

    @Test
    void 가입이_팀_행을_기다리는_동안_보관되면_들어오지_않아요() throws Exception {
        String token = make(leader);
        Throwable failure = whileTeamLocked(() -> qrs.join(token, joiner),
                "update orbit.teams set archived_at = now() where id = " + team);
        assertThat(code(failure)).isEqualTo(ErrorCode.JOIN_QR_EXPIRED);
        assertThat(role(joiner)).isNull();
    }

    @Test
    void 보관한_팀은_가입_주소로도_신청하거나_수락할_수_없어요() {
        long request = requests.submit(slug(), joiner).requestId();
        jdbc.update("update teams set archived_at = now() where id = ?", team);

        assertThat(requests.preview(slug(), joiner).archived()).isTrue();
        assertFails(() -> requests.submit(slug(), user("또다른사람")), ErrorCode.TEAM_ARCHIVED_NO_JOIN);
        assertFails(() -> requests.approve(team, request, leader), ErrorCode.TEAM_ARCHIVED_NO_JOIN);
        assertThat(role(joiner)).isNull();
        assertThat(pending(joiner)).isOne();

        jdbc.update("update teams set archived_at = null where id = ?", team);
        assertThat(requests.preview(slug(), joiner).archived()).isFalse();
        requests.approve(team, request, leader);
        assertThat(role(joiner)).isEqualTo("MEMBER");
    }

    @Test
    void 탈퇴가_끝난_사람은_신청하거나_수락될_수_없어요() {
        long request = requests.submit(slug(), joiner).requestId();
        jdbc.update("insert into account_withdrawals (user_id, reason) values (?, 'RARELY_USED')", joiner);

        assertFails(() -> requests.approve(team, request, leader), ErrorCode.JOIN_REQUEST_NOT_FOUND);
        assertThat(role(joiner)).isNull();
        long gone = user("떠난사람");
        jdbc.update("insert into account_withdrawals (user_id, reason) values (?, 'RARELY_USED')", gone);
        assertFails(() -> requests.submit(slug(), gone), ErrorCode.UNAUTHORIZED);
        assertThat(pending(gone)).isZero();
        assertFails(() -> teams.create(new com.orbit.team.TeamDto.CreateRequest("팀", null, "DEV", null), gone),
                ErrorCode.UNAUTHORIZED);
    }

    @Test
    void 수락과_신청한_사람의_탈퇴가_겹쳐도_탈퇴한_사람이_팀원으로_남지_않아요() throws Exception {
        for (int i = 0; i < 5; i++) {
            long who = user("신청" + i);
            long request = requests.submit(slug(), who).requestId();
            java.util.concurrent.Future<?> approve = pool.submit(() -> requests.approve(team, request, leader));
            java.util.concurrent.Future<?> leave = pool.submit(
                    () -> leaving.leave(who, new Request(Reason.RARELY_USED, null, PASSWORD, null, null)));
            leave.get(20, TimeUnit.SECONDS);
            try {
                approve.get(20, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                assertThat(code(e.getCause())).isEqualTo(ErrorCode.JOIN_REQUEST_NOT_FOUND);
            }
            assertThat(role(who)).isNull();
        }
    }

    @Test
    void 새_QR_로_바뀌면_띄워_둔_QR_이_꺼졌다고_알려_줘요() {
        String since = OffsetDateTime.now().toString();
        String first = qrs.create(team, leader).createdAt().toString();
        assertThat(qrs.joined(team, leader, since, first)).isEmpty();

        String second = qrs.create(team, leader).createdAt().toString();
        assertFails(() -> qrs.joined(team, leader, since, first), ErrorCode.JOIN_QR_EXPIRED);
        assertThat(qrs.joined(team, leader, since, second)).isEmpty();
        assertFails(() -> qrs.joined(team, manager, since, second), ErrorCode.JOIN_QR_EXPIRED);
    }

    @Test
    void 팀장을_넘기는_중에_온_옛_팀장의_설정_변경은_막혀요() throws Exception {
        Throwable failure = whileLeaderChanges(() -> teams.setArchived(team, leader, true));
        assertThat(code(failure)).isEqualTo(ErrorCode.LEADER_ONLY);
        assertThat(count("teams where id = ? and archived_at is not null", team)).isZero();
    }
}

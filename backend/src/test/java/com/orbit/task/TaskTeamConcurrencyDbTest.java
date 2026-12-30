package com.orbit.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import java.sql.DriverManager;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.invite.JoinRequestService;
import com.orbit.notification.TaskAlertRepository;
import com.orbit.team.TeamMemberRepository;
import com.orbit.team.TeamMemberService;
import com.orbit.team.TeamDto;
import com.orbit.team.TeamService;
import com.orbit.trip.TripRepository;
import com.orbit.trip.TripService;

/**
 * 할 일·팀·가입이 동시에 바뀌어도 어긋나지 않는지.
 * 첫 요청을 저장 직전(commit 전)에 멈춰 놓고 둘째 요청을 보내서, 늘 같은 순서로 겹쳐요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_task" DB 를 새로 만들어 써요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class TaskTeamConcurrencyDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_task";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    @Autowired TaskService tasks;
    @Autowired TaskDetailService details;
    @Autowired com.orbit.cloud.CloudService cloud;
    @Autowired TaskRepository taskRepository;
    @Autowired TaskAlertRepository alerts;
    @Autowired TeamService teams;
    @Autowired TeamMemberService members;
    @Autowired TeamMemberRepository memberRepository;
    @Autowired JoinRequestService joins;
    @Autowired TripService trips;
    @Autowired TripRepository tripRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @MockitoSpyBean StorageService storage;

    private long leader;
    private long manager;
    private long member;
    private long team;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, teams restart identity cascade");
        leader = user("팀장");
        manager = user("관리자");
        member = user("팀원");
        team = team("DEV", leader, manager, member);
    }

    private long user(String name) {
        return jdbc.queryForObject("insert into users (email, name) values (?, ?) returning id", Long.class,
                name + "@x.com", name);
    }

    private long team(String template, long lead, long manage, long normal) {
        long id = jdbc.queryForObject("insert into teams (name, template, slug) values ('팀', ?, ?) returning id",
                Long.class, template, "t-" + System.nanoTime());
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER'), (?, ?, 'MANAGER'), (?, ?, 'MEMBER')",
                id, lead, id, manage, id, normal);
        jdbc.update("""
                insert into task_columns (team_id, name, position, is_done, stage) values
                (?, '할 일', 1, false, 'TODO'), (?, '진행 중', 2, false, 'IN_PROGRESS'),
                (?, '검토 중', 3, false, 'REVIEW'), (?, '완료', 4, true, 'DONE')""", id, id, id, id);
        return id;
    }

    private long card(Long assignee) {
        return tasks.create(team, new TaskDtos.CreateRequest("카드", null, assignee, null), leader).id();
    }

    private TaskDtos.SubmitRequest done() {
        return new TaskDtos.SubmitRequest("다 했어요", null, null, null);
    }

    private TaskDtos.UpdateRequest edit(String title, Long assignee) {
        return new TaskDtos.UpdateRequest(title, null, assignee, null);
    }

    private Long assigneeOf(long task) {
        return jdbc.queryForObject("select assignee_id from tasks where id = ?", Long.class, task);
    }

    private String stageOf(long task) {
        return jdbc.queryForObject(
                "select c.stage from tasks t join task_columns c on c.id = t.column_id where t.id = ?", String.class, task);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    // ── 겹치기 도우미 ─────────────────────────────────────────

    private record Outcome<T>(T value, Throwable error) {
        T ok() {
            assertThat(error).isNull();
            return value;
        }

        void failed(ErrorCode code) {
            assertThat(error).isInstanceOf(BusinessException.class);
            assertThat(((BusinessException) error).getErrorCode()).isEqualTo(code);
        }
    }

    /** first 를 하고 commit 전에 멈춘 뒤 second 를 시작해요. second 가 잠금을 기다리거나 끝나면 first 를 commit 해요 */
    private <T> Outcome<T> overlap(Runnable first, Supplier<T> second) throws Exception {
        return midway(first, second, () -> { });
    }

    /** first 를 하고 멈춘 사이에 second 를 보내고, second 가 기다리기 시작하면 같은 트랜잭션에서 then 을 이어서 해요 */
    private <T> Outcome<T> midway(Runnable first, Supplier<T> second, Runnable then) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> a = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            first.run();
            done.countDown();
            await(release);
            then.run();
        }));
        if (!done.await(10, TimeUnit.SECONDS)) {
            a.get(1, TimeUnit.SECONDS);
        }
        CompletableFuture<T> b = CompletableFuture.supplyAsync(second);
        for (int i = 0; i < 500 && !b.isDone() && !someoneWaiting(); i++) {
            Thread.sleep(10);
        }
        release.countDown();
        a.get(20, TimeUnit.SECONDS); // 교착이면 여기나 b 에서 오류가 나요
        try {
            return new Outcome<>(b.get(20, TimeUnit.SECONDS), null);
        } catch (ExecutionException e) {
            return new Outcome<>(null, e.getCause());
        }
    }

    private boolean someoneWaiting() {
        return count("""
                select count(*) from pg_stat_activity
                 where datname = current_database() and wait_event_type = 'Lock'""") > 0;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static <T> Supplier<T> run(Runnable work) {
        return () -> {
            work.run();
            return null;
        };
    }

    // ── 할 일 ─────────────────────────────────────────

    private void personalSpace() {
        jdbc.update("delete from team_members where team_id = ? and user_id <> ?", team, leader);
        jdbc.update("update teams set personal = true where id = ?", team);
    }

    @Test
    void 개인_공간에서_바로_완료한_일을_다시_열면_진행_중이에요() {
        personalSpace();
        long task = card(null);
        assertThat(tasks.complete(team, task, leader).stage()).isEqualTo(TaskStage.DONE);
        assertThat(stageOf(task)).isEqualTo("DONE");
        assertThat(assigneeOf(task)).isEqualTo(leader);
        assertThat(count("""
                select count(*) from tasks where id = ? and reviewer_id = ?
                and submitted_at is null and completed_at = approved_at""", task, leader)).isOne();

        tasks.reopen(team, task, null, leader);
        assertThat(stageOf(task)).isEqualTo("IN_PROGRESS");
        assertThat(count("select count(*) from tasks where id = ? and completed_at is null and approved_at is null", task)).isOne();
        tasks.submit(team, task, done(), leader);
        tasks.complete(team, task, leader);
        assertThat(count("select count(*) from tasks where id = ? and completed_at = submitted_at", task)).isOne();
    }

    @Test
    void 일반_팀이나_다른_사람의_개인_공간에서는_바로_완료를_막아요() {
        long task = card(null);
        assertThatThrownBy(() -> tasks.complete(team, task, leader)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode().status().value()).isEqualTo(403));
        personalSpace();
        assertThatThrownBy(() -> tasks.complete(team, task, member)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode().status().value()).isEqualTo(403));
        assertThat(stageOf(task)).isEqualTo("TODO");
        assertThat(assigneeOf(task)).isNull();
    }

    @Test
    void 개인_공간에서_동시에_완료해도_한_번만_돼요() throws Exception {
        personalSpace();
        long task = card(null);
        overlap(() -> tasks.complete(team, task, leader), () -> tasks.complete(team, task, leader))
                .failed(ErrorCode.TASK_WRONG_STAGE);
        assertThat(stageOf(task)).isEqualTo("DONE");
        assertThat(jdbc.queryForList("select kind from task_events where task_id = ? order by id", String.class, task))
                .containsExactly("CREATED", "APPROVED");
    }

    @Test
    void 개인_공간에서_커밋으로_완료하면_제출_시각은_비어요() {
        personalSpace();
        long task = card(null);
        assertThat(tasks.submitFromCommit(team, task, leader, "https://x", "closes #1")).isTrue();
        assertThat(stageOf(task)).isEqualTo("DONE");
        assertThat(assigneeOf(task)).isEqualTo(leader);
        assertThat(count("select count(*) from tasks where id = ? and submitted_at is null and completed_at = approved_at", task)).isOne();
    }

    // ── 제안 · 제출 번호 · 파일 버전 ──

    @Test
    void 제안한_카드는_한_번이라도_배정하면_제안한_사람이_지울_수_없어요() {
        long task = tasks.create(team, new TaskDtos.CreateRequest("제안", null, null, null), member).id();
        assertThat(tasks.get(team, task, member).proposal()).isTrue();
        assertThat(tasks.get(team, card(null), member).proposal()).isFalse();

        tasks.assign(team, task, manager, leader);
        tasks.assign(team, task, null, leader); // 다시 담당자를 뺐어요

        assertThat(tasks.get(team, task, member).proposal()).isFalse();
        assertThatThrownBy(() -> tasks.delete(team, task, member))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.TASK_MANAGER_ONLY);
    }

    @Test
    void 다시_제출하면_예전_제출_번호로는_승인할_수_없어요() {
        long task = card(member);
        Long first = tasks.submit(team, task, done(), member).submissionId();
        tasks.cancelSubmit(team, task, member);
        Long second = tasks.submit(team, task, done(), member).submissionId();
        assertThat(second).isGreaterThan(first);

        assertThatThrownBy(() -> tasks.approve(team, task, new TaskDtos.ReviewRequest(null, first), leader))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.TASK_SUBMISSION_CHANGED);
        assertThat(tasks.approve(team, task, new TaskDtos.ReviewRequest(null, second), leader).stage()).isEqualTo(TaskStage.DONE);
    }

    @Test
    void 제출에_붙인_파일은_나중에_새_버전이_올라와도_그때_버전을_가리켜요() {
        long task = card(member);
        long file = jdbc.queryForObject("insert into files (team_id, name, uploaded_by) values (?, '보고서.pdf', ?) returning id",
                Long.class, team, member);
        String add = "insert into file_versions (file_id, version_no, storage_key, size_bytes, uploaded_by) values (?, ?, 'k', 1, ?) returning id";
        long v1 = jdbc.queryForObject(add, Long.class, file, 1, member);
        jdbc.update("update files set current_version_id = ? where id = ?", v1, file);
        tasks.submit(team, task, new TaskDtos.SubmitRequest("보고서", List.of(file), null, null), member);
        long v2 = jdbc.queryForObject(add, Long.class, file, 2, manager);
        jdbc.update("update files set current_version_id = ? where id = ?", v2, file);

        assertThat(tasks.events(team, task, leader).getLast().files()).singleElement()
                .satisfies(f -> assertThat(f.versionId()).isEqualTo(v1));
    }

    @Test
    void 같은_이름의_다른_사람_파일은_제출할_때_덮지_않아요() {
        var first = cloud.uploadFromTask(team, member, null, pdf("하나"));
        var again = cloud.uploadFromTask(team, member, null, pdf("둘"));
        var others = cloud.uploadFromTask(team, manager, null, pdf("셋"));

        assertThat(again.file().id()).isEqualTo(first.file().id()); // 내 파일은 새 버전
        assertThat(others.file().id()).isNotEqualTo(first.file().id());
        assertThat(others.file().name()).isEqualTo("보고서 (2).pdf");
    }

    private static org.springframework.mock.web.MockMultipartFile pdf(String text) {
        return new org.springframework.mock.web.MockMultipartFile("file", "보고서.pdf", "application/pdf",
                text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void 저장할_수_없는_글자는_DB_오류_번호로_알아볼_수_있어요() {
        assertThatThrownBy(() -> tasks.create(team, new TaskDtos.CreateRequest("제목\0", null, null, null), leader))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .rootCause().isInstanceOfSatisfying(java.sql.SQLException.class,
                        e -> assertThat(e.getSQLState()).isEqualTo("22021"));
    }

    @Test
    void 배정하는_중에_내보내면_배정_뒤에_담당자를_비워요() throws Exception {
        long task = card(null);

        overlap(() -> tasks.assign(team, task, member, leader), run(() -> members.kick(team, leader, member))).ok();

        assertThat(assigneeOf(task)).isNull();
        assertThat(stageOf(task)).isEqualTo("TODO");
    }

    @Test
    void 내보내는_중에_배정하면_팀원이_아니라고_해요() throws Exception {
        long task = card(null);

        overlap(() -> members.kick(team, leader, member), () -> tasks.assign(team, task, member, leader))
                .failed(ErrorCode.ASSIGNEE_NOT_TEAM_MEMBER);

        assertThat(assigneeOf(task)).isNull();
    }

    @Test
    void 승인하는_중에_담당자를_바꾸면_완료된_일이라고_해요() throws Exception {
        long task = card(member);
        tasks.submit(team, task, done(), member);

        overlap(() -> tasks.approve(team, task, null, leader), () -> tasks.assign(team, task, manager, leader))
                .failed(ErrorCode.TASK_WRONG_STAGE);

        assertThat(assigneeOf(task)).isEqualTo(member);
        assertThat(stageOf(task)).isEqualTo("DONE");
    }

    @Test
    void 배정하는_중에_제안자가_고치면_배정이_덮이지_않아요() throws Exception {
        long task = tasks.create(team, new TaskDtos.CreateRequest("제안", null, null, null), member).id();

        overlap(() -> tasks.assign(team, task, manager, leader),
                () -> tasks.update(team, task, edit("고친 제목", null), member))
                .failed(ErrorCode.TASK_MANAGER_ONLY);

        assertThat(assigneeOf(task)).isEqualTo(manager);
    }

    @Test
    void 담당자를_바꾸는_중에_이전_담당자가_제출하면_거절해요() throws Exception {
        long task = card(member);

        overlap(() -> tasks.assign(team, task, manager, leader), () -> tasks.submit(team, task, done(), member))
                .failed(ErrorCode.TASK_ASSIGNEE_ONLY);

        assertThat(assigneeOf(task)).isEqualTo(manager);
        assertThat(stageOf(task)).isEqualTo("IN_PROGRESS");
    }

    @Test
    void 커밋으로_제출할_수_없으면_담당자도_기록도_남지_않아요() throws Exception {
        long task = card(null);

        // 팀원이 아닌 사람의 커밋
        assertThat(tasks.submitFromCommit(team, task, user("밖"), "https://x", "closes #1")).isFalse();

        assertThat(assigneeOf(task)).isNull();
        assertThat(count("select count(*) from task_events where task_id = ? and kind <> 'CREATED'", task)).isZero();
    }

    @Test
    void 나간_담당자의_완료_카드를_다시_열면_담당자를_비우고_할_일로() {
        long task = card(member);
        tasks.submit(team, task, done(), member);
        tasks.approve(team, task, null, leader);
        members.kick(team, leader, member);
        assertThat(assigneeOf(task)).isEqualTo(member); // 완료 카드에는 이름이 남아요
        int before = count("select count(*) from notifications where user_id = ?", member);

        tasks.reopen(team, task, null, leader);

        assertThat(assigneeOf(task)).isNull();
        assertThat(stageOf(task)).isEqualTo("TODO");
        assertThat(jdbc.queryForList(
                "select kind from task_events where task_id = ? order by id desc limit 2", String.class, task))
                .containsExactly("UNASSIGNED", "REOPENED");
        assertThat(count("select count(*) from notifications where user_id = ?", member)).isEqualTo(before);
    }

    @Test
    void 나간_담당자에게는_댓글_알림과_마감_알림이_가지_않아요() {
        long task = card(member);
        tasks.submit(team, task, done(), member);
        tasks.approve(team, task, null, leader);
        members.kick(team, leader, member);
        int before = count("select count(*) from notifications where user_id = ?", member);

        details.addComment(team, task, new TaskDtos.CommentRequest("확인했어요", null), leader);

        assertThat(count("select count(*) from notifications where user_id = ?", member)).isEqualTo(before);

        // 담당자 칸에 나간 사람이 남아 있는 미완료 카드
        LocalDate today = LocalDate.now();
        OffsetDateTime now = OffsetDateTime.now();
        long due = card(manager);
        long overdue = card(manager);
        jdbc.update("update tasks set assignee_id = ?, due_at = now() where id = ?", member, due);
        jdbc.update("update tasks set assignee_id = ?, due_at = now() - interval '2 days' where id = ?", member, overdue);

        assertThat(alerts.claimDueAlerts(today, now.minusDays(1), now.plusDays(1))).isEmpty();
        assertThat(alerts.claimOverdueAlerts(today, 7)).isEmpty();
    }

    @Test
    void 지우는_중인_댓글에는_반응할_수_없어요() throws Exception {
        long task = card(member);
        long comment = details.addComment(team, task, new TaskDtos.CommentRequest("댓글", null), leader).get(0).id();

        overlap(() -> details.deleteComment(team, task, comment, leader),
                () -> details.react(team, task, comment, "👍", member))
                .failed(ErrorCode.TASK_COMMENT_NOT_FOUND);
    }

    // ── 시작 할 일 ───────────────────────────────────────

    @Test
    void 개발_템플릿은_시작_할_일이_들어_있고_다음_카드_번호가_이어져요() {
        long dev = teams.createWithStarter(new TeamDto.CreateRequest("새 팀", null, "DEV", null), leader).team().id();
        long blank = teams.createWithStarter(new TeamDto.CreateRequest("빈 팀", null, "BLANK", null), leader).team().id();

        assertThat(count("""
                select count(*) from tasks t join task_columns c on c.id = t.column_id
                 where t.team_id = ? and c.stage = 'TODO' and t.created_by is null""", dev)).isEqualTo(5);
        assertThat(tasks.board(dev, leader).columns().getFirst().tasks()).extracting(TaskDtos.Task::title)
                .startsWith("GitHub 저장소 연결하기", "개발 환경 맞추기");
        assertThat(tasks.create(dev, new TaskDtos.CreateRequest("카드", null, null, null), leader).number()).isEqualTo(6);
        assertThat(count("select count(*) from tasks where team_id = ?", blank)).isZero();
    }

    // ── 팀 삭제 ─────────────────────────────────────────

    @Test
    void 팀장을_넘기는_중에_지우면_이미_팀장이_아니에요() throws Exception {
        overlap(() -> members.transferLeader(team, leader, manager, "관리자"), run(() -> teams.delete(team, leader)))
                .failed(ErrorCode.LEADER_ONLY);

        assertThat(count("select count(*) from teams where id = ?", team)).isEqualTo(1);
    }

    /** 팀장 넘기기가 id 가 작은 팀원 행만 잠근 순간에 팀 삭제가 들어와요. 교착 없이 "팀원이 있어요" 로 끝나야 해요 */
    private void deleteWhileLocking(long lower, long higher, long by) throws Exception {
        long target = by == leader ? team : jdbc.queryForObject("select max(id) from teams", Long.class);

        midway(() -> memberRepository.findForUpdate(target, lower),
                run(() -> teams.delete(target, by)),
                () -> memberRepository.findForUpdate(target, higher)).failed(ErrorCode.TEAM_HAS_MEMBERS);

        assertThat(count("select count(*) from teams where id = ?", target)).isEqualTo(1);
    }

    @Test
    void 팀_삭제는_팀원_행을_user_id_순으로_잠가요_팀장_id_가_작을_때() throws Exception {
        deleteWhileLocking(leader, manager, leader);
    }

    @Test
    void 팀_삭제는_팀원_행을_user_id_순으로_잠가요_팀장_id_가_클_때() throws Exception {
        // 관리자 id 가 팀장보다 작은 팀
        team("DEV", manager, leader, member);

        deleteWhileLocking(leader, manager, manager);
    }

    @Test
    void 담당자가_있는_할_일을_만드는_중에_팀을_지워도_교착이_없어요() throws Exception {
        // 할 일 만들기: 담당자의 팀원 행 → 팀 행. 그 사이에 팀 삭제가 들어와요
        midway(() -> taskRepository.holdMember(team, member),
                run(() -> teams.delete(team, leader)),
                () -> tasks.create(team, new TaskDtos.CreateRequest("카드", null, member, null), leader)).failed(ErrorCode.TEAM_HAS_MEMBERS);

        assertThat(count("select count(*) from tasks where team_id = ?", team)).isEqualTo(1);
    }

    @Test
    void 팀을_지우면_여행_대표_사진과_사진첩_파일도_지워요() {
        jdbc.update("insert into trip_info (team_id, cover_storage_key) values (?, 'cover-key')", team);
        jdbc.update("""
                insert into trip_photos (team_id, token, storage_key, mime_type, taken_on)
                values (?, 'token-1', 'photo-key', 'image/png', current_date)""", team);

        jdbc.update("delete from team_members where team_id = ? and user_id <> ?", team, leader); // 혼자 남은 팀만 지워요

        teams.delete(team, leader);

        verify(storage).deleteQuietly("cover-key");
        verify(storage).deleteQuietly("photo-key");
    }

    @Test
    void 대표_사진을_동시에_바꿔도_앞_사람의_파일이_남지_않아요() throws Exception {
        long travel = team("TRAVEL", leader, manager, member);
        jdbc.update("insert into trip_info (team_id, cover_storage_key) values (?, 'old-key')", travel);
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", png);

        // 앞 사람이 잠그고 이전 사진을 읽은 뒤, 아직 안 바꾼 순간에 뒷사람이 들어와요
        midway(() -> assertThat(tripRepository.lockCover(travel)).isEqualTo("old-key"),
                () -> trips.uploadCover(travel, manager, file),
                () -> tripRepository.updateCover(travel, "a".repeat(32), "a-key", "image/png")).ok();

        verify(storage).deleteQuietly("a-key");
    }

    // ── 가입·나가기 ─────────────────────────────────────────

    @Test
    void 검토자를_강등하는_중에_수락하면_거절해요() throws Exception {
        long applicant = user("신청자");
        String slug = jdbc.queryForObject("select slug from teams where id = ?", String.class, team);
        long request = joins.submit(slug, applicant).requestId();

        overlap(() -> members.changeRole(team, leader, manager, "MEMBER"),
                run(() -> joins.approve(team, request, manager)))
                .failed(ErrorCode.MANAGER_ONLY);

        assertThat(count("select count(*) from team_members where team_id = ? and user_id = ?", team, applicant)).isZero();
    }

    @Test
    void 팀장을_넘기는_중에_넘기며_나가면_팀원으로_나가고_팀장은_한_명이에요() throws Exception {
        long other = user("넷째");
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MANAGER')", team, other);

        overlap(() -> members.transferLeader(team, leader, other, "넷째"),
                () -> members.leave(team, leader, manager, "관리자")).ok();

        assertThat(jdbc.queryForList("select user_id from team_members where team_id = ? and role = 'LEADER'",
                Long.class, team)).containsExactly(other);
        assertThat(count("select count(*) from team_members where team_id = ? and user_id = ?", team, leader)).isZero();
    }

    @Test
    void 넘겨받을_사람을_골라_나가면_내가_팀장이_아니어도_user_id_순으로_잠가요() throws Exception {
        // 팀장 넘기기(관리자 → 팀원)가 id 가 작은 관리자 행만 잠근 순간에, 팀원이 "관리자에게 넘기고 나가기"
        midway(() -> memberRepository.findForUpdate(team, manager),
                () -> members.leave(team, member, manager, "관리자"),
                // 나가기는 관리자 행에서 기다리는 중이라, 팀원 행은 아직 잠기지도 지워지지도 않았어요
                () -> assertThat(jdbc.queryForList(
                        "select 1 from team_members where team_id = ? and user_id = ? for update nowait",
                        Integer.class, team, member)).hasSize(1)).ok();
    }
}

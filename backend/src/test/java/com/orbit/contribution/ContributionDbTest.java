package com.orbit.contribution;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.orbit.contribution.ContributionDtos.Activity;
import com.orbit.contribution.ContributionDtos.Kind;

/**
 * 기여도·파일 검토 SQL 을 진짜 DB 로 확인해요 (다시 열기·반려·자동 승인·새 버전·휴지통).
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class ContributionDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired ContributionRepository repo;

    long team, leader, member, done, review;

    @BeforeEach
    void setUp() {
        String tag = Long.toString(System.nanoTime());
        leader = id("insert into users (email, name) values (?, '팀장') returning id", "lead" + tag + "@t.test");
        member = id("insert into users (email, name) values (?, '팀원') returning id", "mem" + tag + "@t.test");
        team = id("insert into teams (name, template) values (?, 'DEV') returning id", "기여" + tag);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER'), (?, ?, 'MEMBER')",
                team, leader, team, member);
        done = id("insert into task_columns (team_id, name, position, is_done, stage) values (?, '완료', 4, true, 'DONE') returning id", team);
        review = id("insert into task_columns (team_id, name, position, stage) values (?, '검토 중', 3, 'REVIEW') returning id", team);
    }

    long id(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    /** 팀원이 만들고 맡은 카드를 팀장이 승인 (approved = true) */
    long task(int number, boolean approved, Long reviewer) {
        return id("""
                insert into tasks (team_id, number, column_id, title, assignee_id, created_by, reviewer_id,
                                   completed_at, approved_at, submitted_at)
                values (?, ?, ?, ?, ?, ?, ?, case when ? then now() end, case when ? then now() end, now() - interval '1 hour')
                returning id""", team, number, approved ? done : review, "카드" + number, member, member, reviewer,
                approved, approved);
    }

    long file(String name, long uploader, int versions) {
        long f = id("insert into files (team_id, name, uploaded_by) values (?, ?, ?) returning id", team, name, uploader);
        for (int v = 1; v <= versions; v++) {
            long ver = id("insert into file_versions (file_id, version_no, storage_key, size_bytes, uploaded_by) values (?, ?, 'k', 10, ?) returning id",
                    f, v, uploader);
            jdbc.update("update files set current_version_id = ? where id = ?", ver, f);
        }
        return f;
    }

    /** 카드에 제출 기록을 남기고 파일을 붙여요. minutesAgo: 몇 분 전 제출인지 (승인은 방금) */
    long attachToSubmission(long taskId, long fileId, int minutesAgo) {
        long ev = id("insert into task_events (task_id, actor_id, kind, created_at) values (?, ?, 'SUBMITTED', now() - make_interval(mins => ?)) returning id",
                taskId, member, minutesAgo);
        jdbc.update("insert into task_event_files (event_id, file_id) values (?, ?)", ev, fileId);
        return ev;
    }

    long attachToSubmission(long taskId, long fileId) {
        return attachToSubmission(taskId, fileId, 30);
    }

    /** 예전 검토 화면에서 남긴 검토 기록 (지금은 화면이 없지만 남아 있는 기록은 그대로 따라요) */
    void reviewed(long fileId, String status) {
        jdbc.update("""
                insert into file_reviews (file_id, status, reviewer_id, reviewed_at) values (?, ?, ?, now())
                on conflict (file_id) do update set status = excluded.status, reviewed_at = excluded.reviewed_at
                """, fileId, status, leader);
    }

    List<Activity> of(Kind kind) {
        return repo.activities(team, null, true).stream().filter(a -> a.kind() == kind).toList();
    }

    @Test
    void 승인된_카드는_완료와_검증으로_잡히고_다시_열면_둘_다_빠진다() {
        long t = task(1, true, leader);
        task(2, false, null); // 검토 중: 완료·검증 없음

        assertThat(of(Kind.TASK_DONE)).extracting(Activity::taskId).containsExactly(t);
        assertThat(of(Kind.REVIEW)).singleElement().satisfies(a -> {
            assertThat(a.userId()).isEqualTo(leader);
            assertThat(a.counterpartId()).isEqualTo(member);
        });
        assertThat(of(Kind.TASK_CREATED)).hasSize(2);

        // 다시 열기 (TaskRepository.reopen 과 같은 변경)
        jdbc.update("update tasks set completed_at = null, approved_at = null, submitted_at = null, column_id = ? where id = ?", review, t);
        assertThat(of(Kind.TASK_DONE)).isEmpty();
        assertThat(of(Kind.REVIEW)).isEmpty();

        // 지운 카드는 생성에서도 빠져요
        jdbc.update("delete from tasks where id = ?", t);
        assertThat(of(Kind.TASK_CREATED)).hasSize(1);
    }

    @Test
    void 끝난_회의에_10분_넘게_있었던_사람만_참석으로_센다() {
        long m = id("""
                insert into meetings (team_id, title, started_at, ended_at)
                values (?, '주간 회의', now() - interval '1 hour', now() - interval '10 minutes') returning id""", team);
        // 팀장: 40분 넘게, 팀원: 두 번 들락날락 합쳐 12분 (5분 + 7분)
        jdbc.update("insert into meeting_participants (meeting_id, user_id, joined_at, left_at) values (?, ?, now() - interval '55 minutes', null)", m, leader);
        jdbc.update("insert into meeting_participants (meeting_id, user_id, joined_at, left_at) values (?, ?, now() - interval '50 minutes', now() - interval '45 minutes')", m, member);
        jdbc.update("insert into meeting_participants (meeting_id, user_id, joined_at, left_at) values (?, ?, now() - interval '30 minutes', now() - interval '23 minutes')", m, member);
        // 아직 안 끝난 회의는 세지 않아요
        long live = id("insert into meetings (team_id, title, started_at) values (?, '진행 중', now() - interval '30 minutes') returning id", team);
        jdbc.update("insert into meeting_participants (meeting_id, user_id, joined_at) values (?, ?, now() - interval '30 minutes')", live, leader);

        assertThat(of(Kind.MEETING)).extracting(Activity::userId).containsExactlyInAnyOrder(leader, member);
        assertThat(of(Kind.MEETING)).allSatisfy(a -> {
            assertThat(a.refId()).isEqualTo(m);
            assertThat(a.refTitle()).isEqualTo("주간 회의");
        });

        // 팀원이 3분만 있었다면 빠져요
        jdbc.update("delete from meeting_participants where meeting_id = ? and user_id = ? and joined_at > now() - interval '40 minutes'", m, member);
        assertThat(of(Kind.MEETING)).extracting(Activity::userId).containsExactly(leader);
    }

    @Test
    void 커밋은_한_사람과_함께_고친_사람에게_한_번씩_잡히고_머지_커밋은_빠진다() {
        long repo = id("insert into github_repos (team_id, owner, name) values (?, 'team', 'app') returning id", team);
        long t = task(7, false, null);
        long c = id("""
                insert into github_commits (repo_id, sha, message, author_user_id, committed_at)
                values (?, 'a1', '로그인 화면 #7' || chr(10) || '자세한 설명', ?, now()) returning id""", repo, leader);
        jdbc.update("insert into commit_coauthors (commit_id, user_id, edited_lines) values (?, ?, 12), (?, ?, 3)", c, member, c, leader);
        jdbc.update("insert into commit_tasks (commit_id, task_id, action) values (?, ?, 'REF')", c, t);
        id("insert into github_commits (repo_id, sha, message, author_user_id, committed_at) values (?, 'b2', 'Merge branch dev', ?, now()) returning id", repo, leader);

        assertThat(of(Kind.CODE)).extracting(Activity::userId).containsExactlyInAnyOrder(leader, member);
        assertThat(of(Kind.CODE)).allSatisfy(a -> {
            assertThat(a.refTitle()).isEqualTo("로그인 화면 #7");
            assertThat(a.taskId()).isEqualTo(t);
        });
    }

    @Test
    void 기한_안에_제출했는지를_완료에_붙여_준다() {
        long onTime = task(1, true, leader);
        long late = task(2, true, leader);
        long noDue = task(3, true, leader);
        // 제출(완료) 시각은 방금. 기한이 내일이면 기한 안, 어제면 넘김
        jdbc.update("update tasks set completed_at = now(), due_at = now() + interval '1 day' where id = ?", onTime);
        jdbc.update("update tasks set completed_at = now(), due_at = now() - interval '1 day' where id = ?", late);

        assertThat(of(Kind.TASK_DONE)).extracting(Activity::taskId, Activity::onTime)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple(onTime, true),
                        org.assertj.core.groups.Tuple.tuple(late, false), org.assertj.core.groups.Tuple.tuple(noDue, null));
        assertThat(of(Kind.REVIEW)).extracting(Activity::onTime).containsOnlyNulls();
    }

    @Test
    void 파일은_올리기만_해서는_안_잡히고_예전_검토_기록은_따르며_휴지통이면_빠진다() {
        long f = file("기획서.pdf", member, 3);
        assertThat(of(Kind.FILE)).isEmpty();

        reviewed(f, "APPROVED");
        assertThat(of(Kind.FILE)).singleElement().satisfies(a -> {
            assertThat(a.userId()).isEqualTo(member);
            assertThat(a.fileId()).isEqualTo(f);
        });

        jdbc.update("update files set name = '기획서_최종.pdf' where id = ?", f);
        assertThat(of(Kind.FILE)).hasSize(1); // 새 버전 3개·이름 바꾸기에도 한 번

        reviewed(f, "REJECTED");
        assertThat(of(Kind.FILE)).isEmpty();

        reviewed(f, "APPROVED");
        jdbc.update("update files set deleted_at = now() where id = ?", f);
        assertThat(of(Kind.FILE)).isEmpty();
    }

    @Test
    void 승인된_제출에_붙은_파일은_잡히고_카드를_다시_열면_빠진다() {
        long t = task(1, true, leader);
        long f = file("결과.zip", member, 1);
        attachToSubmission(t, f);

        assertThat(of(Kind.FILE)).singleElement().satisfies(a -> {
            assertThat(a.taskId()).isEqualTo(t);
            assertThat(a.userId()).isEqualTo(member);
        });

        jdbc.update("update tasks set completed_at = null, approved_at = null where id = ?", t);
        assertThat(of(Kind.FILE)).isEmpty();
    }

    @Test
    void 제출한_버전을_올린_사람에게_파일_기여가_돌아간다() {
        long t = task(1, true, leader);
        long f = file("보고서.pdf", leader, 1); // 처음 올린 사람은 팀장
        long second = id("insert into file_versions (file_id, version_no, storage_key, size_bytes, uploaded_by) values (?, 2, 'k', 10, ?) returning id",
                f, member);
        long ev = attachToSubmission(t, f);
        assertThat(of(Kind.FILE)).isEmpty(); // 버전을 모르면 처음 올린 사람 = 승인한 사람이라 빠져요

        jdbc.update("update task_event_files set file_version_id = ? where event_id = ?", second, ev);

        assertThat(of(Kind.FILE)).singleElement().satisfies(a -> assertThat(a.userId()).isEqualTo(member));
    }

    @Test
    void 반려된_예전_제출에만_붙은_파일은_잡지_않는다() {
        long t = task(1, true, leader);
        long wrong = file("잘못 올린 파일.zip", member, 1);
        long right = file("최종본.zip", member, 1);
        attachToSubmission(t, wrong, 90); // 첫 제출 → 반려됨
        attachToSubmission(t, right, 30); // 다시 제출 → 승인됨

        assertThat(of(Kind.FILE)).extracting(Activity::fileId).containsExactly(right);
    }

    @Test
    void 제출을_취소하고_파일_없이_다시_낸_카드는_취소한_제출의_파일을_잡지_않는다() {
        long t = task(1, true, leader);
        long canceled = file("취소한 파일.zip", member, 1);
        attachToSubmission(t, canceled, 90); // 첫 제출 → 담당자가 취소
        jdbc.update("insert into task_events (task_id, actor_id, kind, created_at) values (?, ?, 'CANCELED', now() - interval '60 minutes')",
                t, member);
        jdbc.update("insert into task_events (task_id, actor_id, kind, created_at) values (?, ?, 'SUBMITTED', now() - interval '30 minutes')",
                t, member);

        assertThat(of(Kind.FILE)).isEmpty();
    }

    @Test
    void 본인이_승인한_카드의_첨부는_잡지_않는다() {
        long t = task(1, true, member); // 담당자가 스스로 승인 (관리자 혼자일 때)
        long f = file("내 파일.pdf", member, 1);
        attachToSubmission(t, f);

        assertThat(of(Kind.FILE)).isEmpty();
        assertThat(of(Kind.REVIEW)).singleElement().satisfies(a -> assertThat(a.userId()).isEqualTo(a.counterpartId()));
    }
}

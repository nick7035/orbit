package com.orbit.code;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.GitHubException;
import com.orbit.github.TeamRepoRepository;

/**
 * 코드 공간의 불러오기·커밋·동시 편집이 겹쳐도 사용자의 코드가 사라지지 않는지. GitHub 은 가짜예요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_code" DB 를 새로 만들어 써요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class CodeWorkspaceDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_code";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    private static final String BRANCH = "feature";

    @MockitoBean GitHubClient github;
    @MockitoBean GitHubAccountService accounts;
    @MockitoSpyBean CodeDocRepository docs;

    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired TeamRepoRepository repos;
    @Autowired CodeService code;
    @Autowired LiveDocService live;
    @Autowired CodeGitService git;
    @Autowired CodeBranchService branches;

    private long me;
    private long team;
    private long repo;

    // 가짜 GitHub: 경로 → 지문, 지문 → 내용 (글자가 아니면 null)
    private final Map<String, String> remote = new LinkedHashMap<>();
    private final Map<String, String> blobs = new HashMap<>();
    private final Map<String, Long> sizes = new HashMap<>(); // 없으면 10
    private int heads;
    private String head;
    private Runnable duringList;
    private Runnable duringFetch;
    private Runnable duringCommit;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, teams restart identity cascade");
        me = jdbc.queryForObject("insert into users (email, name) values ('me@x.com', '나') returning id", Long.class);
        team = jdbc.queryForObject("insert into teams (name, template) values ('팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, me);
        repo = repos.insert(team, "o", "r", "main", me);
        remote.clear();
        blobs.clear();
        sizes.clear();
        head = "h0";
        duringList = duringFetch = duringCommit = null;

        when(accounts.token(anyLong())).thenReturn("token");
        GitHubClient.RepoInfo info = mock(GitHubClient.RepoInfo.class);
        when(info.push()).thenReturn(true);
        when(github.repo(anyString(), anyString())).thenReturn(info);
        when(github.branchHead(anyString(), anyString(), anyString())).thenAnswer(i -> head);
        when(github.listFiles(anyString(), anyString(), anyString())).thenAnswer(i -> {
            List<GitHubClient.RemoteFile> out = new ArrayList<>();
            remote.forEach((path, sha) -> out.add(new GitHubClient.RemoteFile(path, sha, sizes.getOrDefault(path, 10L), "100644")));
            duringList = run(duringList);
            return out;
        });
        when(github.blobText(anyString(), anyString(), anyString())).thenAnswer(i -> {
            duringFetch = run(duringFetch);
            return blobs.get(i.<String>getArgument(2));
        });
        when(github.commitFiles(anyString(), anyString(), anyString(), anyString(), any(), anyString())).thenAnswer(i -> {
            for (GitHubClient.FileChange c : i.<List<GitHubClient.FileChange>>getArgument(4)) {
                if (c.content() == null) {
                    remote.remove(c.path());
                } else {
                    put(c.path(), c.content());
                }
            }
            String sha = advance();
            duringCommit = run(duringCommit);
            return sha;
        });
    }

    private static Runnable run(Runnable hook) {
        if (hook != null) {
            hook.run();
        }
        return null;
    }

    // ── 도우미 ────────────────────────────────────────────────

    private void put(String path, String content) {
        String sha = GitHubClient.blobSha(content);
        remote.put(path, sha);
        blobs.put(sha, content);
    }

    private String advance() {
        head = "h" + (++heads);
        return head;
    }

    /** 팀원이 GitHub 에 올렸어요 */
    private void push(String path, String content) {
        put(path, content);
        advance();
    }

    private void pull() {
        git.pull(team, repo, BRANCH, me);
    }

    private void commit() {
        git.commit(team, repo, new CodeGitDtos.CommitRequest(BRANCH, "커밋", null, null), me);
    }

    private long create(String path, String content) {
        return code.create(team, new CodeDtos.CreateFileRequest(repo, BRANCH, path, content), me).id();
    }

    private CodeDocRepository.Doc doc(String path) {
        return docs.findByPath(team, repo, BRANCH, path).orElse(null);
    }

    private long id(String path) {
        return doc(path).id();
    }

    private String content(String path) {
        return doc(path).content();
    }

    private String status(String path) {
        return doc(path).status();
    }

    /** 화면에서 글자를 치고 아직 저장하지 않았어요 */
    private long append(long docId) {
        String rev = docs.live(docId).orElseThrow().rev();
        return live.append(docId, me, new CodeDtos.AppendRequest(rev, "AAAA", "c", 1, 1)).seq();
    }

    /** 화면에서 고치고 저장했어요 */
    private void type(long docId, String text) {
        long seq = append(docId);
        live.save(docId, me, new CodeDtos.SaveRequest(docs.live(docId).orElseThrow().rev(), seq, text, "c"));
    }

    private int authors(String path) {
        return jdbc.queryForObject("select count(*) from code_doc_authors where document_id = ?", Integer.class, id(path));
    }

    /** 예전 버그가 남긴 모양: 고친 사람 없이 내용만 GitHub 과 달라요 */
    private long broken(String path, String local, String baseSha) {
        long docId = docs.insert(team, repo, BRANCH, path, local, baseSha, me);
        jdbc.update("update code_documents set content_sha = ? where id = ?", GitHubClient.blobSha(local), docId);
        return docId;
    }

    // ── H-18: 정상으로 고친 코드는 되돌리지 않아요 ─────────────────

    @Test
    void 커밋_직후에_다시_고쳐도_불러오기가_되돌리지_않아요() {
        push("a.txt", "1\n");
        pull();
        type(id("a.txt"), "2\r\n");
        commit();
        type(id("a.txt"), "3\r\n"); // 10초 안이라 집계는 건너뛰어요

        assertThat(authors("a.txt")).isEqualTo(1);
        pull();
        assertThat(content("a.txt")).isEqualTo("3\r\n");
    }

    @Test
    void 지우고_같은_이름으로_다시_만든_파일은_그대로예요() {
        push("a.txt", "옛 내용\n");
        pull();
        code.delete(id("a.txt"), me);
        create("a.txt", "새 내용\r\n");

        assertThat(authors("a.txt")).isEqualTo(1);
        pull();
        assertThat(content("a.txt")).isEqualTo("새 내용\r\n");
        assertThat(status("a.txt")).isEqualTo("M");
    }

    @Test
    void 지운_파일_이름으로_바꾼_파일은_그대로예요() {
        push("a.txt", "A\r\n");
        push("b.txt", "B\n");
        pull();
        jdbc.update("delete from code_doc_authors");
        code.delete(id("b.txt"), me);
        code.rename(id("a.txt"), "b.txt", me);

        assertThat(authors("b.txt")).isEqualTo(1);
        pull();
        assertThat(content("b.txt")).isEqualTo("A\r\n");
    }

    @Test
    void 불러오는_동안_고친_파일은_되돌리지_않아요() {
        push("a.txt", "a\n");
        long docId = broken("a.txt", "a\r\n", remote.get("a.txt"));
        duringFetch = () -> type(docId, "내가 방금 쓴 코드\r\n");

        pull();

        assertThat(content("a.txt")).isEqualTo("내가 방금 쓴 코드\r\n");
    }

    @Test
    void 기록이_없어도_내용이_다르면_사용자의_코드로_봐요() {
        push("a.txt", "a\n");
        broken("a.txt", "내 코드\r\n", remote.get("a.txt"));

        pull();

        assertThat(content("a.txt")).isEqualTo("내 코드\r\n");
    }

    @Test
    void 줄바꿈만_다른_예전_흔적은_GitHub_내용으로_되돌려요() {
        push("a.txt", "a\nb\n");
        broken("a.txt", "a\r\nb\r\n", remote.get("a.txt"));

        pull();

        assertThat(content("a.txt")).isEqualTo("a\nb\n");
        assertThat(status("a.txt")).isNull();
    }

    @Test
    void 저장_안_된_편집이_있으면_흔적처럼_보여도_두어요() {
        push("a.txt", "a\n");
        long docId = broken("a.txt", "a\r\n", remote.get("a.txt"));
        append(docId);
        jdbc.update("delete from code_doc_authors");

        pull();

        assertThat(content("a.txt")).isEqualTo("a\r\n");
    }

    @Test
    void 글자가_아닌_파일이_깨져_들어온_흔적은_빼요() {
        remote.put("run.bat", "cp949");
        remote.put("mine.txt", "cp949b");
        advance();
        broken("run.bat", "echo ��", "cp949");
        broken("mine.txt", "다시 쓴 내용\r\n", "cp949b");

        pull();

        assertThat(doc("run.bat")).isNull();
        assertThat(content("mine.txt")).isEqualTo("다시 쓴 내용\r\n");
    }

    // ── H-23: 커밋하는 동안 바뀐 것 ───────────────────────────

    /** 관계없는 파일이 올라와서 불러오기가 실제로 돌게 해요 */
    private void pullAfterSomeoneElse() {
        push("other.txt", "다른 사람\n" + heads + "\n");
        pull();
    }

    @Test
    void 커밋하는_동안_이름을_바꿔도_새_파일이_남아요() {
        push("a.txt", "1\n");
        pull();
        type(id("a.txt"), "2\n");
        duringCommit = () -> code.rename(id("a.txt"), "c.txt", me);

        commit();

        assertThat(status("a.txt")).isEqualTo("D"); // GitHub 의 a.txt 는 다음 커밋에서 지워요
        assertThat(status("c.txt")).isEqualTo("A");
        pullAfterSomeoneElse();
        assertThat(content("c.txt")).isEqualTo("2\n");
        assertThat(status("c.txt")).isEqualTo("A");
        assertThat(status("a.txt")).isEqualTo("D");
    }

    @Test
    void 커밋하는_동안_새_파일을_지우면_다음_커밋에서_지워요() {
        push("a.txt", "1\n");
        pull();
        create("n.txt", "새 파일\n");
        duringCommit = () -> code.delete(id("n.txt"), me);

        commit();

        assertThat(status("n.txt")).isEqualTo("D");
        pullAfterSomeoneElse();
        assertThat(status("n.txt")).isEqualTo("D");
        commit();
        assertThat(remote).doesNotContainKey("n.txt");
        assertThat(doc("n.txt")).isNull();
    }

    @Test
    void 지우는_커밋_중에_다시_만들면_새_파일이에요() {
        push("a.txt", "1\n");
        pull();
        code.delete(id("a.txt"), me);
        duringCommit = () -> create("a.txt", "다시\n");

        commit();

        assertThat(status("a.txt")).isEqualTo("A");
        pullAfterSomeoneElse();
        assertThat(content("a.txt")).isEqualTo("다시\n");
        assertThat(status("a.txt")).isEqualTo("A");
        assertThat(authors("a.txt")).isEqualTo(1);
    }

    @Test
    void 커밋하는_동안_더_고친_것은_고침으로_남아요() {
        push("a.txt", "1\n");
        pull();
        type(id("a.txt"), "2\n");
        duringCommit = () -> type(id("a.txt"), "3\n");

        commit();

        assertThat(status("a.txt")).isEqualTo("M");
        assertThat(authors("a.txt")).isEqualTo(1);
        pullAfterSomeoneElse();
        assertThat(content("a.txt")).isEqualTo("3\n");
        assertThat(status("a.txt")).isEqualTo("M");
    }

    @Test
    void 남은_변경이_없는_파일만_고친_사람을_지워요() {
        push("a.txt", "1\n");
        pull();
        type(id("a.txt"), "2\n");

        commit();

        assertThat(status("a.txt")).isNull();
        assertThat(authors("a.txt")).isZero();
    }

    @Test
    void 커밋_반영_전에_다른_불러오기가_끝나면_기준을_되돌리지_않아요() {
        push("a.txt", "1\n2\n3\n");
        pull();
        type(id("a.txt"), "내가\n2\n3\n");
        duringCommit = () -> {
            push("a.txt", "내가\n2\n팀원이\n");
            pull();
        };

        commit();

        assertThat(doc("a.txt").baseSha()).isEqualTo(remote.get("a.txt"));
        assertThat(repos.headSha(repo, BRANCH)).contains(head);
        pullAfterSomeoneElse();
        assertThat(content("a.txt")).isEqualTo("내가\n2\n팀원이\n");
        assertThat(status("a.txt")).isNull();
    }

    // ── H-23: 불러오는 동안 편집 ──────────────────────────────

    @Test
    void 불러오는_동안_안_고친_파일을_고치면_충돌_없이_합쳐져요() {
        push("a.txt", "1\n2\n3\n4\n5\n");
        pull();
        long docId = id("a.txt");
        push("a.txt", "원격\n2\n3\n4\n5\n");
        duringFetch = () -> type(docId, "1\n2\n3\n4\n여기\n");

        pull();

        assertThat(content("a.txt")).isEqualTo("원격\n2\n3\n4\n여기\n");
        assertThat(doc("a.txt").conflict()).isFalse();
    }

    @Test
    void 원격에서_지운_파일을_불러오는_동안_고치면_남아요() {
        push("a.txt", "1\n");
        push("b.txt", "1\n");
        pull();
        long docId = id("a.txt");
        remote.remove("a.txt");
        advance();
        duringList = () -> type(docId, "고쳤어요\n");

        pull();

        assertThat(content("a.txt")).isEqualTo("고쳤어요\n");
        assertThat(status("a.txt")).isEqualTo("A");
    }

    @Test
    void 지금_치고_있는_파일은_갈아_끼우지_않고_불러오기를_멈춰요() {
        push("a.txt", "1\n");
        push("b.txt", "1\n");
        pull();
        String synced = head;
        long docId = id("a.txt");
        append(docId);
        push("b.txt", "2\n");
        push("a.txt", "2\n");

        assertThatThrownBy(this::pull)
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessage()).contains("'a.txt' 를 지금 편집하고 있어요"));
        assertThat(content("a.txt")).isEqualTo("1\n");
        assertThat(content("b.txt")).isEqualTo("1\n"); // 전체를 되돌려요
        assertThat(repos.headSha(repo, BRANCH)).contains(synced);

        // 고친 사람이 저장하기 전에 나갔어요. 시간이 지나도 지우지 않고, 저장하면 합쳐서 불러와요
        jdbc.update("update code_live_updates set created_at = now() - interval '1 minute'");
        assertThatThrownBy(this::pull)
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessage()).contains("'a.txt' 에 아직 저장되지 않은 편집이 있어요"));
        jdbc.update("update code_documents set saved_seq = live_seq where id = ?", docId);
        pull();
        assertThat(content("a.txt")).isEqualTo("2\n");
    }

    @Test
    void 지금_치고_있는_파일은_원격에서_지워져도_지우지_않아요() {
        push("a.txt", "1\n");
        push("b.txt", "1\n");
        pull();
        append(id("a.txt"));
        remote.remove("a.txt");
        advance();

        assertThatThrownBy(this::pull).isInstanceOf(BusinessException.class);
        assertThat(content("a.txt")).isEqualTo("1\n");
    }

    // ── PR 합치기 ─────────────────────────────────────────────

    private CodeGitDtos.MergeResult merge(String seenHead) {
        when(github.pull(anyString(), anyString(), anyInt())).thenReturn(new GitHubClient.PullRequest(7, "제목", "", "open",
                false, false, BRANCH, "main", "me", "url", "", true, "clean", 1, 1, 1, 0, "o/r", "head7"));
        when(github.mergePull(any(), any(), anyInt(), any(), any(), any())).thenReturn("merged");
        return branches.merge(team, repo, 7, new CodeGitDtos.MergeRequest(null, true, seenHead), me);
    }

    @Test
    void PR_을_만든_뒤에_고친_것이_있으면_합쳐도_작업_공간을_남겨요() {
        push("a.txt", "1\n");
        push("b.txt", "1\n");
        pull();
        append(id("a.txt")); // 아직 본문으로 저장되지 않은 편집도요

        CodeGitDtos.MergeResult r = merge("head7");
        assertThat(r.branchDeleted()).isFalse();
        assertThat(r.branchNote()).contains("커밋하지 않은 변경이 1개");
        assertThat(doc("a.txt")).isNotNull();
        verify(github, never()).deleteBranch(any(), any(), any());

        jdbc.update("update code_documents set saved_seq = live_seq");
        r = merge("head7");
        assertThat(r.branchDeleted()).isTrue();
        assertThat(r.branchNote()).isNull();
        assertThat(doc("a.txt")).isNull();
    }

    @Test
    void 확인한_뒤에_새_커밋이_올라온_PR_은_합치지_않아요() {
        assertThatThrownBy(() -> merge("head6")).hasMessage(ErrorCode.PR_CHANGED.message());
        verify(github, never()).mergePull(any(), any(), anyInt(), any(), any(), any());
        merge("head7");
        verify(github).mergePull(any(), any(), anyInt(), any(), any(), eq("head7"));
    }

    // ── 못 가져온 파일 · 고른 뒤 바뀐 파일 ────────────────────────

    @Test
    void 너무_커진_파일은_옛_내용을_최신처럼_두지_않아요() {
        push("a.txt", "1\n");
        push("b.txt", "1\n");
        pull();
        type(id("b.txt"), "내가 고침\n");
        sizes.put("a.txt", 2_000_000L);
        sizes.put("b.txt", 2_000_000L);
        push("a.txt", "큰 것\n");
        push("b.txt", "큰 것\n");
        push("가".repeat(501), "긴 경로\n");

        CodeGitDtos.PullResult r = git.pull(team, repo, BRANCH, me);

        assertThat(r.skipped()).isEqualTo(3);
        assertThat(doc("a.txt")).isNull();
        assertThat(content("b.txt")).isEqualTo("내가 고침\n");
        assertThat(r.notes()).extracting(CodeGitDtos.Note::path).containsExactly("a.txt", "b.txt");
    }

    @Test
    void 옛_내용을_못_받으면_멈추고_아주_없으면_충돌로_남겨요() {
        push("a.txt", "1\n");
        pull();
        String base = doc("a.txt").baseSha();
        type(id("a.txt"), "");
        push("a.txt", "2\n");
        doThrow(new GitHubException(500, "잠깐 오류")).when(github).blobText(anyString(), anyString(), eq(base));
        assertThatThrownBy(this::pull).hasMessage("잠깐 오류");
        assertThat(content("a.txt")).isEmpty();

        doThrow(new GitHubException(404, "없음")).when(github).blobText(anyString(), anyString(), eq(base));
        pull();
        assertThat(doc("a.txt").conflict()).isTrue(); // 파일을 비운 변경이 말없이 사라지지 않아요
        assertThat(content("a.txt")).contains("2\n");
    }

    @Test
    void 고른_뒤에_지운_파일이_있으면_커밋하지_않아요() {
        push("a.txt", "1\n");
        pull();
        long docId = id("a.txt");
        type(docId, "2\n");
        var picked = List.of(new CodeGitDtos.Picked(docId, "a.txt", "M"));
        code.delete(docId, me);
        assertThatThrownBy(() -> git.commit(team, repo, new CodeGitDtos.CommitRequest(BRANCH, "커밋", List.of(docId), picked), me))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CODE_CHANGES_MOVED));
        assertThat(remote).containsKey("a.txt");
    }

    @Test
    void 불러와서_같아진_파일의_고친_사람은_지워요() {
        push("a.txt", "1\n");
        pull();
        type(id("a.txt"), "2\n");
        assertThat(authors("a.txt")).isEqualTo(1);
        push("a.txt", "2\n");
        pull();
        assertThat(authors("a.txt")).isZero();
    }

    @Test
    void zip_에_없는_파일은_하나씩_받고_글자가_아닌_파일은_건너뛰어요() {
        Map<String, String> zip = new HashMap<>();
        for (int i = 0; i < 20; i++) {
            put("f" + i + ".txt", "내용 " + i);
            zip.put("f" + i + ".txt", "내용 " + i);
        }
        zip.remove("f3.txt"); // export-ignore
        zip.put("f4.txt", null); // zip 에는 있지만 글자가 아님
        advance();
        when(github.zipTexts(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(zip);

        pull();

        assertThat(content("f3.txt")).isEqualTo("내용 3");
        assertThat(doc("f4.txt")).isNull();
        assertThat(docs.all(team, repo, BRANCH)).hasSize(19);
        verify(github, times(1)).blobText(anyString(), anyString(), anyString());
    }

    // ── 편집 세션 ─────────────────────────────────────────────

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    /** 내용을 갈아 끼워 새 세션을 시작하고, 그 세션의 변경을 하나 넣어요. 돌려주는 값: 새 세션 번호 */
    private String restart(long docId, int n) {
        return tx.execute(s -> {
            docs.lock(docId);
            String rev = docs.replace(docId, "n" + n, null, false, me);
            long seq = docs.nextSeq(docId, rev).orElseThrow();
            docs.insertUpdate(docId, seq, rev.getBytes(StandardCharsets.UTF_8), me);
            return rev;
        });
    }

    @Test
    void 스냅샷을_읽는_동안_새_세션이_시작돼도_섞이지_않아요() throws Exception {
        long docId = create("a.txt", "x");
        String rev = restart(docId, 0);
        CompletableFuture<?>[] other = new CompletableFuture<?>[1];
        doAnswer(inv -> {
            Object result = inv.callRealMethod();
            if (other[0] == null) {
                other[0] = CompletableFuture.runAsync(() -> restart(docId, 1));
                try {
                    other[0].get(700, TimeUnit.MILLISECONDS);
                } catch (TimeoutException expected) {
                    // 파일 행이 잠겨 있어서 기다려요
                }
            }
            return result;
        }).when(docs).live(docId);

        CodeDtos.LiveSnapshot snapshot = live.snapshot(docId, me);
        other[0].get(10, TimeUnit.SECONDS);

        assertThat(snapshot.rev()).isEqualTo(rev);
        assertThat(snapshot.updates()).extracting(CodeDtos.LiveUpdate::data).containsExactly(b64(rev));
    }

    @Test
    void 변경만_받을_때도_세션과_섞이지_않아요() throws Exception {
        long docId = create("a.txt", "x");
        restart(docId, 0);
        CompletableFuture<Void> writer = CompletableFuture.runAsync(() -> {
            for (int i = 1; i <= 300; i++) {
                restart(docId, i);
            }
        });
        while (!writer.isDone()) {
            String rev = jdbc.queryForObject("select live_rev from code_documents where id = ?", String.class, docId);
            try {
                assertThat(live.updatesAfter(docId, me, rev, 0))
                        .extracting(CodeDtos.LiveUpdate::data).containsOnly(b64(rev));
            } catch (BusinessException e) {
                assertThat(e.getMessage()).isEqualTo(ErrorCode.LIVE_STALE.message());
            }
        }
        writer.get(30, TimeUnit.SECONDS);
        assertThatThrownBy(() -> live.updatesAfter(docId, me, "없는 세션", 0)).isInstanceOf(BusinessException.class);
    }

    @Test
    void 그사이_지워진_파일은_없는_파일이라고_알려요() {
        long docId = create("a.txt", "x");
        String rev = docs.live(docId).orElseThrow().rev();
        code.delete(docId, me);

        String gone = ErrorCode.CODE_FILE_NOT_FOUND.message();
        assertThatThrownBy(() -> live.snapshot(docId, me)).hasMessage(gone);
        assertThatThrownBy(() -> live.updatesAfter(docId, me, rev, 0)).hasMessage(gone);
        assertThatThrownBy(() -> live.compact(docId, me, new CodeDtos.CompactRequest(rev, 1L, "AAAA"))).hasMessage(gone);
        assertThatThrownBy(() -> live.save(docId, me, new CodeDtos.SaveRequest(rev, 1L, "y", "c"))).hasMessage(gone);
    }
}

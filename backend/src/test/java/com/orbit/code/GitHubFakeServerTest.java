package com.orbit.code;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.github.BranchPolicy;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.GitHubException;
import com.orbit.github.TeamRepoRepository;
import com.orbit.team.TeamAccess;
import com.sun.net.httpserver.HttpServer;

import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** 로컬 HTTP 서버를 GitHub 처럼 응답하게 해서 확인해요 (실제 GitHub 요청은 없어요) */
class GitHubFakeServerTest {

    private record Answer(int status, byte[] body) {
    }

    private final Map<String, Answer> answers = new HashMap<>();
    private final List<String> requests = new ArrayList<>();
    private HttpServer server;
    private GitHubClient github;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String key = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            requests.add(key + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Answer a = answers.getOrDefault(key, new Answer(404, "{\"message\":\"Not Found\"}".getBytes()));
            exchange.sendResponseHeaders(a.status(), a.body().length);
            exchange.getResponseBody().write(a.body());
            exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        github = new GitHubClient(JsonMapper.builder().build(), url, url);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void answer(String key, int status, String json) {
        answers.put(key, new Answer(status, json.getBytes(StandardCharsets.UTF_8)));
    }

    // ── PR 만들기 오류 ────────────────────────────────────────

    private CodeBranchService branchService() {
        TeamRepoRepository repos = mock(TeamRepoRepository.class);
        when(repos.find(1, 2)).thenReturn(Optional.of(
                new TeamRepoRepository.TeamRepo(2, 1, "acme", "app", "main", null, null, null, null)));
        GitHubAccountService accounts = mock(GitHubAccountService.class);
        when(accounts.token(3)).thenReturn("token");
        return new CodeBranchService(repos, mock(CodeDocRepository.class), mock(CodeGitService.class), accounts,
                github, new BranchPolicy(repos), mock(TeamAccess.class), mock(RealtimeRelay.class),
                mock(PlatformTransactionManager.class));
    }

    private void validationFailed(String detail) {
        answer("POST /repos/acme/app/pulls", 422, """
                {"message":"Validation Failed","errors":[{"resource":"PullRequest","code":"custom","message":"%s"}],\
                "documentation_url":"https://docs.github.com/rest","status":"422"}""".formatted(detail));
    }

    private void createPull() {
        branchService().createPull(1, 2, new CodeGitDtos.CreatePullRequest("feature", "main", "제목", null), 3);
    }

    @Test
    void 이미_있는_PR_이면_PR_EXISTS() {
        validationFailed("A pull request already exists for acme:feature.");

        assertThatThrownBy(this::createPull).isInstanceOf(BusinessException.class)
                .hasMessage(ErrorCode.PR_EXISTS.message());
    }

    @Test
    void 다른_커밋이_없으면_커밋해_달라고_해요() {
        validationFailed("No commits between main and feature");

        assertThatThrownBy(this::createPull).isInstanceOf(BusinessException.class)
                .hasMessageContaining("다른 커밋이 없어요");
    }

    @Test
    void 오류_설명은_문자열_항목도_붙이고_500자까지() {
        answer("GET /repos/acme/app/git/blobs/s", 422,
                "{\"message\":\"Validation Failed\",\"errors\":[\"이유 하나\",{\"message\":\"" + "가".repeat(900) + "\"}]}");

        assertThatThrownBy(() -> github.blobText("t", "acme/app", "s")).isInstanceOfSatisfying(GitHubException.class,
                e -> {
                    assertThat(e.getMessage()).startsWith("GitHub 응답 422: Validation Failed: 이유 하나: 가가");
                    assertThat(e.getMessage()).hasSize("GitHub 응답 422: ".length() + 500);
                });
    }

    // ── 커밋의 파일 mode ──────────────────────────────────────

    private void commitAnswers() {
        answer("GET /repos/acme/app/git/commits/parent", 200, "{\"tree\":{\"sha\":\"base\"}}");
        answer("POST /repos/acme/app/git/trees", 201, "{\"sha\":\"tree\"}");
        answer("POST /repos/acme/app/git/commits", 201, "{\"sha\":\"commit\"}");
        answer("PATCH /repos/acme/app/git/refs/heads/feature", 200, "{}");
    }

    private String commit() {
        github.commitFiles("t", "acme/app", "feature", "parent", List.of(
                new GitHubClient.FileChange("run.sh", "echo", "a"),
                new GitHubClient.FileChange("link", "target", "b"),
                new GitHubClient.FileChange("new.txt", "x", null)), "메시지");
        return requests.stream().filter(r -> r.startsWith("POST /repos/acme/app/git/trees ")).findFirst().orElseThrow();
    }

    private static String entry(String path, String mode) {
        return "\"path\":\"" + path + "\",\"mode\":\"" + mode + "\"";
    }

    @Test
    void 실행_파일과_바로_가기의_mode_를_지켜요() {
        commitAnswers();
        answer("GET /repos/acme/app/git/trees/base", 200, """
                {"truncated":false,"tree":[
                {"path":"run.sh","type":"blob","mode":"100755","sha":"a","size":1},
                {"path":"link","type":"blob","mode":"120000","sha":"b","size":1}]}""");

        String tree = commit();

        assertThat(tree).contains(entry("run.sh", "100755"), entry("link", "120000"), entry("new.txt", "100644"));
    }

    @Test
    void 여기로_못_받은_최신_내용은_덮어쓰지_않아요() {
        commitAnswers();
        answer("GET /repos/acme/app/git/trees/base", 200, """
                {"truncated":false,"tree":[
                {"path":"run.sh","type":"blob","mode":"100755","sha":"새것","size":1},
                {"path":"link","type":"blob","mode":"120000","sha":"b","size":1},
                {"path":"new.txt","type":"blob","mode":"100644","sha":"c","size":1}]}""");

        assertThatThrownBy(this::commit).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CODE_NOT_SYNCED);
            assertThat(e.getMessage()).contains("run.sh, new.txt").doesNotContain("link");
        });
        assertThat(requests).noneMatch(r -> r.startsWith("POST"));
    }

    @Test
    void 이름만_바꾼_파일은_실행_권한을_이어받아요() {
        commitAnswers();
        String sha = GitHubClient.blobSha("echo");
        answer("GET /repos/acme/app/git/trees/base", 200,
                "{\"tree\":[{\"path\":\"run.sh\",\"type\":\"blob\",\"mode\":\"100755\",\"sha\":\"" + sha + "\"}]}");

        github.commitFiles("t", "acme/app", "feature", "parent", List.of(
                new GitHubClient.FileChange("run.sh", null, sha),
                new GitHubClient.FileChange("bin/run.sh", "echo", null)), "메시지");

        assertThat(requests).anyMatch(r -> r.contains(entry("bin/run.sh", "100755")));
    }

    @Test
    void 규칙으로_막힌_브랜치는_지웠다고_하지_않아요() {
        answer("DELETE /repos/acme/app/git/refs/heads/gone", 422, "{\"message\":\"Reference does not exist\"}");
        answer("DELETE /repos/acme/app/git/refs/heads/kept", 422, "{\"message\":\"Repository rule violations found\"}");

        github.deleteBranch("t", "acme/app", "gone");
        assertThatThrownBy(() -> github.deleteBranch("t", "acme/app", "kept")).isInstanceOf(GitHubException.class);
    }

    @Test
    void 트리가_잘려서_와도_mode_를_찾아요() {
        commitAnswers();
        // 잘린 응답 뒤에는 폴더를 하나씩 읽어요 (같은 주소라서 응답이 같으면 안 돼요)
        server.removeContext("/");
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String key = exchange.getRequestMethod() + " " + path;
            requests.add(key + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Answer a = answers.get(key);
            if (key.equals("GET /repos/acme/app/git/trees/base")) {
                String json = exchange.getRequestURI().getQuery() != null ? "{\"truncated\":true,\"tree\":[]}"
                        : "{\"tree\":[{\"path\":\"run.sh\",\"type\":\"blob\",\"mode\":\"100755\",\"sha\":\"a\"},"
                        + "{\"path\":\"link\",\"type\":\"blob\",\"mode\":\"120000\",\"sha\":\"b\"}]}";
                a = new Answer(200, json.getBytes(StandardCharsets.UTF_8));
            }
            exchange.sendResponseHeaders(a.status(), a.body().length);
            exchange.getResponseBody().write(a.body());
            exchange.close();
        });

        assertThat(commit()).contains(entry("run.sh", "100755"));
    }

    // ── zip ──────────────────────────────────────────────────

    @Test
    void zip_에_있지만_글자가_아니거나_큰_파일은_null_이고_없는_파일은_빠져요() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            Map<String, byte[]> files = Map.of("ok.txt", "ok".getBytes(), "cp949.bat", new byte[] {(byte) 0xC7},
                    "big.txt", "0123456789".getBytes());
            for (var f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry("acme-app-s/" + f.getKey()));
                zip.write(f.getValue());
                zip.closeEntry();
            }
        }
        answers.put("GET /repos/acme/app/zipball/s", new Answer(200, bytes.toByteArray()));

        Map<String, String> out = github.zipTexts("t", "acme/app", "s",
                Set.of("ok.txt", "cp949.bat", "big.txt", "ignored.txt"), 5);

        assertThat(out).containsOnlyKeys("ok.txt", "cp949.bat", "big.txt");
        assertThat(out).containsEntry("ok.txt", "ok").containsEntry("cp949.bat", null).containsEntry("big.txt", null);
    }

    // ── 빠른 파일 목록 (quickFiles) ───────────────────────────

    private void quickAnswers(boolean truncated) {
        answer("GET /repos/acme/app/git/commits/head", 200, "{\"tree\":{\"sha\":\"root\"}}");
        answer("GET /repos/acme/app/git/trees/root", 200, """
                {"truncated":%s,"tree":[
                {"path":"a.md","type":"blob","mode":"100644","sha":"a","size":3},
                {"path":"src","type":"tree","mode":"040000","sha":"t"},
                {"path":"sub","type":"commit","mode":"160000","sha":"c"},
                {"path":"src/b.md","type":"blob","mode":"100644","sha":"b","size":4}]}""".formatted(truncated));
    }

    @Test
    void quickFiles_는_요청_2번으로_파일만_돌려줘요() {
        quickAnswers(false);

        GitHubClient.QuickFiles result = github.quickFiles("t", "acme/app", "head");

        assertThat(result.truncated()).isFalse();
        assertThat(result.files()).extracting(GitHubClient.RemoteFile::path).containsExactly("a.md", "src/b.md");
        assertThat(requests).hasSize(2);
    }

    @Test
    void quickFiles_는_잘리면_받은_만큼만_돌려줘요() {
        quickAnswers(true);

        GitHubClient.QuickFiles result = github.quickFiles("t", "acme/app", "head");

        assertThat(result.truncated()).isTrue();
        assertThat(result.files()).hasSize(2);
        assertThat(requests).hasSize(2);
    }
}

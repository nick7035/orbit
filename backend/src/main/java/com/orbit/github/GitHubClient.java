package com.orbit.github;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * GitHub REST API. 토큰은 부를 때마다 넘겨요 (팀원마다 자기 계정으로 GitHub 을 써요).
 *
 * <p>응답 JSON 은 Map/List 로 바꿔서 돌려줘요. 실패하면 {@link GitHubException} (HTTP 상태 포함).
 */
@Component
public class GitHubClient {

    /** 파일 하나 바꾸기. content 가 null 이면 지우기. baseSha: 고치기 시작한 GitHub 내용의 지문 (새 파일이면 null) */
    public record FileChange(String path, String content, String baseSha) {
    }

    /** 저장소 파일 목록의 한 줄. mode: 100644 일반, 100755 실행 파일, 120000 바로 가기(심볼릭 링크) */
    public record RemoteFile(String path, String sha, long size, String mode) {
    }

    /** 이 토큰 주인 */
    public record GitHubUser(long id, String login, String avatarUrl) {
    }

    /** PR (목록·상세) */
    public record PullRequest(int number, String title, String body, String state, boolean merged, boolean draft,
                              String head, String base, String author, String url, String createdAt,
                              Boolean mergeable, String mergeableState, int commits, int changedFiles,
                              int additions, int deletions,
                              /* head 브랜치가 있는 저장소 "소유자/이름". 포크 저장소가 지워졌으면 null */ String headRepo,
                              /* head 브랜치의 마지막 커밋 */ String headSha) {
    }

    /** PR 의 바뀐 파일 */
    public record PullFile(String filename, String status, int additions, int deletions, String patch) {
    }

    /** 두 브랜치 비교 (PR 만들기 전) */
    /** 커밋 하나. message 는 첫 줄만, date 는 커밋한 시각(ISO), login·avatarUrl 은 GitHub 계정과 이어지지 않았으면 빈 값 */
    public record CommitInfo(String sha, List<String> parents, String message, String authorName, String login,
                             String avatarUrl, String date) {
    }

    public record Compare(List<String> commitMessages, List<PullFile> files) {
    }

    /** 내 권한으로 본 저장소 */
    public record RepoInfo(String fullName, String owner, String name, String defaultBranch,
                           boolean isPrivate, boolean push, boolean admin) {
    }

    private static final String UA = "Orbit";

    private final JsonMapper json;
    private final String api;
    private final String web;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final HttpClient follow = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    public GitHubClient(JsonMapper json,
                        @Value("${orbit.github.api:https://api.github.com}") String api,
                        @Value("${orbit.github.web:https://github.com}") String web) {
        this.json = json;
        this.api = trimSlash(api);
        this.web = trimSlash(web);
    }

    // ── 계정 연결 (OAuth) ────────────────────────────────────

    /** GitHub 로그인 화면 주소 */
    public String authorizeUrl(String clientId, String redirectUri, String state) {
        return web + "/login/oauth/authorize?client_id=" + enc(clientId) + "&redirect_uri=" + enc(redirectUri)
                + "&scope=" + enc("repo read:user") + "&state=" + enc(state) + "&allow_signup=true";
    }

    /** 받은 code 를 토큰으로 바꿔요. 돌려주는 값: [access_token, scope] */
    public String[] exchangeCode(String clientId, String clientSecret, String code, String redirectUri) {
        String form = "client_id=" + enc(clientId) + "&client_secret=" + enc(clientSecret)
                + "&code=" + enc(code) + "&redirect_uri=" + enc(redirectUri);
        HttpRequest req = HttpRequest.newBuilder(URI.create(web + "/login/oauth/access_token"))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("User-Agent", UA)
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> res = send(http, req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        Map<String, Object> body = readObject(res.body());
        String token = str(body, "access_token");
        if (token.isEmpty()) {
            String why = str(body, "error_description");
            throw new GitHubException(res.statusCode() == 200 ? 400 : res.statusCode(),
                    "GitHub 연결에 실패했어요: " + (why.isEmpty() ? str(body, "error") : why));
        }
        return new String[] {token, str(body, "scope")};
    }

    /** 연결 끊기: GitHub 쪽 권한도 지워요. 실패해도 괜찮아요 (GitHub 설정 > Applications 에서 직접 지울 수 있어요) */
    public void revoke(String clientId, String clientSecret, String token) {
        try {
            String basic = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
            HttpRequest req = HttpRequest.newBuilder(URI.create(api + "/applications/" + clientId + "/grant"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Basic " + basic)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", UA)
                    .method("DELETE", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("access_token", token))))
                    .build();
            http.send(req, HttpResponse.BodyHandlers.discarding());
        } catch (IOException | RuntimeException e) {
            // 무시해요
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 소셜 로그인용 프로필: 이름과 확인된 대표 이메일(없으면 null)까지 */
    public record GitHubProfile(long id, String login, String name, String avatarUrl, String email) {
    }

    /** 로그인 화면 주소 (권한 범위를 직접 정해요) */
    public String authorizeUrl(String clientId, String redirectUri, String state, String scope) {
        return web + "/login/oauth/authorize?client_id=" + enc(clientId) + "&redirect_uri=" + enc(redirectUri)
                + "&scope=" + enc(scope) + "&state=" + enc(state) + "&allow_signup=true";
    }

    public GitHubProfile profile(String token) {
        Map<String, Object> u = object(token, "GET", "/user", null);
        String email = null;
        try {
            for (Map<String, Object> e : list(token, "/user/emails")) {
                if (bool(e, "verified") && !str(e, "email").isEmpty() && (email == null || bool(e, "primary"))) {
                    email = str(e, "email");
                }
            }
        } catch (GitHubException ignored) {
            // user:email 권한이 없으면 이메일 없이 진행해요
        }
        String name = str(u, "name");
        return new GitHubProfile(num(u, "id"), str(u, "login"), name.equals("null") ? "" : name,
                str(u, "avatar_url"), email);
    }

    public GitHubUser user(String token) {
        Map<String, Object> u = object(token, "GET", "/user", null);
        return new GitHubUser(num(u, "id"), str(u, "login"), str(u, "avatar_url"));
    }

    // ── 저장소 ───────────────────────────────────────────────

    /** 내 권한으로 본 저장소. 없거나 볼 수 없으면 null */
    public RepoInfo repo(String token, String fullName) {
        try {
            return toRepo(object(token, "GET", "/repos/" + fullName, null));
        } catch (GitHubException e) {
            if (e.status() == 404 || e.status() == 403) {
                return null;
            }
            throw e;
        }
    }

    /** 내가 볼 수 있는 저장소 (최근에 바뀐 순, 최대 100개) */
    public List<RepoInfo> myRepos(String token) {
        List<RepoInfo> out = new ArrayList<>();
        for (Map<String, Object> r : list(token, "/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member")) {
            out.add(toRepo(r));
        }
        return out;
    }

    /** 브랜치의 최신 커밋 sha. 저장소가 비어 있거나 브랜치가 없으면 null */
    public String branchHead(String token, String fullName, String branch) {
        try {
            Map<String, Object> ref = object(token, "GET", "/repos/" + fullName + "/git/ref/heads/" + path(branch), null);
            return str(obj(ref, "object"), "sha");
        } catch (GitHubException e) {
            if (e.status() == 404 || e.status() == 409) {
                return null;
            }
            throw e;
        }
    }

    /** 불러올 때의 상한: 트리 요청 수와 파일 수. 넘으면 일부만 보고 지웠다고 판단하지 않게 통째로 그만둬요 */
    private static final int MAX_TREE_REQUESTS = 2_000;
    private static final int MAX_TREE_FILES = 100_000;

    /** 트리 하나 읽기. recursive 면 하위 폴더까지 한 번에 (GitHub 이 크면 truncated=true 로 잘라 보내요) */
    interface TreeFetch {
        Map<String, Object> tree(String sha, boolean recursive);
    }

    /** 커밋의 전체 파일 목록 (하위 폴더 포함). 목록이 완전하지 않으면 예외를 던져요 */
    public List<RemoteFile> listFiles(String token, String fullName, String commitSha) {
        Map<String, Object> commit = object(token, "GET", "/repos/" + fullName + "/git/commits/" + commitSha, null);
        return filesOfTree(token, fullName, str(obj(commit, "tree"), "sha"));
    }

    /** {@link #quickFiles} 의 결과. truncated 면 files 는 일부예요 */
    public record QuickFiles(List<RemoteFile> files, boolean truncated) {
    }

    /** 커밋의 파일 목록을 요청 2번으로만 읽어요. 저장소가 커서 잘리면 받은 만큼만 돌려줘요 (읽어 보기용) */
    public QuickFiles quickFiles(String token, String fullName, String commitSha) {
        Map<String, Object> commit = object(token, "GET", "/repos/" + fullName + "/git/commits/" + commitSha, null);
        Map<String, Object> tree = object(token, "GET",
                "/repos/" + fullName + "/git/trees/" + str(obj(commit, "tree"), "sha") + "?recursive=1", null);
        List<RemoteFile> files = new ArrayList<>();
        for (Map<String, Object> e : maps(tree.get("tree"))) {
            if ("blob".equals(str(e, "type"))) {
                files.add(new RemoteFile(str(e, "path"), str(e, "sha"), num(e, "size"), str(e, "mode")));
            }
        }
        return new QuickFiles(files, Boolean.TRUE.equals(tree.get("truncated")));
    }

    private List<RemoteFile> filesOfTree(String token, String fullName, String treeSha) {
        return collectFiles(treeSha, (sha, recursive) -> object(token, "GET",
                "/repos/" + fullName + "/git/trees/" + sha + (recursive ? "?recursive=1" : ""), null),
                MAX_TREE_REQUESTS, MAX_TREE_FILES);
    }

    static List<RemoteFile> collectFiles(String rootSha, TreeFetch fetch, int maxRequests, int maxFiles) {
        Map<String, Object> whole = fetch.tree(rootSha, true);
        List<RemoteFile> files = new ArrayList<>();
        if (!Boolean.TRUE.equals(whole.get("truncated"))) {
            for (Map<String, Object> e : maps(whole.get("tree"))) {
                if ("blob".equals(str(e, "type"))) {
                    files.add(new RemoteFile(str(e, "path"), str(e, "sha"), num(e, "size"), str(e, "mode")));
                }
            }
            return files;
        }
        // 잘렸어요: 폴더를 하나씩 위에서부터 읽어요 (submodule 인 commit 은 건너뛰어요)
        Deque<String[]> folders = new ArrayDeque<>();
        folders.add(new String[] {rootSha, ""});
        int requests = 1;
        while (!folders.isEmpty()) {
            String[] folder = folders.removeFirst();
            if (++requests > maxRequests) {
                throw tooBig();
            }
            Map<String, Object> tree = fetch.tree(folder[0], false);
            if (Boolean.TRUE.equals(tree.get("truncated"))) {
                throw tooBig(); // 폴더 하나도 다 못 받으면 완전한 목록을 만들 수 없어요
            }
            for (Map<String, Object> e : maps(tree.get("tree"))) {
                String path = folder[1] + str(e, "path");
                if ("blob".equals(str(e, "type"))) {
                    if (files.size() >= maxFiles) {
                        throw tooBig();
                    }
                    files.add(new RemoteFile(path, str(e, "sha"), num(e, "size"), str(e, "mode")));
                } else if ("tree".equals(str(e, "type"))) {
                    folders.add(new String[] {str(e, "sha"), path + "/"});
                }
            }
        }
        return files;
    }

    private static BusinessException tooBig() {
        return new BusinessException(ErrorCode.GITHUB_FAILED, "저장소가 너무 커서 불러올 수 없어요");
    }

    /** 파일 내용 (GitHub 에 저장된 바이트 그대로). UTF-8 글자가 아니면 null (예: CP949 .bat, 이미지) */
    public String blobText(String token, String fullName, String blobSha) {
        Map<String, Object> blob = object(token, "GET", "/repos/" + fullName + "/git/blobs/" + blobSha, null);
        String b64 = str(blob, "content").replaceAll("\\s", "");
        return utf8OrNull(Base64.getDecoder().decode(b64));
    }

    /**
     * 바이트를 UTF-8 로 엄격하게 읽어요. 깨지는 바이트(CP949 한글 등)나 NUL 이 있으면 null.
     * 그냥 new String(..., UTF_8) 으로 읽으면 깨진 글자가 � 로 바뀌고, 그대로 커밋되면 파일이 망가져요.
     */
    public static String utf8OrNull(byte[] data) {
        try {
            String s = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(data)).toString();
            return s.indexOf('\0') >= 0 ? null : s;
        } catch (java.nio.charset.CharacterCodingException e) {
            return null;
        }
    }

    /**
     * 커밋의 파일을 zip 하나로 받아 원하는 경로의 텍스트만 꺼내요 (파일마다 요청하는 것보다 훨씬 빨라요).
     * maxSize 보다 큰 파일, UTF-8 글자가 아닌 파일은 값이 null 이에요. zip 에 아예 없는 경로(export-ignore)는 결과에 없어요.
     * 주의: zip 은 .gitattributes 의 eol 설정대로 줄바꿈이 바뀌어 올 수 있어요 (eol=crlf → CRLF).
     * 그래서 받는 쪽에서 blob sha 를 맞춰 보고, 다르면 blobText 로 다시 받아야 해요.
     */
    public Map<String, String> zipTexts(String token, String fullName, String sha, Set<String> paths, long maxSize) {
        Map<String, String> out = new HashMap<>();
        HttpRequest req = HttpRequest.newBuilder(URI.create(api + "/repos/" + fullName + "/zipball/" + sha))
                .timeout(Duration.ofSeconds(180))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", UA)
                .GET().build();
        HttpResponse<InputStream> res = send(follow, req, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream body = res.body()) {
            if (res.statusCode() >= 300) {
                throw new GitHubException(res.statusCode(), "GitHub 에서 파일 묶음(zip)을 받지 못했어요 (" + res.statusCode() + ")");
            }
            try (ZipInputStream zin = new ZipInputStream(body, StandardCharsets.UTF_8)) {
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    if (e.isDirectory()) {
                        continue;
                    }
                    String name = e.getName();
                    int slash = name.indexOf('/'); // 맨 앞 "소유자-저장소-sha/" 폴더는 빼요
                    if (slash < 0) {
                        continue;
                    }
                    String p = name.substring(slash + 1);
                    if (!paths.contains(p)) {
                        continue;
                    }
                    byte[] data = zin.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxSize + 1));
                    out.put(p, data.length <= maxSize ? utf8OrNull(data) : null);
                }
            }
        } catch (IOException e) {
            throw new GitHubException(0, "GitHub 에서 파일 묶음(zip)을 받지 못했어요: " + e.getMessage());
        }
        return out;
    }

    /**
     * 파일들을 한 커밋으로 올리고 새 커밋 sha 를 돌려줘요.
     * parentSha 는 우리가 알고 있는 브랜치 최신 커밋이에요. 그사이 누가 올렸으면 실패해요(덮어쓰기 방지, 422/409).
     */
    public String commitFiles(String token, String fullName, String branch, String parentSha,
                              List<FileChange> changes, String message) {
        Map<String, Object> parent = object(token, "GET", "/repos/" + fullName + "/git/commits/" + parentSha, null);
        String baseTree = str(obj(parent, "tree"), "sha");

        // 원래 파일의 mode 를 지켜요 (실행 권한, 바로 가기)
        Set<String> changed = changes.stream().map(FileChange::path).collect(Collectors.toSet());
        Map<String, String> modes = new HashMap<>();
        Map<String, String> shas = new HashMap<>();
        for (RemoteFile f : filesOfTree(token, fullName, baseTree)) {
            if (changed.contains(f.path())) {
                shas.put(f.path(), f.sha());
                if (!f.mode().isEmpty()) {
                    modes.put(f.path(), f.mode());
                }
            }
        }
        // 불러오지 못하고 건너뛴 파일(너무 크거나 글자가 아님)을 옛 내용으로 덮지 않아요
        List<String> stale = changes.stream().filter(c -> !Objects.equals(shas.get(c.path()), c.baseSha()))
                .map(FileChange::path).toList();
        if (!stale.isEmpty()) {
            throw new BusinessException(ErrorCode.CODE_NOT_SYNCED, "GitHub 의 최신 내용을 여기로 받지 못한 파일이라 올리면 덮어써요: "
                    + String.join(", ", stale) + ". 이 파일은 빼고 커밋해 주세요");
        }
        // 이름만 바꾼 파일은 옛 경로의 mode 를 이어받아요 (옛 경로 지우기 + 새 경로 추가로 와요)
        Map<String, String> moved = new HashMap<>();
        for (FileChange c : changes) {
            if (c.content() == null && modes.containsKey(c.path())) {
                moved.put(c.baseSha(), modes.get(c.path()));
            }
        }

        List<Map<String, Object>> tree = new ArrayList<>();
        for (FileChange c : changes) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("path", c.path());
            String mode = modes.get(c.path());
            entry.put("mode", mode != null ? mode
                    : c.content() == null ? "100644" : moved.getOrDefault(blobSha(c.content()), "100644"));
            entry.put("type", "blob");
            if (c.content() == null) {
                entry.put("sha", null); // 지우기
            } else {
                entry.put("content", c.content());
            }
            tree.add(entry);
        }
        Map<String, Object> treeReq = new LinkedHashMap<>();
        treeReq.put("base_tree", baseTree);
        treeReq.put("tree", tree);
        String treeSha = str(object(token, "POST", "/repos/" + fullName + "/git/trees", treeReq), "sha");

        Map<String, Object> commitReq = new LinkedHashMap<>();
        commitReq.put("message", message);
        commitReq.put("tree", treeSha);
        commitReq.put("parents", List.of(parentSha));
        String commitSha = str(object(token, "POST", "/repos/" + fullName + "/git/commits", commitReq), "sha");

        Map<String, Object> refReq = new LinkedHashMap<>();
        refReq.put("sha", commitSha);
        refReq.put("force", false);
        object(token, "PATCH", "/repos/" + fullName + "/git/refs/heads/" + path(branch), refReq);
        return commitSha;
    }

    // ── 브랜치 ───────────────────────────────────────────────

    /** 브랜치 이름들 (최대 500개) */
    public List<String> branches(String token, String fullName) {
        List<String> out = new ArrayList<>();
        for (int page = 1; page <= 5; page++) {
            List<Map<String, Object>> arr = list(token, "/repos/" + fullName + "/branches?per_page=100&page=" + page);
            arr.forEach(b -> out.add(str(b, "name")));
            if (arr.size() < 100) {
                break;
            }
        }
        return out;
    }

    /**
     * 브랜치 최신 커밋부터 거꾸로 count 개 (부모 커밋 sha 포함). 브랜치 지도를 그릴 때 써요.
     * 첫 번째가 브랜치 맨 끝(head) 커밋이에요.
     */
    public List<CommitInfo> commits(String token, String fullName, String branch, int count) {
        return list(token, "/repos/" + fullName + "/commits?sha=" + enc(branch) + "&per_page=" + Math.min(Math.max(count, 1), 100))
                .stream().map(GitHubClient::toCommit).toList();
    }

    private static CommitInfo toCommit(Map<String, Object> m) {
        Map<String, Object> c = obj(m, "commit");
        Map<String, Object> author = obj(c, "author");
        Map<String, Object> user = obj(m, "author"); // GitHub 계정과 이어진 경우만 있어요
        String message = str(c, "message");
        int nl = message.indexOf('\n');
        List<String> parents = maps(m.get("parents")).stream().map(p -> str(p, "sha")).toList();
        String date = str(obj(c, "committer"), "date");
        return new CommitInfo(str(m, "sha"), parents, nl < 0 ? message : message.substring(0, nl),
                str(author, "name"), str(user, "login"), str(user, "avatar_url"),
                date.isEmpty() ? str(author, "date") : date);
    }

    /** fromSha 커밋에서 새 브랜치를 만들어요 */
    public void createBranch(String token, String fullName, String name, String fromSha) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("ref", "refs/heads/" + name);
        req.put("sha", fromSha);
        object(token, "POST", "/repos/" + fullName + "/git/refs", req);
    }

    /** 브랜치 지우기 (PR 을 합친 뒤). 이미 없으면 그냥 넘어가요 */
    public void deleteBranch(String token, String fullName, String name) {
        try {
            call(token, "DELETE", "/repos/" + fullName + "/git/refs/heads/" + path(name), null);
        } catch (GitHubException e) {
            // 422 는 이미 없을 때도, 저장소 규칙으로 막혔을 때도 와요. 막힌 것을 지웠다고 하지 않아요
            if (e.status() != 404 && !(e.status() == 422 && e.getMessage().contains("does not exist"))) {
                throw e;
            }
        }
    }

    // ── PR ───────────────────────────────────────────────────

    /** state: open / closed / all (최근 것부터 최대 50개) */
    public List<PullRequest> pulls(String token, String fullName, String state) {
        return list(token, "/repos/" + fullName + "/pulls?state=" + enc(state) + "&per_page=50&sort=updated&direction=desc")
                .stream().map(GitHubClient::toPull).toList();
    }

    public PullRequest pull(String token, String fullName, int number) {
        return toPull(object(token, "GET", "/repos/" + fullName + "/pulls/" + number, null));
    }

    public PullRequest createPull(String token, String fullName, String head, String base, String title, String body) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("title", title);
        req.put("head", head);
        req.put("base", base);
        req.put("body", body == null ? "" : body);
        return toPull(object(token, "POST", "/repos/" + fullName + "/pulls", req));
    }

    /** 바뀐 파일 (최대 300개) */
    public List<PullFile> pullFiles(String token, String fullName, int number) {
        List<PullFile> out = new ArrayList<>();
        for (int page = 1; page <= 3; page++) {
            List<Map<String, Object>> arr = list(token, "/repos/" + fullName + "/pulls/" + number + "/files?per_page=100&page=" + page);
            arr.forEach(f -> out.add(new PullFile(str(f, "filename"), str(f, "status"), (int) num(f, "additions"),
                    (int) num(f, "deletions"), f.get("patch") == null ? null : str(f, "patch"))));
            if (arr.size() < 100) {
                break;
            }
        }
        return out;
    }

    /**
     * 합치기. method: merge / squash / rebase. 돌려주는 값: 합친 커밋 sha
     *
     * @param headSha 확인한 PR 의 마지막 커밋. 그사이 새 커밋이 올라왔으면 GitHub 이 409 로 거절해요
     */
    public String mergePull(String token, String fullName, int number, String method, String commitTitle, String headSha) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("sha", headSha);
        req.put("merge_method", method);
        if (commitTitle != null) {
            req.put("commit_title", commitTitle);
        }
        return str(object(token, "PUT", "/repos/" + fullName + "/pulls/" + number + "/merge", req), "sha");
    }

    /** base...head 비교: head 에만 있는 커밋 메시지와 바뀐 파일 */
    public Compare compare(String token, String fullName, String base, String head) {
        Map<String, Object> c = object(token, "GET", "/repos/" + fullName + "/compare/" + path(base) + "..." + path(head), null);
        List<String> messages = maps(c.get("commits")).stream().map(x -> str(obj(x, "commit"), "message")).toList();
        List<PullFile> files = maps(c.get("files")).stream().map(f -> new PullFile(str(f, "filename"), str(f, "status"),
                (int) num(f, "additions"), (int) num(f, "deletions"), f.get("patch") == null ? null : str(f, "patch"))).toList();
        return new Compare(messages, files);
    }

    public void closePull(String token, String fullName, int number) {
        object(token, "PATCH", "/repos/" + fullName + "/pulls/" + number, Map.of("state", "closed"));
    }

    static PullRequest toPull(Map<String, Object> p) {
        Object mergeable = p.get("mergeable");
        return new PullRequest((int) num(p, "number"), str(p, "title"), str(p, "body"), str(p, "state"),
                bool(p, "merged") || !str(p, "merged_at").isEmpty(), bool(p, "draft"),
                str(obj(p, "head"), "ref"), str(obj(p, "base"), "ref"), str(obj(p, "user"), "login"),
                str(p, "html_url"), str(p, "created_at"),
                mergeable instanceof Boolean b ? b : null, str(p, "mergeable_state"),
                (int) num(p, "commits"), (int) num(p, "changed_files"), (int) num(p, "additions"), (int) num(p, "deletions"),
                obj(obj(p, "head"), "repo").get("full_name") instanceof String full ? full : null, str(obj(p, "head"), "sha"));
    }

    // ── 협업자 ───────────────────────────────────────────────

    /** login 의 이 저장소 권한: admin / maintain / write / triage / read / none */
    public String permissionOf(String token, String fullName, String login) {
        try {
            Map<String, Object> n = object(token, "GET", "/repos/" + fullName + "/collaborators/" + login + "/permission", null);
            String role = str(n, "role_name");
            return role.isEmpty() ? str(n, "permission") : role;
        } catch (GitHubException e) {
            if (e.status() == 404) {
                return "none";
            }
            throw e;
        }
    }

    /** 협업자로 초대 (쓰기 권한) */
    public void addCollaborator(String token, String fullName, String login) {
        object(token, "PUT", "/repos/" + fullName + "/collaborators/" + login, Map.of("permission", "push"));
    }

    /** 이 토큰 주인이 받은 이 저장소 초대를 수락해요. 수락했으면 true */
    public boolean acceptInvitation(String token, String fullName) {
        for (Map<String, Object> inv : list(token, "/user/repository_invitations?per_page=100")) {
            if (fullName.equalsIgnoreCase(str(obj(inv, "repository"), "full_name"))) {
                object(token, "PATCH", "/user/repository_invitations/" + num(inv, "id"), null);
                return true;
            }
        }
        return false;
    }

    /** 아직 수락 안 한 초대를 받은 사람들 (소문자 login) */
    public List<String> pendingInvitees(String token, String fullName) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> inv : list(token, "/repos/" + fullName + "/invitations?per_page=100")) {
            out.add(str(obj(inv, "invitee"), "login").toLowerCase());
        }
        return out;
    }

    // ── 도우미 ───────────────────────────────────────────────

    /** git 과 같은 방식의 파일 지문 (blob sha). GitHub 파일 목록의 sha 와 같으면 내용이 같아요 */
    public static String blobSha(String content) {
        try {
            byte[] b = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update(("blob " + b.length + "\0").getBytes(StandardCharsets.US_ASCII));
            md.update(b);
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private RepoInfo toRepo(Map<String, Object> r) {
        Map<String, Object> perms = obj(r, "permissions");
        return new RepoInfo(str(r, "full_name"), str(obj(r, "owner"), "login"), str(r, "name"),
                str(r, "default_branch").isEmpty() ? "main" : str(r, "default_branch"),
                bool(r, "private"), bool(perms, "push"), bool(perms, "admin"));
    }

    private Map<String, Object> object(String token, String method, String path, Object body) {
        Object v = call(token, method, path, body);
        return v instanceof Map<?, ?> m ? cast(m) : new LinkedHashMap<>();
    }

    private List<Map<String, Object>> list(String token, String path) {
        return maps(call(token, "GET", path, null));
    }

    private Object call(String token, String method, String path, Object body) {
        HttpRequest.BodyPublisher pub = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(api + path))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", UA)
                .header("Content-Type", "application/json")
                .method(method, pub)
                .build();
        HttpResponse<String> res = send(http, req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        String text = res.body() == null ? "" : res.body();
        if (res.statusCode() >= 300) {
            String msg = text;
            try {
                Map<String, Object> err = readObject(text);
                if (!str(err, "message").isEmpty()) {
                    msg = errorMessage(err);
                }
            } catch (RuntimeException ignored) {
                // 본문이 JSON 이 아니면 그대로
            }
            throw new GitHubException(res.statusCode(), "GitHub 응답 " + res.statusCode() + ": " + msg);
        }
        if (text.isBlank()) {
            return new LinkedHashMap<String, Object>();
        }
        try {
            return json.readValue(text, Object.class);
        } catch (JacksonException e) {
            throw new GitHubException(0, "GitHub 응답을 읽지 못했어요.");
        }
    }

    /** "Validation Failed" 만으로는 이유를 몰라서 errors[] 의 설명을 뒤에 붙여요 (전체 500자까지) */
    private static String errorMessage(Map<String, Object> err) {
        StringBuilder msg = new StringBuilder(str(err, "message"));
        if (err.get("errors") instanceof List<?> errors) {
            for (Object o : errors) {
                String detail = o instanceof String s ? s : o instanceof Map<?, ?> m ? str(cast(m), "message") : "";
                if (!detail.isEmpty()) {
                    msg.append(": ").append(detail);
                }
            }
        }
        return msg.length() > 500 ? msg.substring(0, 500) : msg.toString();
    }

    <T> HttpResponse<T> send(HttpClient client, HttpRequest req, HttpResponse.BodyHandler<T> handler) {
        try {
            try {
                return client.send(req, handler);
            } catch (IOException first) {
                // 오래 쉬던 연결을 GitHub 이 먼저 끊었을 수 있어요: 새 연결로 한 번만 다시 보내요.
                // 읽기(GET)만요. 응답만 못 받은 것일 수 있어서, PR 만들기·합치기 같은 요청은 두 번 실행되면 안 돼요
                if (!"GET".equals(req.method())) {
                    throw first;
                }
                return client.send(req, handler);
            }
        } catch (IOException e) {
            throw new GitHubException(0, "GitHub 에 연결하지 못했어요: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitHubException(0, "GitHub 요청이 중단됐어요.");
        }
    }

    private Map<String, Object> readObject(String text) {
        try {
            Object v = json.readValue(text == null || text.isBlank() ? "{}" : text, Object.class);
            return v instanceof Map<?, ?> m ? cast(m) : new LinkedHashMap<>();
        } catch (JacksonException e) {
            return new LinkedHashMap<>();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    private static List<Map<String, Object>> maps(Object v) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (v instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) {
                    out.add(cast(m));
                }
            }
        }
        return out;
    }

    static Map<String, Object> obj(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v instanceof Map<?, ?> x ? cast(x) : Map.of();
    }

    static String str(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    static long num(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v instanceof Number n ? n.longValue() : 0L;
    }

    static boolean bool(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v instanceof Boolean b && b;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    /** 브랜치 이름처럼 / 가 들어갈 수 있는 경로 조각 */
    static String path(String s) {
        StringBuilder p = new StringBuilder();
        for (String seg : s.split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..")) {
                throw new IllegalArgumentException("GitHub 주소에 쓸 수 없는 경로예요: " + s);
            }
            if (!p.isEmpty()) {
                p.append('/');
            }
            p.append(enc(seg).replace("+", "%20"));
        }
        return p.toString();
    }

    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}

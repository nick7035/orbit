package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class FolderZipDbTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens jwt;
    @Autowired CloudService cloud;
    @Autowired CloudBundles bundles;
    @Autowired TransactionTemplate tx;
    @Autowired FolderZip zip;
    @MockitoSpyBean StorageService storage;

    private MockMvc mvc;
    private long team;
    private long me;
    private long root;

    private long user() {
        return jdbc.queryForObject("insert into users (email, name) values (?, '이름') returning id",
                Long.class, UUID.randomUUID() + "@x.com");
    }

    private long member() {
        long id = user();
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", team, id);
        return id;
    }

    private long team() {
        return jdbc.queryForObject("insert into teams (name, template) values ('팀', 'DEV') returning id", Long.class);
    }

    private long folder(long teamId, Long parent, String name) {
        return jdbc.queryForObject("insert into folders (team_id, parent_id, name) values (?, ?, ?) returning id",
                Long.class, teamId, parent, name);
    }

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        team = team();
        me = member();
        root = folder(team, null, "작업");
    }

    private long upload(long folder, String name, String text) {
        return cloud.upload(team, me, folder, new MockMultipartFile("file", name, "text/plain",
                text.getBytes(StandardCharsets.UTF_8))).file().id();
    }

    private MockHttpServletResponse link(long folder, Long who) throws Exception {
        var request = get("/api/folders/" + folder + "/zip-link");
        if (who != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(who).value());
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode info(long folder) throws Exception {
        var response = link(folder, me);
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return JsonMapper.builder().build().readTree(response.getContentAsByteArray());
    }

    private MockHttpServletResponse download(String url) throws Exception {
        return mvc.perform(get(url)).andReturn().getResponse();
    }

    private Map<String, String> contents(long folder) throws Exception {
        var response = download(info(folder).path("downloadUrl").asString());
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo("application/zip");
        assertThat(response.getHeader("Content-Disposition")).startsWith("attachment").contains("filename*=");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("private, no-store");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        byte[] bytes = response.getContentAsByteArray();
        assertThat(response.getContentLengthLong()).isEqualTo(bytes.length);
        Map<String, String> entries = new HashMap<>();
        try (var in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                assertThat(entries.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8))).isNull();
            }
        }
        return entries;
    }

    private Set<Path> temporary() throws IOException {
        Path dir = Path.of(System.getProperty("java.io.tmpdir"), "orbit-zip");
        if (!Files.exists(dir)) return Set.of();
        try (var paths = Files.list(dir)) {
            return paths.collect(Collectors.toSet());
        }
    }

    @Test
    void 발사한_파일의_자리와_내용() throws Exception {
        var docs = List.of(new CloudBundles.Doc("시작하기.md", "첫 단계"), new CloudBundles.Doc("프롬프트.md", "질문"),
                new CloudBundles.Doc("CLAUDE.md", "규칙"));
        long id = tx.execute(status -> bundles.attach(team, me, CloudBundles.LAUNCHPAD_ROOT, "앱?",
                bundles.store(docs)).folderId());
        var before = temporary();
        var data = info(id);
        assertThat(data.path("fileName").asString()).isEqualTo("앱_.zip");
        assertThat(data.path("fileCount").asInt()).isEqualTo(3);
        assertThat(data.path("sizeBytes").asLong()).isEqualTo("첫 단계질문규칙".getBytes(StandardCharsets.UTF_8).length);
        assertThat(contents(id)).isEqualTo(Map.of("앱_/시작하기.md", "첫 단계", "앱_/프롬프트.md", "질문", "앱_/설정/CLAUDE.md", "규칙"));
        assertThat(temporary()).isEqualTo(before);
    }

    @Test
    void 위_폴더째_받아도_발사_폴더의_설정은_따로_담아요() throws Exception {
        var docs = List.of(new CloudBundles.Doc("시작하기.md", "첫 단계"), new CloudBundles.Doc("CLAUDE.md", "규칙"));
        for (int i = 0; i < 2; i++) {
            tx.execute(status -> bundles.attach(team, me, CloudBundles.LAUNCHPAD_ROOT, "앱", bundles.store(docs)));
        }
        long top = jdbc.queryForObject("select id from folders where team_id = ? and parent_id is null and name = ?",
                Long.class, team, CloudBundles.LAUNCHPAD_ROOT);
        upload(folder(team, top, "보통 폴더"), "CLAUDE.md", "그대로");
        assertThat(contents(top)).isEqualTo(Map.of(
                "Launchpad 설계도/앱/시작하기.md", "첫 단계", "Launchpad 설계도/앱/설정/CLAUDE.md", "규칙",
                "Launchpad 설계도/앱 (2)/시작하기.md", "첫 단계", "Launchpad 설계도/앱 (2)/설정/CLAUDE.md", "규칙",
                "Launchpad 설계도/보통 폴더/CLAUDE.md", "그대로"));
    }

    @Test
    void 고리를_한번만_돌고_하위_폴더의_최신_버전만_받아요() throws Exception {
        long child = folder(team, root, "아래");
        folder(team, root, "빈 곳");
        upload(child, "글.txt", "옛 글");
        upload(child, "글.txt", "새 글");
        long deleted = upload(root, "휴지통.txt", "삭제");
        jdbc.update("update files set deleted_at = now() where id = ?", deleted);
        jdbc.update("update folders set parent_id = ? where id = ?", child, root);
        assertThat(contents(root)).isEqualTo(Map.of("작업/아래/글.txt", "새 글"));
    }

    @Test
    void 다른_팀의_폴더와_파일과_버전은_빠져요() throws Exception {
        long other = team();
        long parent = folder(other, null, CloudBundles.LAUNCHPAD_ROOT);
        jdbc.update("update folders set parent_id = ? where id = ?", parent, root);
        long child = folder(team, root, "다른 팀");
        upload(child, "아래.txt", "제외");
        jdbc.update("update folders set team_id = ? where id = ?", other, child);
        long foreign = upload(root, "밖.txt", "제외");
        jdbc.update("update files set team_id = ? where id = ?", other, foreign);
        long wrong = upload(root, "버전.txt", "제외");
        jdbc.update("update files set current_version_id = (select current_version_id from files where id = ?) "
                + "where id = ?", foreign, wrong);
        jdbc.update("insert into files (team_id, folder_id, name) values (?, ?, '버전 없음')", team, root);
        upload(root, "시작하기.md", "시작");
        upload(root, "설정.md", "보통");
        assertThat(contents(root)).isEqualTo(Map.of("작업/시작하기.md", "시작", "작업/설정.md", "보통"));
    }

    @Test
    void 로그인과_팀원을_확인하고_주소를_받은_뒤에도_다시_봐요() throws Exception {
        upload(root, "글.txt", "글");
        assertThat(link(root, null).getStatus()).isEqualTo(401);
        assertThat(link(root, user()).getStatus()).isEqualTo(403);
        assertThat(link(Long.MAX_VALUE, me).getStatus()).isEqualTo(404);
        String url = info(root).path("downloadUrl").asString();
        jdbc.update("delete from team_members where team_id = ? and user_id = ?", team, me);
        assertThat(download(url).getStatus()).isEqualTo(403);
    }

    @Test
    void 빈_폴더와_큰_폴더는_막아요() throws Exception {
        assertThat(link(root, me).getStatus()).isEqualTo(400);
        long id = upload(root, "글.txt", "글");
        String url = info(root).path("downloadUrl").asString();
        jdbc.update("update file_versions set size_bytes = 209715201 where file_id = ?", id);
        assertThat(link(root, me).getStatus()).isEqualTo(400);
        assertThat(download(url).getStatus()).isEqualTo(400);
        jdbc.update("update file_versions set size_bytes = 1 where file_id = ?", id);
        jdbc.update("""
                with added as (insert into files (team_id, folder_id, name)
                    select ?, ?, '글' || n from generate_series(1, 500) n returning id)
                insert into file_versions (file_id, version_no, storage_key, size_bytes)
                    select id, 1, 'test/' || id, 1 from added
                """, team, root);
        jdbc.update("update files f set current_version_id = v.id from file_versions v "
                + "where v.file_id = f.id and f.folder_id = ?", root);
        assertThat(link(root, me).getStatus()).isEqualTo(400);
        assertThat(download(url).getStatus()).isEqualTo(400);
    }

    @Test
    void 저장소_실패는_오류로_보내고_임시_파일과_자리를_돌려줘요() throws Exception {
        upload(root, "글.txt", "글");
        var before = temporary();
        Resource broken = Mockito.mock(Resource.class);
        Mockito.when(broken.getInputStream()).thenThrow(new IOException("읽기 실패"));
        Mockito.doReturn(broken).when(storage).load(Mockito.anyString());
        var response = download(info(root).path("downloadUrl").asString());
        assertThat(response.getStatus()).isGreaterThanOrEqualTo(400);
        assertThat(response.getContentType()).isNotEqualTo("application/zip");
        assertThat(temporary()).isEqualTo(before);
        assertThat(link(root, me).getStatus()).isEqualTo(200);
    }

    @Test
    void 보내는_동안_한_사람_하나_전체_셋까지만_받아요() throws Exception {
        upload(root, "글.txt", "글");
        var before = temporary();
        String url = info(root).path("downloadUrl").asString();
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<Void>>();
            try {
                for (long who : List.of(me, member(), member())) {
                    String token = zip.link(root, who).downloadUrl().split("token=")[1];
                    var started = new CountDownLatch(1);
                    tasks.add(pool.submit(() -> {
                        zip.download(token, (path, name) -> {
                            started.countDown();
                            try {
                                release.await(15, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        });
                        return null;
                    }));
                    assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                    assertThat(link(root, me).getStatus()).isEqualTo(429);
                    assertThat(download(url).getStatus()).isEqualTo(429);
                }
                assertThat(link(root, member()).getStatus()).isEqualTo(429);
            } finally {
                release.countDown();
            }
            for (var task : tasks) task.get();
        }
        assertThat(download(url).getStatus()).isEqualTo(200);
        assertThat(temporary()).isEqualTo(before);
    }
}

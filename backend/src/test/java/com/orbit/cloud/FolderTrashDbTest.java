package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.cloud.dto.CloudDtos.FolderContentsDto;
import com.orbit.cloud.dto.CloudDtos.FolderDto;
import com.orbit.cloud.dto.CloudDtos.TrashFolderDto;
import com.orbit.cloud.dto.CloudDtos.UpdateFolderRequest;
import com.orbit.common.ApiException;
import com.orbit.common.auth.UserTokens;
import com.orbit.notification.NotificationTargetCheck;

/**
 * 폴더째 휴지통 · 복원 · 영구 삭제 · 옮기기를 진짜 DB 로 확인해요. 설계: docs/클라우드-폴더-삭제-드래그-설계.md 6장
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_trash" DB 를 새로 만들어 써요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class FolderTrashDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_trash";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    @Autowired CloudService cloud;
    @Autowired FolderTrash trash;
    @Autowired CloudBundles bundles;
    @Autowired FolderZip zip;
    @Autowired NotificationTargetCheck targets;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired WebApplicationContext web;
    @Autowired UserTokens jwt;

    private long me;
    private long team;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, teams, file_blobs, community.recipe_follows restart identity cascade");
        me = user("me@x.com");
        team = team(me);
    }

    private long user(String email) {
        return jdbc.queryForObject("insert into users (email, name) values (?, '나') returning id", Long.class, email);
    }

    private long team(long leader) {
        long id = jdbc.queryForObject("insert into teams (name, template) values ('팀', 'DEV') returning id",
                Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", id, leader);
        return id;
    }

    private long folder(String name, Long parent) {
        return cloud.createFolder(team, me, name, parent).id();
    }

    private long upload(Long folderId, String name) {
        return cloud.upload(team, me, folderId, new MockMultipartFile("file", name, "text/plain",
                (name + folderId).getBytes(StandardCharsets.UTF_8))).file().id();
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private boolean trashedFile(long id) {
        return count("select count(*) from files where id = ? and deleted_at is not null", id) == 1;
    }

    private boolean trashedFolder(long id) {
        return count("select count(*) from folders where id = ? and deleted_at is not null", id) == 1;
    }

    private Long parentOf(long folderId) {
        return jdbc.queryForObject("select parent_id from folders where id = ?", Long.class, folderId);
    }

    private Long folderOf(long fileId) {
        return jdbc.queryForObject("select folder_id from files where id = ?", Long.class, fileId);
    }

    private String nameOf(long folderId) {
        return jdbc.queryForObject("select name from folders where id = ?", String.class, folderId);
    }

    private List<Long> trashFolderIds() {
        return trash.trashed(team, me).stream().map(TrashFolderDto::id).toList();
    }

    private List<Long> trashFileIds() {
        return cloud.trash(team, me).stream().map(f -> f.id()).toList();
    }

    /** 휴지통 폴더 아래에 쓰는 중인 것이 있으면 화면 어디에도 안 보여요 */
    private void assertNothingHidden() {
        assertThat(count("select count(*) from folders p join folders c on c.parent_id = p.id "
                + "where p.deleted_at is not null and c.deleted_at is null")).isZero();
        assertThat(count("select count(*) from folders p join files f on f.folder_id = p.id "
                + "where p.deleted_at is not null and f.deleted_at is null")).isZero();
    }

    private static void assertMessage(Runnable work, int status, String message) {
        assertThatThrownBy(work::run).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus().value()).isEqualTo(status);
            assertThat(e.getMessage()).contains(message);
        });
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, long who) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(web).build();
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(who).value()))
                .andReturn().getResponse();
    }

    /** 기획 > 회의 > 기록, 파일 하나씩 */
    private record Tree(long top, long middle, long bottom, long a, long b, long c) {
    }

    private Tree tree() {
        long top = folder("기획", null);
        long middle = folder("회의", top);
        long bottom = folder("기록", middle);
        return new Tree(top, middle, bottom, upload(top, "a.txt"), upload(middle, "b.txt"), upload(bottom, "c.txt"));
    }

    // ── 지우기 · 복원 ─────────────────────────────────────────

    @Test
    void 여러_단계를_통째로_지우고_그대로_복원해요() {
        Tree t = tree();
        FolderContentsDto inside = trash.contents(t.top(), me);
        assertThat(inside.fileCount()).isEqualTo(3);
        assertThat(inside.folderCount()).isEqualTo(2);
        assertThat(inside.sizeBytes()).isPositive();

        trash.delete(t.top(), me, true);

        assertThat(cloud.folders(team, me)).isEmpty();
        assertThat(count("select count(distinct deleted_at) from (select deleted_at from folders union all "
                + "select deleted_at from files) x")).isEqualTo(1);
        assertThat(trashFolderIds()).containsExactly(t.top());
        assertThat(trashFileIds()).isEmpty();
        TrashFolderDto row = trash.trashed(team, me).getFirst();
        assertThat(row.fileCount()).isEqualTo(3);
        assertThat(row.folderCount()).isEqualTo(2);
        assertThat(row.sizeBytes()).isEqualTo(inside.sizeBytes());
        assertMessage(() -> cloud.list(team, me, t.middle(), null, null), 404, "폴더");
        assertMessage(() -> upload(t.top(), "d.txt"), 404, "폴더");
        assertMessage(() -> folder("새", t.bottom()), 404, "폴더");
        assertMessage(() -> cloud.renameFolder(t.top(), me, "새"), 404, "폴더");
        assertMessage(() -> trash.delete(t.top(), me, true), 404, "폴더");
        assertMessage(() -> trash.restore(t.middle(), me), 409, "함께 지운 위 폴더");

        FolderDto restored = trash.restore(t.top(), me);

        assertThat(restored.name()).isEqualTo("기획");
        assertThat(cloud.folders(team, me)).hasSize(3);
        assertThat(count("select count(*) from files where deleted_at is null")).isEqualTo(3);
        assertThat(folderOf(t.c())).isEqualTo(t.bottom());
        assertThat(trash.restore(t.top(), me).id()).isEqualTo(t.top()); // 다시 불러도 그대로
    }

    @Test
    void 먼저_따로_지운_것은_복원해도_휴지통에_남아요() {
        Tree t = tree();
        long early = folder("옛것", t.middle());
        upload(early, "e.txt");
        trash.delete(early, me, true);
        cloud.moveToTrash(t.b(), me);
        // 서버 시계가 DB 보다 빨라도 묶음이 섞이지 않아요
        jdbc.update("update files set deleted_at = now() + interval '1 day' where id = ?", t.b());

        trash.delete(t.top(), me, true);

        assertThat(trash.trashed(team, me)).extracting(TrashFolderDto::id).containsExactlyInAnyOrder(t.top(), early);
        assertThat(trashFileIds()).containsExactly(t.b());
        assertThat(trash.trashed(team, me).stream().filter(f -> f.id() == t.top()).findFirst().orElseThrow()
                .fileCount()).isEqualTo(2);

        trash.restore(t.top(), me);

        assertThat(trashedFolder(early)).isTrue();
        assertThat(trashedFile(t.b())).isTrue();
        assertThat(trashFolderIds()).containsExactly(early);
        assertNothingHidden();
    }

    @Test
    void 부모가_없어졌으면_맨_위로_복원하고_같은_이름은_번호를_붙여요() {
        long parent = folder("부모", null);
        long child = folder("자료", parent);
        trash.delete(child, me, true);
        trash.delete(parent, me, true);

        folder("자료", null);
        FolderDto restored = trash.restore(child, me);

        assertThat(restored.parentId()).isNull();
        assertThat(restored.name()).isEqualTo("자료 (2)");

        String longName = "가".repeat(100);
        long big = folder(longName, null);
        trash.delete(big, me, true);
        folder(longName, null);
        assertThat(trash.restore(big, me).name()).hasSize(100).endsWith(" (2)");
    }

    @Test
    void withContents_없이는_빈_폴더만_지워요() throws Exception {
        Tree t = tree();
        assertThat(call(delete("/api/folders/" + t.top()), me).getStatus()).isEqualTo(409);
        assertThat(trashedFolder(t.top())).isFalse();

        long empty = folder("빈 곳", null);
        assertThat(call(delete("/api/folders/" + empty), me).getStatus()).isEqualTo(204);
        assertThat(trashedFolder(empty)).isTrue();

        assertThat(call(delete("/api/folders/" + t.top() + "?withContents=true"), me).getStatus()).isEqualTo(204);
        assertThat(call(get("/api/folders/" + t.top() + "/contents"), me).getStatus()).isEqualTo(404);
        assertThat(call(get("/api/teams/" + team + "/trash/folders"), me).getContentAsString(StandardCharsets.UTF_8))
                .contains("\"name\":\"기획\"", "\"fileCount\":3", "\"folderCount\":2");
        assertThat(call(post("/api/folders/" + t.top() + "/restore"), me).getStatus()).isEqualTo(200);
    }

    // ── 영구 삭제 ─────────────────────────────────────────────

    @Test
    void 영구_삭제는_묶음과_저장_내용만_지워요() {
        Tree t = tree();
        long outside = upload(null, "밖.txt");
        cloud.moveToTrash(outside, me);
        trash.delete(t.top(), me, true);

        assertThat(trash.purge(team, me, null, List.of(t.top()), null)).isEqualTo(3);

        assertThat(count("select count(*) from folders")).isZero();
        assertThat(count("select count(*) from files")).isEqualTo(1);
        assertThat(count("select count(*) from file_blobs")).isEqualTo(1);
        assertThat(trashFileIds()).containsExactly(outside);
    }

    @Test
    void 먼저_지운_하위_폴더는_연쇄_삭제되지_않아요() {
        Tree t = tree();
        long child = folder("따로", t.top());
        long grandChild = folder("더 따로", t.bottom()); // 묶음의 손자 자리
        long kept = upload(grandChild, "k.txt");
        long early = upload(t.bottom(), "먼저.txt");
        trash.delete(child, me, true);
        trash.delete(grandChild, me, true);
        cloud.moveToTrash(early, me);
        trash.delete(t.top(), me, true);

        assertThat(trash.purge(team, me, null, List.of(t.top()), null)).isEqualTo(3);

        assertThat(count("select count(*) from folders")).isEqualTo(2);
        assertThat(parentOf(child)).isNull();
        assertThat(parentOf(grandChild)).isNull();
        assertThat(folderOf(kept)).isEqualTo(grandChild);
        assertThat(folderOf(early)).isNull();
        assertThat(trashFolderIds()).containsExactlyInAnyOrder(child, grandChild);
        assertThat(trashFileIds()).containsExactly(early);
    }

    @Test
    void 빈_값은_아무것도_안_지우고_안쪽_번호는_건너뛰어요() throws Exception {
        Tree t = tree();
        long outside = upload(null, "밖.txt");
        cloud.moveToTrash(outside, me);
        trash.delete(t.top(), me, true);
        String url = "/api/teams/" + team + "/trash";

        for (String query : List.of("?ids=", "?folderIds=", "?ids=&folderIds=")) {
            var response = call(delete(url + query), me);
            assertThat(response.getStatus()).as(query).isEqualTo(200);
            assertThat(response.getContentAsString()).as(query).contains("\"deleted\":0");
        }
        assertThat(count("select count(*) from files")).isEqualTo(4);
        assertThat(count("select count(*) from folders")).isEqualTo(3);

        // 안쪽 폴더 · 함께 지운 파일 · 없는 번호
        assertThat(trash.purge(team, me, List.of(t.a(), 999L), List.of(t.middle(), 999L), null)).isZero();
        assertThat(count("select count(*) from folders")).isEqualTo(3);
        assertThat(count("select count(*) from files")).isEqualTo(4);

        // 폴더만 보내면 다른 파일은 그대로
        assertThat(call(delete(url + "?folderIds=" + t.top()), me).getContentAsString()).contains("\"deleted\":3");
        assertThat(trashFileIds()).containsExactly(outside);
    }

    @Test
    void 빈_폴더만_있는_휴지통도_비워요() {
        trash.delete(folder("빈 곳", null), me, false);

        assertThat(trash.purge(team, me, null, null, null)).isZero();

        assertThat(count("select count(*) from folders")).isZero();
    }

    @Test
    void 전부_비우기는_이_팀_것만_지워요() {
        Tree t = tree();
        long early = folder("따로", t.middle());
        trash.delete(early, me, true);
        trash.delete(t.top(), me, true);
        long alive = upload(null, "살아.txt");

        assertThat(cloud.emptyTrash(team, me)).isEqualTo(3);

        assertThat(count("select count(*) from folders")).isZero();
        assertThat(count("select count(*) from files where id = ?", alive)).isEqualTo(1);
    }

    @Test
    void 다른_팀과_비회원은_거절해요() throws Exception {
        Tree t = tree();
        long stranger = user("other@x.com");
        long other = team(stranger);
        for (var request : List.of(get("/api/folders/" + t.top() + "/contents"),
                delete("/api/folders/" + t.top() + "?withContents=true"),
                patch("/api/folders/" + t.top()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"),
                get("/api/teams/" + team + "/trash/folders"),
                delete("/api/teams/" + team + "/trash"))) {
            assertThat(call(request, stranger).getStatus()).isEqualTo(403);
        }
        trash.delete(t.top(), me, true);
        assertThat(call(post("/api/folders/" + t.top() + "/restore"), stranger).getStatus()).isEqualTo(403);
        // 다른 팀 휴지통에 내 번호를 보내도 그대로예요
        assertThat(trash.purge(other, stranger, List.of(t.a()), List.of(t.top()), null)).isZero();
        assertThat(count("select count(*) from folders where team_id = ?", team)).isEqualTo(3);
    }

    /** 저장된 내용의 키 (버전마다 하나) */
    private List<String> keysOf(long fileId) {
        return jdbc.queryForList("select storage_key from file_versions where file_id = ? order by version_no",
                String.class, fileId);
    }

    private int blobs(List<String> keys) {
        return keys.stream().mapToInt(key -> count("select count(*) from file_blobs where storage_key = ?", key)).sum();
    }

    @Test
    void 저장_내용은_지울_파일의_모든_버전만_없어져요() {
        Tree t = tree();
        upload(t.top(), "a.txt"); // 새 버전
        long outside = upload(null, "밖.txt");
        cloud.moveToTrash(outside, me);
        List<String> gone = new ArrayList<>(keysOf(t.a()));
        gone.addAll(keysOf(t.b()));
        gone.addAll(keysOf(t.c()));
        List<String> kept = keysOf(outside);
        assertThat(gone).hasSize(4);
        assertThat(blobs(gone)).isEqualTo(4);
        trash.delete(t.top(), me, true);

        trash.purge(team, me, null, List.of(t.top()), null);

        assertThat(blobs(gone)).isZero();
        assertThat(kept).hasSize(1);
        assertThat(blobs(kept)).isEqualTo(1);
    }

    @Test
    void 본_뒤에_복원했다가_다시_지운_것은_until_로_지키고_없으면_지워요() throws Exception {
        long again = folder("자료", null);
        upload(again, "a.txt");
        long file = upload(null, "따로.txt");
        long old = upload(null, "옛.txt");
        trash.delete(again, me, true);
        cloud.moveToTrash(file, me);
        cloud.moveToTrash(old, me);
        // 화면이 본 가장 늦은 시각 (마이크로초까지 그대로)
        String seen = jdbc.queryForObject("select to_char(max(deleted_at) at time zone 'UTC', "
                + "'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"') from files", String.class);

        trash.restore(again, me);
        cloud.restore(file, me);
        upload(again, "새.txt");
        trash.delete(again, me, true);
        cloud.moveToTrash(file, me);

        String url = "/api/teams/" + team + "/trash";
        assertThat(call(delete(url + "?ids=" + file + "&folderIds=" + again + "&until=" + seen), me)
                .getContentAsString()).contains("\"deleted\":0");
        // 전부 비우기에도 적용해요. 그때까지 지운 것만 없어져요
        assertThat(call(delete(url + "?until=" + seen), me).getContentAsString()).contains("\"deleted\":1");
        assertThat(trashFolderIds()).containsExactly(again);
        assertThat(trashFileIds()).containsExactly(file);
        // +09:00 처럼 적어도 돼요
        assertThat(call(delete(url + "?ids=&folderIds=" + again).param("until", "2000-01-01T09:00:00+09:00"), me)
                .getStatus()).isEqualTo(200);
        assertThat(trashFolderIds()).containsExactly(again);

        assertThat(call(delete(url + "?ids=" + file + "&folderIds=" + again), me).getContentAsString())
                .contains("\"deleted\":3");
        assertThat(count("select count(*) from files")).isZero();
        assertThat(count("select count(*) from folders")).isZero();
    }

    @Test
    void 받은_설계도_이름이_설계도_폴더와_같아도_안으로_돌아가요() {
        long received = launch(CloudBundles.LAUNCHPAD_ROOT);
        followed(received);
        long top = parentOf(received);
        trash.delete(received, me, true);
        trash.delete(top, me, true);
        trash.purge(team, me, null, List.of(top), null);
        long fresh = parentOf(launch("앱"));

        FolderDto restored = trash.restore(received, me);

        assertThat(restored.id()).isEqualTo(received);
        assertThat(restored.parentId()).isEqualTo(fresh);
    }

    // ── 옮기기 ────────────────────────────────────────────────

    private FolderDto move(long folderId, Long parent) {
        return cloud.updateFolder(folderId, me, new UpdateFolderRequest(null, parent, parent == null));
    }

    @Test
    void 폴더를_옮기고_이름도_함께_바꿔요() throws Exception {
        Tree t = tree();
        long target = folder("보관", null);

        assertThat(move(t.middle(), target).parentId()).isEqualTo(target);
        assertThat(move(t.middle(), target).parentId()).isEqualTo(target); // 같은 곳
        assertThat(move(t.middle(), null).parentId()).isNull();

        folder("회의", target);
        assertMessage(() -> move(t.middle(), target), 409, "옮길 곳에 같은 이름");
        var both = cloud.updateFolder(t.middle(), me, new UpdateFolderRequest("회의 2", target, null));
        assertThat(both.name()).isEqualTo("회의 2");
        assertThat(both.parentId()).isEqualTo(target);

        String url = "/api/folders/" + t.top();
        var json = patch(url).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"새 기획\"}");
        assertThat(call(json, me).getStatus()).isEqualTo(200);
        assertThat(nameOf(t.top())).isEqualTo("새 기획");
        for (String body : List.of("{\"name\":\"  \"}", "{}")) {
            assertThat(call(patch(url).contentType(MediaType.APPLICATION_JSON).content(body), me).getStatus())
                    .as(body).isEqualTo(400);
        }
    }

    @Test
    void 자기_아래_다른_팀_휴지통으로는_못_옮겨요() {
        Tree t = tree();
        assertMessage(() -> move(t.top(), t.top()), 400, "자기 안으로");
        assertMessage(() -> move(t.top(), t.bottom()), 400, "자기 안으로");
        long other = team(me);
        long foreign = cloud.createFolder(other, me, "남의 것", null).id();
        assertMessage(() -> move(t.top(), foreign), 404, "폴더");
        long gone = folder("지움", null);
        trash.delete(gone, me, false);
        assertMessage(() -> move(t.top(), gone), 404, "폴더");
        assertMessage(() -> move(gone, t.top()), 404, "폴더");
    }

    // ── 설계도 폴더 ───────────────────────────────────────────

    private long launch(String title) {
        return tx.execute(status -> bundles.attach(team, me, CloudBundles.LAUNCHPAD_ROOT, title,
                bundles.store(List.of(new CloudBundles.Doc("시작하기.md", "첫 단계")))).folderId());
    }

    private void followed(long folderId) {
        jdbc.update("insert into community.recipe_follows (user_id, team_id, task_count, folder_id, file_count) "
                + "values (?, ?, 0, ?, 1)", me, team, folderId);
    }

    @Test
    void 설계도_폴더는_옮길_수_없고_안으로도_못_옮겨요() {
        long design = launch("앱");
        long top = parentOf(design);
        long normal = folder("보통", null);
        long deeper = folder("더 깊은 곳", design);

        assertMessage(() -> move(design, normal), 409, "설계도 폴더는 옮길 수 없어요.");
        assertMessage(() -> move(top, normal), 409, "설계도 폴더는 옮길 수 없어요.");
        assertMessage(() -> move(normal, top), 409, "설계도 폴더 안으로는");
        assertThat(move(deeper, normal).parentId()).isEqualTo(normal);
        assertThat(cloud.renameFolder(design, me, "새 앱").name()).isEqualTo("새 앱");
    }

    @Test
    void 지운_설계도는_없는_것이라_다시_받고_ZIP_과_알림도_막아요() throws Exception {
        long design = launch("앱");
        String link = "/teams/" + team + "/cloud?folder=" + design;
        String url = zip.link(design, me).downloadUrl();
        trash.delete(design, me, true);

        assertThat(bundles.folderExists(team, design)).isFalse();
        assertThat(bundles.existingFolders(List.of(design))).isEmpty();
        assertMessage(() -> zip.link(design, me), 404, "폴더");
        assertThat(call(get(url), me).getStatus()).isEqualTo(404);
        Object checked = ReflectionTestUtils.invokeMethod(targets, "check", me, link);
        assertThat(String.valueOf(checked)).contains("휴지통으로 옮겨진 폴더예요.");
        long again = launch("앱");
        assertThat(nameOf(again)).isEqualTo("앱");
    }

    @Test
    void 부모가_영구_삭제된_설계도도_설계도_폴더로_돌아가요() {
        long design = launch("앱");
        followed(design);
        long top = parentOf(design);
        trash.delete(design, me, true);
        trash.delete(top, me, true);
        trash.purge(team, me, null, List.of(top), null);
        assertThat(count("select count(*) from folders where id = ?", top)).isZero();

        FolderDto restored = trash.restore(design, me);

        assertThat(nameOf(restored.parentId())).isEqualTo(CloudBundles.LAUNCHPAD_ROOT);
        assertThat(parentOf(restored.parentId())).isNull();
    }

    @Test
    void 위_설계도_폴더가_휴지통이면_새로_만들어_넣어요() {
        long design = launch("앱");
        long top = parentOf(design);
        trash.delete(design, me, true);
        trash.delete(top, me, true);

        FolderDto restored = trash.restore(design, me);

        assertThat(restored.parentId()).isNotNull().isNotEqualTo(top);
        assertThat(trashFolderIds()).containsExactly(top);
    }

    @Test
    void 새_설계도_폴더가_이미_있으면_합쳐요() {
        long design = launch("앱");
        long oldTop = parentOf(design);
        long inside = folder("깊은 곳", design);
        long loose = upload(oldTop, "메모.txt");
        long early = folder("먼저 지움", oldTop);
        trash.delete(early, me, true);
        long earlyFile = upload(oldTop, "옛.txt");
        cloud.moveToTrash(earlyFile, me);
        trash.delete(oldTop, me, true);

        long again = launch("앱");
        long newTop = parentOf(again);
        upload(newTop, "메모.txt");

        FolderDto restored = trash.restore(oldTop, me);

        assertThat(restored.id()).isEqualTo(newTop);
        assertThat(count("select count(*) from folders where id = ?", oldTop)).isZero();
        assertThat(parentOf(design)).isEqualTo(newTop);
        assertThat(nameOf(design)).isEqualTo("앱 (2)");
        assertThat(parentOf(inside)).isEqualTo(design);
        assertThat(trashedFolder(inside)).isFalse();
        assertThat(folderOf(loose)).isEqualTo(newTop);
        assertThat(jdbc.queryForObject("select name from files where id = ?", String.class, loose))
                .isEqualTo("메모 (2).txt");
        assertThat(parentOf(early)).isEqualTo(newTop);
        assertThat(folderOf(earlyFile)).isEqualTo(newTop);
        assertThat(trashFolderIds()).containsExactly(early);
        assertThat(trashFileIds()).containsExactly(earlyFile);
        assertNothingHidden();
    }
}

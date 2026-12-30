package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.sql.DriverManager;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.cloud.dto.CloudDtos.UpdateFileRequest;
import com.orbit.cloud.dto.CloudDtos.UpdateFolderRequest;
import com.orbit.cloud.preview.PreviewRepository;
import com.orbit.cloud.storage.DbBlobStore;
import com.orbit.cloud.storage.LocalFileSharer;
import com.orbit.cloud.storage.LocalStorageService;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ApiException;
import com.orbit.team.TeamService;

/**
 * 폴더·미리보기·공용 저장소가 동시에 쓰여도 어긋나지 않는지.
 * 첫 요청을 저장 직전(commit 전)에 멈춰 놓고 둘째 요청을 보내서, 늘 같은 순서로 겹쳐요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_cloud" DB 를 새로 만들어 써요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class CloudConcurrencyDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_cloud";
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
    @Autowired DocumentService docs;
    @Autowired TeamService teamService;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired PlatformTransactionManager txManager;
    @Autowired DataSource dataSource;
    @Autowired PreviewRepository previews;
    @Autowired StorageService storage;
    @Autowired DbBlobStore blobs;

    private long me;
    private long team;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, teams, file_blobs restart identity cascade");
        me = jdbc.queryForObject("insert into users (email, name) values ('me@x.com', '나') returning id", Long.class);
        team = jdbc.queryForObject("insert into teams (name, template) values ('팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, me);
    }

    // ── 겹치기 도우미 ─────────────────────────────────────────

    /** 결과: 성공이면 error 가 null */
    private record Outcome<T>(T value, Throwable error) {
        HttpStatus status() {
            assertThat(error).isInstanceOf(ApiException.class);
            return ((ApiException) error).getStatus();
        }

        T ok() {
            assertThat(error).isNull();
            return value;
        }
    }

    /** first 를 하고 commit 전에 멈춘 뒤 second 를 시작해요. second 가 잠금을 기다리거나 끝나면 first 를 commit 해요 */
    private <T> Outcome<T> overlap(Runnable first, Supplier<T> second) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> a = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            first.run();
            done.countDown();
            await(release);
        }));
        if (!done.await(10, TimeUnit.SECONDS)) {
            a.get(1, TimeUnit.SECONDS);
        }
        CompletableFuture<T> b = CompletableFuture.supplyAsync(second);
        for (int i = 0; i < 500 && !b.isDone() && !someoneWaiting(); i++) {
            Thread.sleep(10);
        }
        release.countDown();
        a.get(20, TimeUnit.SECONDS);
        try {
            return new Outcome<>(b.get(20, TimeUnit.SECONDS), null);
        } catch (ExecutionException e) {
            return new Outcome<>(null, e.getCause());
        }
    }

    private boolean someoneWaiting() {
        return jdbc.queryForObject("""
                select count(*) from pg_stat_activity
                 where datname = current_database() and wait_event_type = 'Lock'""", Integer.class) > 0;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private long folder(String name, Long parent) {
        return cloud.createFolder(team, me, name, parent).id();
    }

    private long upload(Long folderId, String name) {
        return cloud.upload(team, me, folderId, new MockMultipartFile("file", name, "text/plain", new byte[] {1}))
                .file().id();
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private Long folderOf(long fileId) {
        return jdbc.queryForObject("select folder_id from files where id = ?", Long.class, fileId);
    }

    private Supplier<Void> deleting(long folderId) {
        return () -> {
            cloud.deleteFolder(folderId, me);
            return null;
        };
    }

    // ── 폴더 삭제와 겹치기 ────────────────────────────────────

    @Test
    void 하위_폴더를_만드는_중에는_부모를_지울_수_없어요() throws Exception {
        long parent = folder("부모", null);

        var delete = overlap(() -> folder("자식", parent), deleting(parent));

        assertThat(delete.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(count("select count(*) from folders")).isEqualTo(2);
    }

    @Test
    void 지우는_중인_폴더_안에는_폴더를_못_만들어요() throws Exception {
        long parent = folder("부모", null);

        var create = overlap(() -> cloud.deleteFolder(parent, me), () -> folder("자식", parent));

        assertThat(create.status()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(count("select count(*) from folders where deleted_at is null")).isZero(); // 휴지통으로 갔어요
    }

    @Test
    void 업로드_중인_폴더는_지울_수_없어요() throws Exception {
        long target = folder("자료", null);

        var delete = overlap(() -> upload(target, "a.txt"), deleting(target));

        assertThat(delete.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(count("select count(*) from files where folder_id = ?", target)).isEqualTo(1);
    }

    @Test
    void 지우는_중인_폴더에는_업로드할_수_없어요() throws Exception {
        long target = folder("자료", null);

        var upload = overlap(() -> cloud.deleteFolder(target, me), () -> upload(target, "a.txt"));

        assertThat(upload.status()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(count("select count(*) from files")).isZero(); // 최상위로 새지 않아요
    }

    @Test
    void 파일을_옮겨_넣는_중에는_폴더를_지울_수_없어요() throws Exception {
        long target = folder("자료", null);
        long file = upload(null, "a.txt");

        var delete = overlap(() -> cloud.update(file, me, new UpdateFileRequest(null, target, false)),
                deleting(target));

        assertThat(delete.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(folderOf(file)).isEqualTo(target);
    }

    @Test
    void 지우는_중인_폴더로는_옮길_수_없어요() throws Exception {
        long target = folder("자료", null);
        long file = upload(null, "a.txt");

        var move = overlap(() -> cloud.deleteFolder(target, me),
                () -> cloud.update(file, me, new UpdateFileRequest(null, target, false)));

        assertThat(move.status()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(folderOf(file)).isNull();
    }

    @Test
    void 복원_중인_폴더는_지울_수_없어요() throws Exception {
        long target = folder("자료", null);
        long file = upload(target, "a.txt");
        cloud.moveToTrash(file, me);

        var delete = overlap(() -> cloud.restore(file, me), deleting(target));

        assertThat(delete.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(folderOf(file)).isEqualTo(target);
    }

    @Test
    void 원래_폴더가_지워지는_중이면_최상위로_복원하고_서로_기다리지_않아요() throws Exception {
        long target = folder("자료", null);
        long file = upload(target, "a.txt");
        cloud.moveToTrash(file, me);

        var restore = overlap(() -> cloud.deleteFolder(target, me), () -> cloud.restore(file, me));

        assertThat(restore.ok().folderId()).isNull();
        assertThat(count("select count(*) from files where id = ? and deleted_at is null and folder_id is null", file))
                .isEqualTo(1);
    }

    @Test
    void 지우는_중인_폴더의_이름은_못_바꿔요() throws Exception {
        long target = folder("자료", null);

        var rename = overlap(() -> cloud.deleteFolder(target, me), () -> cloud.renameFolder(target, me, "새 이름"));

        assertThat(rename.status()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ── 폴더째 지우기와 겹치기 ────────────────────────────────

    private Supplier<Void> wiping(long folderId) {
        return () -> {
            trash.delete(folderId, me, true);
            return null;
        };
    }

    /** 휴지통 폴더 아래에 쓰는 중인 것은 하나도 없어야 해요 */
    private void assertNothingHidden() {
        assertThat(count("select count(*) from folders p join folders c on c.parent_id = p.id "
                + "where p.deleted_at is not null and c.deleted_at is null")).isZero();
        assertThat(count("select count(*) from folders p join files f on f.folder_id = p.id "
                + "where p.deleted_at is not null and f.deleted_at is null")).isZero();
    }

    @Test
    void 통째로_지우는_것과_하위_폴더_만들기() throws Exception {
        long first = folder("하나", null);
        overlap(() -> folder("자식", first), wiping(first)).ok();
        assertThat(count("select count(*) from folders where deleted_at is null")).isZero();

        long second = folder("둘", null);
        var create = overlap(() -> trash.delete(second, me, true), () -> folder("자식", second));

        assertThat(create.status()).isEqualTo(HttpStatus.NOT_FOUND);
        assertNothingHidden();
    }

    @Test
    void 통째로_지우는_것과_업로드() throws Exception {
        long first = folder("하나", null);
        overlap(() -> upload(first, "a.txt"), wiping(first)).ok();
        assertThat(count("select count(*) from files where deleted_at is null")).isZero();

        long second = folder("둘", null);
        var upload = overlap(() -> trash.delete(second, me, true), () -> upload(second, "a.txt"));

        assertThat(upload.status()).isEqualTo(HttpStatus.NOT_FOUND);
        assertNothingHidden();
    }

    @Test
    void 통째로_지우는_것과_파일_옮기기() throws Exception {
        long first = folder("하나", null);
        long file = upload(null, "a.txt");
        overlap(() -> cloud.update(file, me, new UpdateFileRequest(null, first, false)), wiping(first)).ok();
        assertThat(count("select count(*) from files where deleted_at is null")).isZero();

        long second = folder("둘", null);
        long other = upload(null, "b.txt");
        var move = overlap(() -> trash.delete(second, me, true),
                () -> cloud.update(other, me, new UpdateFileRequest(null, second, false)));

        assertThat(move.status()).isEqualTo(HttpStatus.NOT_FOUND);
        assertNothingHidden();
    }

    @Test
    void 지우는_중인_폴더_속_파일의_이름은_못_바꿔요() throws Exception {
        long target = folder("자료", null);
        long file = upload(target, "a.txt");

        var rename = overlap(() -> trash.delete(target, me, true),
                () -> cloud.update(file, me, new UpdateFileRequest("b.txt", null, false)));

        assertThat(rename.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(count("select count(*) from files where name = 'a.txt'")).isEqualTo(1);
    }

    @Test
    void 지우는_중인_파일을_따로_지워도_묶음_시각이_그대로예요() throws Exception {
        long target = folder("자료", null);
        long file = upload(target, "a.txt");

        overlap(() -> trash.delete(target, me, true), () -> {
            cloud.moveToTrash(file, me);
            return null;
        }).ok();

        assertThat(count("select count(*) from files f join folders p on p.id = f.folder_id "
                + "where f.deleted_at = p.deleted_at")).isEqualTo(1);
    }

    @Test
    void 통째로_지우는_것과_문서_저장() throws Exception {
        jdbc.update("update teams set personal = true where id = ?", team);
        var doc = docs.create(team, me, null, "글", false, "처음");
        long documents = doc.folderId();

        overlap(() -> docs.save(doc.fileId(), me, "고침", docs.read(doc.fileId(), me, null).hash(), false),
                wiping(documents)).ok();
        assertNothingHidden();

        trash.restore(documents, me);
        String hash = docs.read(doc.fileId(), me, null).hash();
        var save = overlap(() -> trash.delete(documents, me, true),
                () -> docs.save(doc.fileId(), me, "또", hash, false));

        assertThat(((ApiException) save.error()).getCode()).isEqualTo("DOC_TRASHED");
        assertNothingHidden();
    }

    @Test
    void 두_폴더를_서로의_안으로_동시에_옮기면_하나만_돼요() throws Exception {
        long a = folder("가", null);
        long b = folder("나", null);

        var second = overlap(() -> cloud.updateFolder(a, me, new UpdateFolderRequest(null, b, null)),
                () -> cloud.updateFolder(b, me, new UpdateFolderRequest(null, a, null)));

        assertThat(second.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(count("select count(*) from folders where parent_id is null")).isEqualTo(1);
    }

    @Test
    void 복원과_비우기가_겹쳐요() throws Exception {
        long first = folder("하나", null);
        upload(first, "a.txt");
        trash.delete(first, me, true);
        var empty = overlap(() -> trash.restore(first, me), () -> cloud.emptyTrash(team, me));
        assertThat(empty.ok()).isZero();
        assertThat(count("select count(*) from files where deleted_at is null")).isEqualTo(1);

        trash.delete(first, me, true);
        var restore = overlap(() -> cloud.emptyTrash(team, me), () -> trash.restore(first, me));

        assertThat(restore.status()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(count("select count(*) from folders")).isZero();
    }

    @Test
    void 복원과_같은_이름_폴더_만들기() throws Exception {
        long first = folder("자료", null);
        trash.delete(first, me, true);
        var restore = overlap(() -> folder("자료", null), () -> trash.restore(first, me));
        assertThat(restore.ok().name()).isEqualTo("자료 (2)");

        long second = folder("기획", null);
        trash.delete(second, me, true);
        var create = overlap(() -> trash.restore(second, me), () -> folder("기획", null));

        assertThat(create.status()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void 비우기와_팀_삭제가_겹쳐도_서로_기다리지_않아요() throws Exception {
        long target = folder("자료", null);
        upload(target, "a.pptx");
        trash.delete(target, me, true);

        overlap(() -> cloud.emptyTrash(team, me), () -> {
            teamService.deleteAlone(team, me);
            return null;
        }).ok();
        assertThat(count("select count(*) from teams")).isZero();

        team = jdbc.queryForObject("insert into teams (name, template) values ('팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, me);
        long next = folder("자료", null);
        upload(next, "a.pptx");
        trash.delete(next, me, true);

        var empty = overlap(() -> teamService.deleteAlone(team, me), () -> cloud.emptyTrash(team, me));

        // 팀원 확인을 먼저 지나면 0개, 팀이 먼저 지워지면 403. 올린 파일의 미리보기 작업도 잠금을 기다려서 순서가 정해져 있지 않아요.
        // 서로 기다리다 멈추면(교착) ApiException 이 아니라서 여기서 걸려요
        if (empty.error() == null) {
            assertThat(empty.value()).isZero();
        } else {
            assertThat(empty.status()).isEqualTo(HttpStatus.FORBIDDEN);
        }
        assertThat(count("select count(*) from teams")).isZero();
    }

    private long launch(String title) {
        return tx.execute(status -> {
            long folderId = bundles.attach(team, me, CloudBundles.LAUNCHPAD_ROOT, title,
                    bundles.store(List.of(new CloudBundles.Doc("시작하기.md", "첫 단계")))).folderId();
            // 발사는 이름 → 팀 행 순서예요
            jdbc.queryForList("select id from teams where id = ? for no key update", Long.class, team);
            return folderId;
        });
    }

    @Test
    void 설계도_폴더를_지우는_것과_발사() throws Exception {
        long design = launch("앱");
        long top = jdbc.queryForObject("select parent_id from folders where id = ?", Long.class, design);
        overlap(() -> launch("둘"), wiping(top)).ok();
        assertNothingHidden();

        long again = launch("셋");
        long newTop = jdbc.queryForObject("select parent_id from folders where id = ?", Long.class, again);
        overlap(() -> trash.delete(newTop, me, true), () -> launch("넷")).ok();

        assertNothingHidden();
        assertThat(count("select count(*) from folders where name = '넷' and deleted_at is null")).isEqualTo(1);
    }

    @Test
    void 복원은_나무_잠금을_잡기_전에_폴더를_잠그지_않아요() throws Exception {
        long design = launch("앱");
        long oldTop = jdbc.queryForObject("select parent_id from folders where id = ?", Long.class, design);
        trash.delete(design, me, true);
        trash.delete(oldTop, me, true);
        // 원래 부모가 휴지통이라, 복원은 새 설계도 폴더를 갈 곳으로 잡아요
        long top = jdbc.queryForObject("select parent_id from folders where id = ?", Long.class, launch("새"));

        try (var other = dataSource.getConnection(); var statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.execute("select pg_advisory_xact_lock(hashtextextended('orbit-folder-tree:" + team + "', 0))");
            var restore = CompletableFuture.supplyAsync(() -> trash.restore(design, me));
            for (int i = 0; i < 500 && !restore.isDone() && !someoneWaiting(); i++) {
                Thread.sleep(10);
            }
            assertThat(restore).isNotDone();
            try {
                // 나무 잠금을 쥔 지우기 · 옮기기가 맨 위 설계도 폴더를 잡아도 기다릴 일이 없어야 해요
                statement.executeQuery("select id from folders where id = " + top + " for update nowait").close();
            } finally {
                other.rollback();
            }
            assertThat(restore.get(20, TimeUnit.SECONDS).parentId()).isEqualTo(top);
        }
    }

    @Test
    void 합치는_중에_따로_복원된_파일은_옮기지_않아요() throws Exception {
        long design = launch("앱");
        long oldTop = jdbc.queryForObject("select parent_id from folders where id = ?", Long.class, design);
        long loose = upload(oldTop, "메모.txt");
        trash.delete(oldTop, me, true);
        launch("새");

        overlap(() -> cloud.restore(loose, me), () -> trash.restore(oldTop, me)).ok();

        assertThat(folderOf(loose)).isNull(); // 든 폴더가 휴지통이라 맨 위로 복원한 그대로
        assertNothingHidden();
    }

    // ── 같은 이름 ─────────────────────────────────────────────

    @Test
    void 같은_이름의_폴더를_동시에_만들면_하나만_생겨요() throws Exception {
        var second = overlap(() -> folder("회의록", null), () -> folder("회의록", null));

        assertThat(second.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(count("select count(*) from folders")).isEqualTo(1);
    }

    @Test
    void 이름_바꾸기와_만들기가_겹쳐도_같은_이름이_둘_생기지_않아요() throws Exception {
        long old = folder("옛 이름", null);

        var create = overlap(() -> cloud.renameFolder(old, me, "회의록"), () -> folder("회의록", null));

        assertThat(create.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(count("select count(*) from folders where name = '회의록'")).isEqualTo(1);
    }

    @Test
    void 이미_같은_이름이_둘이어도_업로드는_가장_새_파일의_새_버전이_돼요() {
        upload(null, "a.txt");
        long newer = jdbc.queryForObject("insert into files (team_id, name) values (?, 'a.txt') returning id",
                Long.class, team);

        assertThat(upload(null, "a.txt")).isEqualTo(newer);
    }

    // ── 미리보기 ──────────────────────────────────────────────

    private long pendingVersion(String name) {
        long file = upload(null, name);
        long version = jdbc.queryForObject("select current_version_id from files where id = ?", Long.class, file);
        jdbc.update("delete from file_previews where version_id = ?", version);
        previews.insertPending(version);
        return version;
    }

    private String savePdf() {
        return storage.save(new ByteArrayInputStream(new byte[] {1, 2, 3})).key();
    }

    private int blobCount(String key) {
        return count("select count(*) from file_blobs where storage_key = ?", key);
    }

    @Test
    void 늦게_온_실패는_완료를_덮지_못해요() {
        long version = pendingVersion("a.pptx");
        assertThat(previews.markReady(version, "pdf-1")).isTrue();

        previews.markFailed(version, "실패");

        assertThat(previews.find(version).orElseThrow().status()).isEqualTo("READY");
    }

    @Test
    void 늦게_온_성공은_false_라서_만든_PDF_를_지워요() {
        long version = pendingVersion("a.pptx");
        assertThat(previews.markReady(version, "pdf-1")).isTrue();

        assertThat(previews.markReady(version, "pdf-2")).isFalse();
        assertThat(previews.find(version).orElseThrow().storageKey()).isEqualTo("pdf-1");
    }

    @Test
    void 실패로_적힌_뒤에_성공하면_완료가_돼요() {
        long version = pendingVersion("a.pptx");
        previews.markFailed(version, "실패");

        assertThat(previews.markReady(version, "pdf-1")).isTrue();
        assertThat(previews.find(version).orElseThrow().status()).isEqualTo("READY");
    }

    @Test
    void 변환이_끝나는_중에_휴지통을_비워도_PDF_가_남지_않아요() throws Exception {
        long version = pendingVersion("a.pptx");
        long file = jdbc.queryForObject("select file_id from file_versions where id = ?", Long.class, version);
        cloud.moveToTrash(file, me);
        String pdf = savePdf();

        var empty = overlap(() -> assertThat(previews.markReady(version, pdf)).isTrue(),
                () -> cloud.emptyTrash(team, me));

        assertThat(empty.ok()).isEqualTo(1);
        assertThat(blobCount(pdf)).isZero();
    }

    @Test
    void 휴지통을_비우는_중에_끝난_변환은_false_를_받아요() throws Exception {
        long version = pendingVersion("a.pptx");
        long file = jdbc.queryForObject("select file_id from file_versions where id = ?", Long.class, version);
        cloud.moveToTrash(file, me);

        var ready = overlap(() -> cloud.emptyTrash(team, me), () -> previews.markReady(version, "pdf-late"));

        assertThat(ready.ok()).isFalse();
    }

    // ── 공용 저장소 ───────────────────────────────────────────

    private LocalFileSharer sharer(String key) {
        LocalStorageService local = mock(LocalStorageService.class);
        when(local.load(key)).thenReturn(new ByteArrayResource(new byte[] {7, 8}));
        return new LocalFileSharer(blobs, local, txManager, true);
    }

    @Test
    void 다른_서버가_올리는_중인_파일은_건너뛰고_다음에_올려요() throws Exception {
        long file = jdbc.queryForObject("insert into files (team_id, name) values (?, 'old') returning id",
                Long.class, team);
        jdbc.update("""
                insert into file_versions (file_id, version_no, storage_key, size_bytes) values (?, 1, 'old-key', 2)""",
                file);
        LocalFileSharer sharer = sharer("old-key");

        try (var other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (var s = other.createStatement()) {
                s.execute("select pg_advisory_xact_lock(hashtextextended('orbit-blob:old-key', 0))");
            }
            assertThat((Integer) ReflectionTestUtils.invokeMethod(sharer, "shareAll")).isZero();
            other.rollback();
        }
        assertThat((Integer) ReflectionTestUtils.invokeMethod(sharer, "shareAll")).isEqualTo(1);
        assertThat(count("select count(*) from file_blobs where storage_key = 'old-key' and size_bytes = 2"))
                .isEqualTo(1);
    }

    @Test
    void 하루_넘게_다_못_쓴_파일만_지워요() {
        jdbc.update("insert into file_blobs (storage_key, created_at) values ('버려짐', now() - interval '25 hours')");
        jdbc.update("insert into file_blobs (storage_key) values ('쓰는중')");
        jdbc.update("""
                insert into file_blobs (storage_key, size_bytes, created_at)
                values ('다씀', 1, now() - interval '25 hours')""");

        assertThat((Integer) ReflectionTestUtils.invokeMethod(blobs, "deleteAbandoned")).isEqualTo(1);
        assertThat(jdbc.queryForList("select storage_key from file_blobs order by storage_key", String.class))
                .containsExactlyInAnyOrder("다씀", "쓰는중");
    }
}

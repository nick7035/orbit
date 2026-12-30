package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Instant;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.ai.FileAiRepository;
import com.orbit.cloud.dto.CloudDtos.UpdateFileRequest;
import com.orbit.cloud.dto.DocumentDtos.DocumentText;
import com.orbit.cloud.dto.DocumentDtos.SavedDocument;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ApiException;
import com.orbit.common.auth.UserTokens;

/**
 * 개인 공간의 문서 저장을 진짜 DB 로 확인해요. 설계: docs/개인공간-문서-설계.md 10장
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_docs" DB 를 새로 만들어 써요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class DocumentDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_docs";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    @Autowired DocumentService docs;
    @Autowired CloudService cloud;
    @Autowired CloudBundles bundles;
    @Autowired RetiredBlobs retired;
    @Autowired CloudFileRepository files;
    @Autowired FileAiRepository ai;
    @Autowired FileAiReader aiReader;
    @Autowired StorageService storage;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired WebApplicationContext web;
    @Autowired UserTokens jwt;

    private long me;
    private long other;
    private long space;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, teams, file_blobs, retired_blobs restart identity cascade");
        me = user("me@x.com");
        other = user("other@x.com");
        space = team(true, me);
    }

    private long user(String email) {
        return jdbc.queryForObject("insert into users (email, name) values (?, '나') returning id", Long.class, email);
    }

    private long team(boolean personal, long leader) {
        long id = jdbc.queryForObject("insert into teams (name, template, personal, created_by) "
                + "values ('공간', 'DEV', ?, ?) returning id", Long.class, personal, leader);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", id, leader);
        return id;
    }

    private long upload(long team, Long folder, String name, byte[] bytes) {
        return cloud.upload(team, me, folder, new MockMultipartFile("file", name, "text/markdown", bytes)).file().id();
    }

    private long upload(String name, String text) {
        return upload(space, null, name, text.getBytes(StandardCharsets.UTF_8));
    }

    private DocumentText read(long file) {
        return docs.read(file, me, null);
    }

    private SavedDocument save(long file, String text) {
        return docs.save(file, me, text, read(file).hash(), false);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private int versions(long file) {
        return count("select count(*) from file_versions where file_id = ?", file);
    }

    private String key(long file) {
        return jdbc.queryForObject("select v.storage_key from files f join file_versions v on v.id = f.current_version_id "
                + "where f.id = ?", String.class, file);
    }

    private static void assertCode(Throwable e, String code) {
        assertThat(e).isInstanceOfSatisfying(ApiException.class, x -> assertThat(x.getCode()).isEqualTo(code));
    }

    private void assertFails(String code, Runnable work) {
        assertThatThrownBy(work::run).satisfies(e -> assertCode(e, code));
    }

    // ── 만들기 · 목록 ─────────────────────────────────────────

    @Test
    void 새_문서는_비어_있고_이름이_겹치면_번호가_붙어요() {
        DocumentText first = docs.create(space, me, null, null, false, null);
        DocumentText second = docs.create(space, me, null, " ", false, null);
        DocumentText named = docs.create(space, me, null, "회의.MD", false, null);

        assertThat(first.name()).isEqualTo("제목 없음.md");
        assertThat(first.text()).isEmpty();
        assertThat(first.editable()).isTrue();
        assertThat(second.name()).isEqualTo("제목 없음 (2).md");
        assertThat(named.name()).isEqualTo("회의.MD");
        assertFails("BAD_REQUEST", () -> docs.create(space, me, null, "12/25 회의", false, null));
        assertFails("NOT_FOUND", () -> docs.create(space, me, 999L, "a", false, null));
        assertThat(count("select count(*) from file_blobs")).isEqualTo(3); // 실패한 것의 내용은 안 남아요
    }

    @Test
    void 문서_폴더는_맨_위에서_이름으로_찾아요() {
        long outer = cloud.createFolder(space, me, "자료", null).id();
        long inner = cloud.createFolder(space, me, "문서", outer).id();
        assertThat(docs.create(space, me, inner, "안", false, null).folderId()).isEqualTo(inner);
        assertThat(docs.create(space, me, inner, "위", true, null).folderId()).isNull();
        long top = cloud.createFolder(space, me, "문서", null).id();
        var doc = docs.create(space, me, null, "시작하기", false, null);
        assertThat(doc.folderId()).isEqualTo(top);
        assertThat(doc.fixedName()).isFalse();
        cloud.renameFolder(top, me, "옛 문서");
        long empty = cloud.createFolder(space, me, "문서", null).id();
        cloud.deleteFolder(empty, me);
        long next = docs.create(space, me, null, "다음", false, null).folderId();
        assertThat(next).isNotIn(inner, top, empty);
        assertThat(count("select count(*) from folders where parent_id is null and name = '문서' and deleted_at is null")).isOne();
    }

    @Test
    void 동시에_만들어도_폴더는_하나예요() throws Exception {
        assertThat(overlap(() -> docs.create(space, me, null, "글", false, null),
                () -> docs.create(space, me, null, "글", false, null))).isNull();
        assertThat(count("select count(*) from folders")).isOne();
        assertThat(count("select count(*) from files where folder_id is not null")).isEqualTo(2);
    }

    @Test
    void 올린_원본은_첫_버전으로_남아요() throws IOException {
        assertFails("DOC_TOO_LARGE", () -> docs.create(space, me, null, "글", false,
                "x".repeat(DocumentService.MAX_BYTES + 1)));
        assertFails("BAD_REQUEST", () -> docs.create(space, me, null, "글", false, "\ud800"));
        assertThat(count("select count(*) from folders")).isZero();
        assertThat(count("select count(*) from file_blobs")).isZero();
        String text = "\ufeff글\r\n";
        var doc = docs.create(space, me, null, "글", false, text);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        assertThat(storage.load(key(doc.fileId())).getContentAsByteArray()).isEqualTo(bytes);
        assertThat(doc.hash()).isEqualTo(CloudService.sha256(bytes));
        save(doc.fileId(), "수정");
        assertThat(versions(doc.fileId())).isEqualTo(2);
    }

    @Test
    void 즐겨찾기는_내가_별을_누른_문서만_줘요() {
        long first = docs.create(space, me, null, "시작하기", false, null).fileId();
        cloud.setFavorite(first, me, true);
        long second = upload("글.MD", "내용");
        cloud.setFavorite(second, me, true);
        cloud.setFavorite(upload("기타.txt", "내용"), me, true);
        long trash = upload("삭제.md", "내용");
        cloud.setFavorite(trash, me, true);
        cloud.moveToTrash(trash, me);
        jdbc.update("insert into cloud_favorites (user_id, file_id) values (?, ?)", other, upload("남.md", "내용"));
        var page = docs.list(space, me, "무시", "무시", true);
        assertThat(page.next()).isNull();
        assertThat(page.items()).extracting(row -> row.id()).containsExactly(second, first);
        assertThat(page.items()).allMatch(row -> !row.fixedName());
    }

    @Test
    void 다른_공간의_폴더에는_못_만들어요() {
        long mine = team(false, me);
        long folder = cloud.createFolder(mine, me, "팀 폴더", null).id();

        assertFails("NOT_FOUND", () -> docs.create(space, me, folder, "a", false, null));
    }

    @Test
    void 목록은_md_만_최근에_고친_순으로_이어서_줘요() {
        long folder = cloud.createFolder(space, me, "메모", null).id();
        for (int i = 0; i < 52; i++) {
            upload("문서" + i + ".md", "글" + i);
        }
        upload(space, folder, "폴더 안.md", new byte[] {'a'});
        upload("그냥.txt", "글");
        cloud.moveToTrash(upload("버림.md", "글"), me);
        // 시각이 모두 같아도 빠지거나 겹치지 않아야 해요
        jdbc.update("update file_versions set created_at = '2026-12-25T00:00:00.123456Z'");

        var first = docs.list(space, me, null, null, false);
        var second = docs.list(space, me, null, first.next(), false);

        assertThat(first.items()).hasSize(50);
        assertThat(second.items()).hasSize(3);
        assertThat(second.next()).isNull();
        assertThat(first.items()).doesNotContainAnyElementsOf(second.items());
        assertThat(first.items().getFirst().folderName()).isEqualTo("메모");
        assertThat(docs.list(space, me, "문서1", null, false).items()).hasSize(11);
        assertThat(docs.list(space, me, "%", null, false).items()).isEmpty();
        for (String bad : List.of("x", "1", "_", "1_x", "9223372036854775807_1")) {
            assertFails("BAD_REQUEST", () -> docs.list(space, me, null, bad, false));
        }
    }

    // ── 권한 ─────────────────────────────────────────────────

    @Test
    void 개인_공간이_아니거나_내_공간이_아니면_못_써요() {
        long normal = team(false, me);
        long inNormal = upload(normal, null, "a.md", new byte[] {'a'});
        long mine = upload("a.md", "글");

        assertFails("DOCS_PERSONAL_ONLY", () -> docs.list(normal, me, null, null, false));
        assertFails("DOCS_PERSONAL_ONLY", () -> docs.create(normal, me, null, "a", false, null));
        assertFails("DOCS_PERSONAL_ONLY", () -> docs.read(inNormal, me, null));
        assertFails("DOCS_PERSONAL_ONLY", () -> docs.save(inNormal, me, "b", "x", false));
        assertFails("FORBIDDEN", () -> docs.list(space, other, null, null, false));
        assertFails("FORBIDDEN", () -> docs.read(mine, other, null));
        assertFails("FORBIDDEN", () -> docs.save(mine, other, "b", "x", false));
        assertFails("NOT_FOUND", () -> docs.read(999, me, null));
    }

    @Test
    void md_가_아니거나_다른_파일의_버전이면_못_열어요() {
        long txt = upload("a.txt", "글");
        long one = upload("a.md", "하나");
        long two = upload("b.md", "둘");

        assertFails("BAD_REQUEST", () -> read(txt));
        assertFails("BAD_REQUEST", () -> docs.save(txt, me, "b", "x", false));
        assertFails("NOT_FOUND", () -> docs.read(one, me, read(two).versionId()));
    }

    // ── 읽기 ─────────────────────────────────────────────────

    @Test
    void 글을_그대로_주고_비어_있던_해시를_채워요() {
        String text = "\uFEFF# 제목\r\n\r\n본문 😀";
        long file = upload("a.md", text);
        jdbc.update("update file_versions set content_hash = null");

        DocumentText doc = read(file);

        assertThat(doc.text()).isEqualTo(text);
        assertThat(jdbc.queryForObject("select content_hash from file_versions", String.class)).isEqualTo(doc.hash());
    }

    @Test
    void 너무_크거나_UTF8_이_아니면_보기만_돼요() {
        long max = upload(space, null, "꽉.md", "a".repeat(DocumentService.MAX_BYTES).getBytes());
        long big = upload(space, null, "큰.md", "a".repeat(DocumentService.MAX_BYTES + 1).getBytes());
        long euc = upload(space, null, "옛.md", new byte[] {(byte) 0xb0, (byte) 0xa1});

        assertThat(read(max).editable()).isTrue();
        assertThat(read(big)).extracting(DocumentText::reason, DocumentText::text).containsExactly("TOO_LARGE", null);
        assertThat(read(euc)).extracting(DocumentText::reason, DocumentText::editable).containsExactly("NOT_UTF8", false);
    }

    // ── 저장과 버전 ───────────────────────────────────────────

    @Test
    void 올린_버전은_그대로_두고_이어_쓴_것은_버전_하나로_묶어요() {
        long file = upload("a.md", "원본");
        long uploaded = read(file).versionId();

        SavedDocument one = save(file, "하나");
        SavedDocument two = save(file, "둘");

        assertThat(one.versionNo()).isEqualTo(2);
        assertThat(two.versionId()).isEqualTo(one.versionId());
        assertThat(versions(file)).isEqualTo(2);
        assertThat(read(file).text()).isEqualTo("둘");
        assertThat(two.hash()).isEqualTo(read(file).hash());
        assertThat(docs.read(file, me, uploaded))
                .extracting(DocumentText::text, DocumentText::reason).containsExactly("원본", "OLD_VERSION");
    }

    @Test
    void 삼십_분이_지났거나_새_버전을_원하거나_다른_사람이면_새_버전이에요() {
        long file = docs.create(space, me, null, "a", false, null).fileId();
        assertThat(save(file, "1").versionNo()).isEqualTo(1);

        jdbc.update("update file_versions set edit_started_at = now() - interval '29 minutes'");
        assertThat(save(file, "2").versionNo()).isEqualTo(1);
        // 저장해도 시작한 때는 그대로라서, 계속 써도 30분마다 나뉘어요
        jdbc.update("update file_versions set edit_started_at = edit_started_at - interval '2 minutes'");
        assertThat(save(file, "3").versionNo()).isEqualTo(2);
        assertThat(docs.save(file, me, "4", read(file).hash(), true).versionNo()).isEqualTo(3);
        jdbc.update("update file_versions set uploaded_by = ?", other);
        assertThat(save(file, "5").versionNo()).isEqualTo(4);
    }

    @Test
    void 기준이_다르면_덮지_않고_같은_글을_다시_보내면_성공이에요() {
        long file = upload("a.md", "원본");
        String base = read(file).hash();
        SavedDocument saved = docs.save(file, me, "내 글", base, false);
        int blobs = count("select count(*) from file_blobs");

        assertThat(docs.save(file, me, "내 글", base, false)).isEqualTo(saved);
        assertFails("DOC_CHANGED", () -> docs.save(file, me, "저쪽 글", base, false));

        assertThat(read(file).text()).isEqualTo("내 글");
        assertThat(count("select count(*) from file_blobs")).isEqualTo(blobs); // 안 쓴 내용이 남지 않아요
    }

    @Test
    void 해시가_비어_있는_예전_파일도_저장할_때_견줘요() {
        long file = upload("a.md", "원본");
        String base = read(file).hash();
        jdbc.update("update file_versions set content_hash = null");

        assertFails("DOC_CHANGED", () -> docs.save(file, me, "새 글", "다른 해시", false));
        assertThat(docs.save(file, me, "새 글", base, false).versionNo()).isEqualTo(2);
    }

    @Test
    void 크기와_글자를_확인하고_빈_글도_저장해요() {
        long file = upload("a.md", "원본");
        String hash = read(file).hash();

        assertFails("DOC_TOO_LARGE",
                () -> docs.save(file, me, "가".repeat(DocumentService.MAX_BYTES / 3 + 1), hash, false));
        assertFails("BAD_REQUEST", () -> docs.save(file, me, "a\ud800", hash, false));
        save(file, "");
        assertThat(read(file).text()).isEmpty();
        save(file, "a".repeat(DocumentService.MAX_BYTES));
        assertThat(read(file).editable()).isTrue();
    }

    @Test
    void 휴지통에_있으면_읽기만_되고_지웠으면_없는_파일이에요() {
        long file = upload("a.md", "원본");
        String hash = read(file).hash();
        cloud.moveToTrash(file, me);

        assertThat(read(file).reason()).isEqualTo("TRASHED");
        assertFails("DOC_TRASHED", () -> docs.save(file, me, "글", hash, false));
        cloud.emptyTrash(space, me);
        assertFails("NOT_FOUND", () -> docs.save(file, me, "글", hash, false));
    }

    // ── 저장이 다른 기능을 건드리지 않아요 ────────────────────

    @Test
    void 저장해도_알림과_활동_기록이_안_생겨요() {
        long file = docs.create(space, me, null, "a", false, null).fileId();
        save(file, "글");

        assertThat(count("select count(*) from activity_logs")).isZero();
        assertThat(count("select count(*) from notifications")).isZero();
        assertThat(count("select count(*) from files where ai_status is not null")).isZero();
    }

    @Test
    void 발사로_받은_파일은_고친_뒤에도_찾아요() {
        Instant at = Instant.now();
        var bundle = tx.execute(s -> bundles.attach(space, me, CloudBundles.LAUNCHPAD_ROOT, "앱",
                bundles.store(List.of(new CloudBundles.Doc("시작하기.md", "# 시작")))));
        long file = jdbc.queryForObject("select id from files where folder_id = ?", Long.class, bundle.folderId());

        assertThat(read(file).fixedName()).isTrue();
        assertThat(docs.list(space, me, null, null, false).items().getFirst().fixedName()).isTrue();
        save(file, "# 고침");
        save(file, "# 또 고침");

        assertThat(bundles.findReceived(List.of(new CloudBundles.Delivery(space, me, at)), "# 시작").files())
                .containsExactly(new CloudBundles.Received(space, file));
    }

    @Test
    void 바로_못_지운_내용은_적어_두고_나중에_다시_지워요() throws IOException {
        StorageService down = org.mockito.Mockito.mock(StorageService.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("저장소 끊김")).when(down).delete("voice-1");
        new RetiredBlobs(jdbc, down, null, new DocumentSchema(jdbc)).deleteOrRetry("voice-1");

        assertThat(count("select count(*) from retired_blobs where storage_key = 'voice-1'")).isEqualTo(1);
    }

    @Test
    void 받아_둔_링크는_저장_뒤에도_열리고_옛_내용은_한_시간_뒤에_지워요() throws IOException {
        long file = docs.create(space, me, null, "a", false, null).fileId();
        save(file, "하나");
        String old = key(file);
        String url = cloud.links(file, me, null).downloadUrl();

        save(file, "둘");

        var content = cloud.content(url.substring(url.indexOf("token=") + 6));
        assertThat(content.resource().getContentAsString(StandardCharsets.UTF_8)).isEqualTo("둘");
        assertThat(retired.sweep()).isZero();
        assertThat(storage.load(old).getContentAsString(StandardCharsets.UTF_8)).isEqualTo("하나");
        jdbc.update("update retired_blobs set delete_after = now() - interval '1 second'");
        assertThat(retired.sweep()).isEqualTo(2); // 빈 문서와 "하나"
        assertThat(count("select count(*) from file_blobs")).isEqualTo(1);
        assertThat(read(file).text()).isEqualTo("둘");
    }

    @Test
    void 요약하는_중에_글을_고치면_옛_요약을_저장하지_않아요() {
        long file = docs.create(space, me, null, "a", false, null).fileId();
        save(file, "하나");
        ai.markPending(file);
        var job = ai.findJob(file).orElseThrow();
        assertThat(ai.claim(job)).isTrue();

        save(file, "둘"); // 버전 번호는 그대로예요

        assertThat(ai.saveDone(job, "옛 요약", "[]", "m", null)).isFalse();
        assertThat(ai.saveSkipped(job, "건너뜀")).isFalse();
        assertThat(ai.claim(job)).isFalse();
        // 고친 뒤 다시 요청한 요약이 도는 중에 옛 요약이 늦게 끝나도 섞이지 않아요
        ai.markPending(file);
        var again = ai.findJob(file).orElseThrow();
        assertThat(again.versionId()).isEqualTo(job.versionId());
        assertThat(ai.claim(again)).isTrue();
        assertThat(ai.saveDone(job, "옛 요약", "[]", "m", null)).isFalse();
        assertThat(ai.saveDone(again, "새 요약", "[]", "m", null)).isTrue();
        assertThat(aiReader.read(file).stale()).isFalse();

        save(file, "셋");
        assertThat(aiReader.read(file)).satisfies(a -> {
            assertThat(a.stale()).isTrue();
            assertThat(a.status()).isEqualTo("DONE");
            assertThat(a.lines()).containsExactly("새 요약");
        });
    }

    // ── 겹치기 ────────────────────────────────────────────────

    /** first 를 하고 commit 전에 멈춘 뒤 second 를 시작해요. second 가 잠금을 기다리거나 끝나면 first 를 commit 해요 */
    private <T> Throwable overlap(Runnable first, Supplier<T> second) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> a = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            first.run();
            done.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }));
        if (!done.await(10, TimeUnit.SECONDS)) {
            a.get(1, TimeUnit.SECONDS);
        }
        CompletableFuture<T> b = CompletableFuture.supplyAsync(second);
        for (int i = 0; i < 500 && !b.isDone() && count("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'") == 0; i++) {
            Thread.sleep(10);
        }
        release.countDown();
        a.get(20, TimeUnit.SECONDS);
        try {
            b.get(20, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        }
    }

    @Test
    void 두_창이_동시에_저장하면_하나만_되고_나머지는_알려_줘요() throws Exception {
        long file = upload("a.md", "원본");
        String base = read(file).hash();

        Throwable second = overlap(() -> docs.save(file, me, "창 1", base, false),
                () -> docs.save(file, me, "창 2", base, false));

        assertCode(second, "DOC_CHANGED");
        assertThat(read(file).text()).isEqualTo("창 1");
    }

    @Test
    void 이름을_바꾸는_사이에_저장해도_저장한_글이_남아요() throws Exception {
        long file = upload("a.md", "원본");
        String base = read(file).hash();

        Throwable save = overlap(() -> cloud.update(file, me, new UpdateFileRequest("b.md", null, false)),
                () -> docs.save(file, me, "새 글", base, false));

        assertThat(save).isNull();
        assertThat(read(file)).extracting(DocumentText::name, DocumentText::text).containsExactly("b.md", "새 글");
    }

    @Test
    void 저장하는_사이에_이름을_바꿔도_둘_다_남아요() throws Exception {
        long file = upload("a.md", "원본");
        String base = read(file).hash();

        Throwable rename = overlap(() -> docs.save(file, me, "새 글", base, false),
                () -> cloud.update(file, me, new UpdateFileRequest("b.md", null, false)));

        assertThat(rename).isNull();
        assertThat(read(file)).extracting(DocumentText::name, DocumentText::text).containsExactly("b.md", "새 글");
    }

    @Test
    void 같은_이름으로_올리는_것과_겹쳐도_서로_기다리지_않아요() throws Exception {
        long file = upload("a.md", "원본");
        String base = read(file).hash();

        assertCode(overlap(() -> upload("a.md", "올린 글"), () -> docs.save(file, me, "새 글", base, false)),
                "DOC_CHANGED");
        assertThat(read(file).text()).isEqualTo("올린 글");

        String now = read(file).hash();
        assertThat(overlap(() -> docs.save(file, me, "새 글", now, false), () -> upload("a.md", "또 올린 글"))).isNull();
        assertThat(read(file).text()).isEqualTo("또 올린 글");
        assertThat(jdbc.queryForList("select version_no from file_versions where file_id = ? order by 1",
                Integer.class, file)).containsExactly(1, 2, 3, 4);
    }

    @Test
    void 휴지통에_넣는_것과_겹쳐도_글이_남아요() throws Exception {
        long file = upload("a.md", "원본");
        String base = read(file).hash();

        assertCode(overlap(() -> { cloud.moveToTrash(file, me); files.flush(); },
                () -> docs.save(file, me, "새 글", base, false)), "DOC_TRASHED");
        cloud.restore(file, me);
        assertThat(overlap(() -> docs.save(file, me, "새 글", base, false), () -> {
            cloud.moveToTrash(file, me);
            return null;
        })).isNull();
        assertThat(read(file)).extracting(DocumentText::reason, DocumentText::text).containsExactly("TRASHED", "새 글");
    }

    @Test
    void 복원은_이름을_기다리는_동안_파일을_잡고_있지_않아요() throws Exception {
        long file = upload("a.md", "원본");
        cloud.moveToTrash(file, me);

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            files.lockName(space, null, "a.md");
            locked.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<?> restore = CompletableFuture.supplyAsync(() -> cloud.restore(file, me));
        for (int i = 0; i < 500 && count("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'") == 0; i++) {
            Thread.sleep(10);
        }
        try {
            // 잡고 있으면 여기서 바로 오류가 나요 (저장은 이름 → 파일 순서라 서로 기다리게 돼요)
            List<Long> free = tx.execute(s -> jdbc.queryForList("select id from files where id = ? for update nowait",
                    Long.class, file));
            assertThat(free).containsExactly(file);
        } finally {
            release.countDown();
        }
        holder.get(20, TimeUnit.SECONDS);
        restore.get(20, TimeUnit.SECONDS);
        assertThat(count("select count(*) from files where deleted_at is null")).isEqualTo(1);
    }

    @Test
    void 두_번_복원하면_한_번만_돼요() throws Exception {
        long file = upload("a.md", "원본");
        cloud.moveToTrash(file, me);

        assertThat(overlap(() -> { cloud.restore(file, me); files.flush(); }, () -> cloud.restore(file, me))).isNull();
        assertThat(count("select count(*) from files where deleted_at is null and name = 'a.md'")).isEqualTo(1);
    }

    @Test
    void 실패한_저장의_내용은_버전이_안_쓸_때만_지워요() {
        long file = upload("a.md", "원본");
        int blobs = count("select count(*) from file_blobs");
        storage.save(new ByteArrayInputStream(new byte[] {1})); // 남의 것은 건드리지 않아요

        assertFails("DOC_CHANGED", () -> docs.save(file, me, "글", "틀린 기준", false));

        assertThat(count("select count(*) from file_blobs")).isEqualTo(blobs + 1);
    }

    // ── HTTP ─────────────────────────────────────────────────

    @Test
    void 주소로_만들고_읽고_저장해요() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(web).build();
        String token = "Bearer " + jwt.issue(me).value();

        mvc.perform(post("/api/teams/" + space + "/documents").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"" + "x".repeat(DocumentService.MAX_BYTES + 1) + "\"}"))
                .andExpect(status().is(413)).andExpect(jsonPath("$.error.code").value("DOC_TOO_LARGE"));
        mvc.perform(get("/api/teams/" + space + "/documents")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/teams/" + space + "/documents").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"메모\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("메모.md"));
        long file = jdbc.queryForObject("select id from files", Long.class);
        String hash = read(file).hash();
        mvc.perform(put("/api/files/" + file + "/text").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"# 글\\n\",\"baseHash\":\"" + hash + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.versionNo").value(1));
        mvc.perform(get("/api/files/" + file + "/text").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.text").value("# 글\n"));
        mvc.perform(put("/api/files/" + file + "/text").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"x\",\"baseHash\":\"" + hash + "\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("DOC_CHANGED"));
        mvc.perform(put("/api/files/" + file + "/text").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"baseHash\":\"" + hash + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/teams/" + space + "/documents").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].name").value("메모.md"));
    }
}

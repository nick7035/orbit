package com.orbit.dm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.dm.DmDtos.HiddenEvent;
import com.orbit.dm.DmDtos.MessageEvent;
import com.orbit.dm.DmDtos.MessageView;
import com.orbit.dm.DmDtos.Peer;
import com.orbit.dm.DmDtos.ReadEvent;
import com.orbit.dm.DmDtos.ThreadView;

/**
 * 1:1 대화를 진짜 DB 로 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요. 없으면 건너뛰어요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.ai.stt.worker=false", "orbit.ai.minutes.worker=false", "orbit.meeting.presence.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret",
        "orbit.realtime.relay=false"
})
class DmServiceDbTest {

    /** 2026-12-08(화) 23:30 한국 시간. 방해 금지 확인용 */
    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-12-08T14:30:00Z"), ZoneId.of("Asia/Seoul"));
        }
    }

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
    private static final byte[] GIF = "GIF89a..........".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WEBP = "RIFF....WEBPVP8 ........".getBytes(StandardCharsets.US_ASCII);

    @Autowired JdbcTemplate jdbc;
    @Autowired DmService service;
    @Autowired DmController controller;
    @Autowired DmFileSigner signer;
    @MockitoSpyBean RealtimeRelay realtime;
    @MockitoSpyBean StorageService storage;

    private final ExecutorService pool = Executors.newCachedThreadPool();

    long a;
    long b;
    long team;
    /** 대부분의 테스트는 team 프로젝트 안의 대화예요 */
    In dm;

    /** 한 프로젝트 안의 1:1 대화 (서비스에 프로젝트 번호를 붙여 불러요) */
    final class In {
        final long t;

        In(long t) {
            this.t = t;
        }

        MessageView send(long me, long peer, String body) {
            return service.send(me, t, peer, body, null);
        }

        MessageView sendFile(long me, long peer, MultipartFile file) {
            return service.sendFile(me, t, peer, file, null);
        }

        List<ThreadView> threads(long me) {
            return service.threads(me, t);
        }

        List<Peer> people(long me) {
            return service.people(me, t);
        }

        DmDtos.Conversation conversation(long me, long peer) {
            return service.conversation(me, t, peer);
        }

        List<MessageView> messages(long me, long peer, Long before, int size) {
            return service.messages(me, t, peer, before, size);
        }

        void read(long me, long peer, Long messageId) {
            service.read(me, t, peer, messageId);
        }

        void hide(long me, long peer) {
            service.hide(me, t, peer);
        }
    }

    @BeforeEach
    void setUp() {
        a = user("가람");
        b = user("나래");
        team = team(a, b);
        dm = new In(team);
        clearInvocations(realtime);
    }

    @AfterEach
    void 끄기() {
        pool.shutdownNow();
    }

    // ── 도움 ──

    long user(String name) {
        return jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', ?) returning id",
                Long.class, "dm-" + System.nanoTime() + "@test.local", name);
    }

    /** 첫 사람이 팀장 */
    long team(long... members) {
        long id = jdbc.queryForObject("insert into teams (name, template) values ('대화팀', 'DEV') returning id",
                Long.class);
        for (int i = 0; i < members.length; i++) {
            jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, ?)", id, members[i],
                    i == 0 ? "LEADER" : "MEMBER");
        }
        return id;
    }

    void leave(long userId) {
        jdbc.update("delete from team_members where user_id = ?", userId);
    }

    static MockMultipartFile file(String name, byte[] content) {
        return new MockMultipartFile("file", name, "image/png", content);
    }

    static byte[] padded(byte[] head, int size) {
        return Arrays.copyOf(head, size);
    }

    static void fails(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    static String token(MessageView m) {
        return m.file().url().substring(m.file().url().indexOf("token=") + 6);
    }

    record Sent(long to, String destination, Object payload) {
    }

    /** 지금까지 실시간으로 보낸 것 */
    List<Sent> sent() {
        return mockingDetails(realtime).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("toUser"))
                .map(i -> new Sent(i.getArgument(0), i.getArgument(1), i.getArgument(2)))
                .toList();
    }

    int threadCount(long x, long y) {
        return jdbc.queryForObject("select count(*) from dm_threads where user_low_id = ? and user_high_id = ?",
                Integer.class, Math.min(x, y), Math.max(x, y));
    }

    int messageCount(long x, long y) {
        return jdbc.queryForObject("select count(*) from dm_messages m join dm_threads t on t.id = m.thread_id "
                + "where t.user_low_id = ? and t.user_high_id = ?", Integer.class, Math.min(x, y), Math.max(x, y));
    }

    // ── 테스트 ──

    @Test
    void 같은_팀이면_보내지고_두_사람_목록에_하나씩_보여요() {
        MessageView m = dm.send(a, b, "  이것 좀 봐 줘  ");
        assertThat(m.body()).isEqualTo("이것 좀 봐 줘");
        assertThat(m.senderId()).isEqualTo(a);
        assertThat(m.file()).isNull();

        ThreadView mine = dm.threads(a).getFirst();
        ThreadView theirs = dm.threads(b).getFirst();
        assertThat(dm.threads(a)).hasSize(1);
        assertThat(dm.threads(b)).hasSize(1);
        assertThat(mine.peer()).isEqualTo(new Peer(b, "나래"));
        assertThat(mine.lastMine()).isTrue();
        assertThat(mine.unread()).isZero();
        assertThat(mine.canSend()).isTrue();
        assertThat(mine.status()).isEqualTo("offline");
        assertThat(mine.lastAt()).isEqualTo(m.createdAt());
        assertThat(theirs.peer()).isEqualTo(new Peer(a, "가람"));
        assertThat(theirs.lastText()).isEqualTo("이것 좀 봐 줘");
        assertThat(theirs.lastMine()).isFalse();
        assertThat(theirs.unread()).isEqualTo(1);
        assertThat(service.unread(b, team)).isEqualTo(new DmDtos.Unread(true, 1, List.of()));
        assertThat(dm.messages(b, a, null, 50)).extracting(MessageView::id).containsExactly(m.id());
    }

    @Test
    void 별명이_있으면_별명으로_보여요() {
        jdbc.update("update users set nickname = '나래짱' where id = ?", b);
        assertThat(dm.conversation(a, b).peer().name()).isEqualTo("나래짱");
        assertThat(dm.people(a)).containsExactly(new Peer(b, "나래짱"));
    }

    @Test
    void 같은_팀이_아니면_없는_회원과_똑같이_404() {
        long stranger = user("남");
        for (long peer : new long[] {stranger, Long.MAX_VALUE}) {
            fails(ErrorCode.USER_NOT_FOUND, () -> dm.send(a, peer, "안녕"));
            fails(ErrorCode.USER_NOT_FOUND, () -> dm.sendFile(a, peer, file("a.png", PNG)));
            fails(ErrorCode.USER_NOT_FOUND, () -> dm.conversation(a, peer));
            fails(ErrorCode.USER_NOT_FOUND, () -> dm.messages(a, peer, null, 50));
            fails(ErrorCode.USER_NOT_FOUND, () -> dm.read(a, peer, 1L));
            fails(ErrorCode.USER_NOT_FOUND, () -> dm.hide(a, peer));
        }
        assertThat(threadCount(a, stranger)).isZero();
    }

    @Test
    void 상대가_나가면_남은_사람은_읽기만_되고_나간_사람은_그_프로젝트_대화를_못_봐요() {
        MessageView m = dm.send(a, b, "나가기 전");
        leave(a);

        assertThat(dm.messages(b, a, null, 50)).extracting(MessageView::body).containsExactly("나가기 전");
        fails(ErrorCode.NOT_TEAM_MEMBER, () -> dm.messages(a, b, null, 50));
        fails(ErrorCode.NOT_TEAM_MEMBER, () -> dm.threads(a));
        assertThat(dm.conversation(b, a).canSend()).isFalse();
        dm.read(b, a, m.id());
        assertThat(service.unread(b, team).count()).isZero();
        dm.hide(b, a);
        assertThat(dm.threads(b)).isEmpty();

        fails(ErrorCode.NOT_TEAM_MEMBER, () -> dm.send(a, b, "또"));
        fails(ErrorCode.DM_NOT_TEAMMATE, () -> dm.send(b, a, "또"));
        fails(ErrorCode.NOT_TEAM_MEMBER, () -> dm.sendFile(a, b, file("a.png", PNG)));
        assertThat(messageCount(a, b)).isEqualTo(1);
    }

    @Test
    void 같은_팀의_팀장이라도_남의_대화_파일은_열_수_없어요() {
        long leader = user("팀장");
        In dm = new In(team(leader, a, b));
        MessageView m = dm.sendFile(a, b, file("비밀.png", PNG));

        assertThat(dm.messages(leader, a, null, 50)).isEmpty();
        assertThat(dm.messages(leader, b, null, 50)).isEmpty();
        fails(ErrorCode.FORBIDDEN, () -> service.fileContent(m.id(), signer.sign(m.id(), leader)));
        // 당사자의 서명을 다른 메시지에 붙일 수도 없어요
        MessageView other = dm.sendFile(a, leader, file("b.png", PNG));
        fails(ErrorCode.FORBIDDEN, () -> service.fileContent(other.id(), token(m)));
        fails(ErrorCode.FORBIDDEN, () -> service.fileContent(m.id(), "x.y"));

        assertThat(service.fileContent(m.id(), token(m)).name()).isEqualTo("비밀.png");
        assertThat(service.fileContent(m.id(), token(dm.messages(b, a, null, 50).getFirst())).image()).isTrue();
    }

    @Test
    void 팀에서_나간_사람은_전에_받은_파일_주소로도_못_열어요() {
        MessageView m = dm.sendFile(a, b, file("비밀.png", PNG));
        String mine = token(dm.messages(b, a, null, 50).getFirst());
        assertThat(service.fileContent(m.id(), mine).image()).isTrue();

        jdbc.update("delete from team_members where team_id = ? and user_id = ?", team, b);

        fails(ErrorCode.FORBIDDEN, () -> service.fileContent(m.id(), mine));
        assertThat(service.fileContent(m.id(), token(m)).image()).isTrue(); // 남은 사람은 그대로
    }

    @Test
    void 같은_열쇠로_다시_보내면_한_번만_남아요() {
        long first = service.send(a, team, b, "안녕", "k-1").id();
        assertThat(service.send(a, team, b, "안녕", "k-1").id()).isEqualTo(first);
        long photo = service.sendFile(a, team, b, file("a.png", PNG), "k-2").id();
        assertThat(service.sendFile(a, team, b, file("a.png", PNG), "k-2").id()).isEqualTo(photo);
        service.send(b, team, a, "안녕", "k-1"); // 다른 사람의 같은 열쇠는 따로예요

        assertThat(dm.messages(a, b, null, 50)).hasSize(3);
    }

    @Test
    void 두_사람이_동시에_첫_메시지를_보내도_방은_하나_메시지는_둘() throws Exception {
        for (int i = 0; i < 10; i++) {
            long x = user("동시1");
            long y = user("동시2");
            In dm = new In(team(x, y));
            together(() -> dm.send(x, y, "먼저"), () -> dm.send(y, x, "나도"));
            assertThat(threadCount(x, y)).isEqualTo(1);
            assertThat(messageCount(x, y)).isEqualTo(2);
            assertThat(dm.threads(x)).hasSize(1);
            assertThat(dm.threads(y)).hasSize(1);
        }
    }

    private void together(Runnable first, Runnable second) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<Void>> runs = new ArrayList<>();
        for (Runnable task : List.of(first, second)) {
            runs.add(CompletableFuture.runAsync(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                task.run();
            }, pool));
        }
        start.countDown();
        for (CompletableFuture<Void> run : runs) {
            run.get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    void 안_읽은_수는_내_것을_빼고_읽음은_뒤로_가지_않아요() {
        long first = dm.send(a, b, "1").id();
        long second = dm.send(a, b, "2").id();
        long third = dm.send(a, b, "3").id();
        assertThat(service.unread(a, team).count()).isZero();
        assertThat(service.unread(b, team).count()).isEqualTo(3);
        assertThat(dm.conversation(a, b).peerReadId()).isZero();

        dm.read(b, a, second);
        assertThat(service.unread(b, team).count()).isEqualTo(1);
        assertThat(dm.conversation(b, a).unread()).isEqualTo(1);
        assertThat(dm.conversation(a, b).peerReadId()).isEqualTo(second);

        dm.read(b, a, first);
        assertThat(dm.conversation(a, b).peerReadId()).isEqualTo(second);

        dm.read(b, a, Long.MAX_VALUE);
        assertThat(dm.conversation(a, b).peerReadId()).isEqualTo(third);
        // 큰 번호를 보냈어도 그 뒤에 오는 메시지는 안 읽음
        dm.send(a, b, "4");
        assertThat(service.unread(b, team).count()).isEqualTo(1);

        fails(ErrorCode.INVALID_INPUT, () -> dm.read(b, a, null));
        fails(ErrorCode.INVALID_INPUT, () -> dm.read(b, a, 0L));
        fails(ErrorCode.INVALID_INPUT, () -> dm.read(b, a, -1L));
    }

    @Test
    void 숨기면_내_목록에서만_빠지고_새_메시지가_오면_다시_보여요() {
        dm.send(a, b, "지난 이야기");
        dm.hide(b, a);
        assertThat(dm.threads(b)).isEmpty();
        assertThat(service.unread(b, team).count()).isZero();
        assertThat(dm.threads(a)).hasSize(1);

        dm.send(a, b, "새 이야기");
        assertThat(dm.threads(b)).singleElement().satisfies(t -> assertThat(t.unread()).isEqualTo(1));
        assertThat(dm.messages(b, a, null, 50)).extracting(MessageView::body)
                .containsExactly("지난 이야기", "새 이야기");
    }

    @Test
    void 나에게_보내기와_빈_글_2001자는_400() {
        fails(ErrorCode.DM_SELF, () -> dm.send(a, a, "나에게"));
        fails(ErrorCode.DM_SELF, () -> dm.conversation(a, a));
        assertThat(ErrorCode.DM_SELF.status().value()).isEqualTo(400);
        fails(ErrorCode.INVALID_INPUT, () -> dm.send(a, b, null));
        fails(ErrorCode.INVALID_INPUT, () -> dm.send(a, b, "  \n "));
        fails(ErrorCode.INVALID_INPUT, () -> dm.send(a, b, "가".repeat(2001)));
        assertThat(threadCount(a, b)).isZero();
        assertThat(dm.send(a, b, " " + "가".repeat(2000) + " ").body()).hasSize(2000);
    }

    @Test
    void HTML_과_이름만_png_인_글은_파일이고_내려받기로_가요() {
        MessageView html = dm.sendFile(a, b, new MockMultipartFile("file", "x.html", "text/html",
                "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8)));
        MessageView fake = dm.sendFile(a, b, file("그림.png", "그냥 글이에요".getBytes(StandardCharsets.UTF_8)));
        assertThat(html.file().kind()).isEqualTo("FILE");
        assertThat(fake.file().kind()).isEqualTo("FILE");
        assertThat(dm.threads(b).getFirst().lastText()).isEqualTo("파일: 그림.png");

        for (MessageView m : List.of(html, fake)) {
            HttpHeaders headers = controller.file(m.id(), token(m)).getHeaders();
            assertThat(headers.getContentType()).hasToString("application/octet-stream");
            assertThat(headers.getFirst("Content-Disposition")).startsWith("attachment");
            assertSafeHeaders(headers);
        }

        MessageView photo = dm.sendFile(a, b, file("진짜.png", PNG));
        HttpHeaders headers = controller.file(photo.id(), token(photo)).getHeaders();
        assertThat(headers.getContentType()).hasToString("image/png");
        assertThat(headers.getFirst("Content-Disposition")).startsWith("inline");
        assertSafeHeaders(headers);
        assertThat(dm.threads(b).getFirst().lastText()).isEqualTo("사진을 보냈어요");
    }

    private static void assertSafeHeaders(HttpHeaders headers) {
        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headers.getFirst("Content-Security-Policy")).isEqualTo("sandbox");
        assertThat(headers.getFirst("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
        assertThat(headers.getCacheControl()).isEqualTo("private, max-age=600");
    }

    @Test
    void 방해_금지면_받는_사람_것만_quiet_이고_멘션_허용이면_아니에요() {
        dnd(a, false);
        dnd(b, false);
        dm.send(a, b, "밤중에");
        assertThat(quietOf(b)).isTrue();
        assertThat(quietOf(a)).isFalse();
        assertThat(service.unread(b, team).count()).isEqualTo(1);

        dnd(b, true);
        clearInvocations(realtime);
        dm.send(a, b, "멘션은 허용");
        assertThat(quietOf(b)).isFalse();
        assertThat(quietOf(a)).isFalse();
    }

    private void dnd(long userId, boolean allowMention) {
        jdbc.update("update users set dnd_start = '23:00', dnd_end = '07:00', dnd_days = 127, dnd_allow_mention = ? "
                + "where id = ?", allowMention, userId);
    }

    private boolean quietOf(long userId) {
        return sent().stream().filter(s -> s.to() == userId).map(s -> (MessageEvent) s.payload())
                .findFirst().orElseThrow().quiet();
    }

    @Test
    void 실시간은_받는_사람마다_따로_만들고_READ_는_커졌을_때만_가요() {
        MessageView m = dm.sendFile(a, b, file("a.png", PNG));
        assertThat(sent()).extracting(Sent::destination).containsExactly("/queue/dm", "/queue/dm");
        assertThat(sent()).extracting(Sent::to).containsExactlyInAnyOrder(a, b);
        for (Sent s : sent()) {
            MessageEvent e = (MessageEvent) s.payload();
            assertThat(e.type()).isEqualTo("MESSAGE");
            assertThat(e.teamId()).isEqualTo(team);
            assertThat(e.peer().id()).isEqualTo(s.to() == a ? b : a);
            assertThat(signer.verify(token(e.message()))).isEqualTo(new DmFileSigner.Link(m.id(), s.to()));
        }

        clearInvocations(realtime);
        dm.read(b, a, Long.MAX_VALUE);
        assertThat(sent()).containsExactlyInAnyOrder(
                new Sent(b, "/queue/dm", new ReadEvent("READ", team, a, b, m.id())),
                new Sent(a, "/queue/dm", new ReadEvent("READ", team, b, b, m.id())));

        clearInvocations(realtime);
        dm.read(b, a, m.id());
        assertThat(sent()).isEmpty();

        // 이미 다 읽은 방을 숨기면 HIDDEN 만, 나에게만
        dm.hide(b, a);
        assertThat(sent()).containsExactly(new Sent(b, "/queue/dm", new HiddenEvent("HIDDEN", team, a)));

        // 안 읽은 것이 있는 방을 숨기면 READ 도
        long next = dm.send(a, b, "하나 더").id();
        clearInvocations(realtime);
        dm.hide(b, a);
        assertThat(sent()).containsExactlyInAnyOrder(
                new Sent(b, "/queue/dm", new ReadEvent("READ", team, a, b, next)),
                new Sent(a, "/queue/dm", new ReadEvent("READ", team, b, b, next)),
                new Sent(b, "/queue/dm", new HiddenEvent("HIDDEN", team, a)));
    }

    @Test
    void 숨기기와_보내기가_겹쳐도_목록에_없는데_숫자만_남지_않아요() throws Exception {
        dm.send(a, b, "시작");
        for (int i = 0; i < 30; i++) {
            together(() -> dm.hide(b, a), () -> dm.send(a, b, "겹침"));
            if (dm.threads(b).isEmpty()) {
                assertThat(service.unread(b, team).count()).isZero();
            } else {
                assertThat(service.unread(b, team).count()).isEqualTo(1);
            }
        }
    }

    @Test
    void 보관된_팀도_대화할_수_있고_people_은_그_팀원_조회로는_방이_안_생겨요() {
        long c = user("다온");
        In dm = new In(team(a, b, c));
        jdbc.update("update teams set archived_at = now() where id in "
                + "(select team_id from team_members where user_id = ?)", a);

        assertThat(dm.people(a)).containsExactly(new Peer(b, "나래"), new Peer(c, "다온"));
        assertThat(dm.conversation(a, c)).isEqualTo(new DmDtos.Conversation(new Peer(c, "다온"), "offline", true, 0, 0));
        assertThat(dm.messages(a, c, null, 50)).isEmpty();
        dm.read(a, c, 1L);
        dm.hide(a, c);
        assertThat(threadCount(a, c)).isZero();
        assertThat(sent()).isEmpty();
        dm.send(a, c, "보관된 팀에서도");
        assertThat(threadCount(a, c)).isEqualTo(1);
    }

    @Test
    void 같은_팀이_아니게_되면_목록의_status_가_null() {
        dm.send(a, b, "안녕");
        assertThat(dm.threads(a).getFirst().status()).isNotNull();
        leave(b);
        ThreadView t = dm.threads(a).getFirst();
        assertThat(t.status()).isNull();
        assertThat(t.canSend()).isFalse();
    }

    @Test
    void 대화_정보의_status_도_같은_팀일_때만() {
        dm.send(a, b, "안녕");
        assertThat(dm.conversation(a, b).status()).isEqualTo("offline");
        leave(b);
        assertThat(dm.conversation(a, b).status()).isNull();
        assertThat(dm.conversation(a, b).canSend()).isFalse();
    }

    @Test
    void NUL_문자는_빼고_strip_한_뒤_길이를_봐요() {
        assertThat(dm.send(a, b, "\0 안\0녕 \0").body()).isEqualTo("안녕");
        assertThat(dm.send(a, b, "가".repeat(2000) + "\0".repeat(5)).body()).hasSize(2000);
        fails(ErrorCode.INVALID_INPUT, () -> dm.send(a, b, " \0\0 "));
        fails(ErrorCode.INVALID_INPUT, () -> dm.send(a, b, "\0" + "가".repeat(2001)));
        assertThat(messageCount(a, b)).isEqualTo(2);
    }

    @Test
    void 사진은_내용으로_알아보고_10MB_를_넘으면_파일이에요() {
        assertThat(kind("a.svg", "<svg xmlns='http://www.w3.org/2000/svg'/>".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("FILE");
        assertThat(kind("a.webp", WEBP)).isEqualTo("IMAGE");
        assertThat(kind("a.gif", GIF)).isEqualTo("IMAGE");
        int tenMb = 10 * 1024 * 1024;
        assertThat(kind("딱.png", padded(PNG, tenMb))).isEqualTo("IMAGE");
        assertThat(kind("큰.png", padded(PNG, tenMb + 1))).isEqualTo("FILE");
    }

    private String kind(String name, byte[] content) {
        return dm.sendFile(a, b, file(name, content)).file().kind();
    }

    @Test
    void 빈_파일과_50MB_초과는_저장하기_전에_400() {
        fails(ErrorCode.INVALID_INPUT, () -> dm.sendFile(a, b, file("빈.txt", new byte[0])));
        MultipartFile huge = new MockMultipartFile("file", "큰.bin", null, new byte[] {1}) {
            @Override
            public long getSize() {
                return 50L * 1024 * 1024 + 1;
            }

            @Override
            public InputStream getInputStream() throws IOException {
                return new ByteArrayInputStream(new byte[] {1});
            }
        };
        fails(ErrorCode.INVALID_INPUT, () -> dm.sendFile(a, b, huge));
        assertThat(mockingDetails(storage).getInvocations()).noneMatch(i -> i.getMethod().getName().equals("save"));
        assertThat(threadCount(a, b)).isZero();
    }

    @Test
    void 파일_이름의_경로와_줄바꿈을_빼고_길면_확장자를_남겨요() {
        assertThat(name("../../etc/pass\r\nwd.txt")).isEqualTo("passwd.txt");
        assertThat(name("C:\\내 문서\\보고서.pdf")).isEqualTo("보고서.pdf");
        assertThat(name("..")).isEqualTo("파일");
        assertThat(name("폴더/")).isEqualTo("파일");
        assertThat(name("가".repeat(300) + ".pdf")).hasSize(255).endsWith("가.pdf");
        assertThat(name("😀".repeat(200) + ".pdf")).hasSizeLessThanOrEqualTo(255).endsWith("😀.pdf");
    }

    private String name(String original) {
        return dm.sendFile(a, b, file(original, new byte[] {1, 2, 3})).file().name();
    }

    @Test
    void DB_저장이_실패하면_저장한_파일도_지워요() {
        AtomicReference<String> key = capturedKey(() -> { });
        doThrow(new IllegalStateException("저장 실패")).when(realtime).toUser(anyLong(), anyString(), any());

        assertThatThrownBy(() -> dm.sendFile(a, b, file("a.png", PNG))).hasMessage("저장 실패");

        assertThat(threadCount(a, b)).isZero();
        verify(storage).deleteQuietly(key.get());
    }

    @Test
    void 올리는_동안_같은_팀이_없어지면_보내지_않고_파일을_지워요() {
        dm.send(a, b, "전에 나눈 말");
        AtomicReference<String> key = capturedKey(() -> leave(b));

        fails(ErrorCode.DM_NOT_TEAMMATE, () -> dm.sendFile(a, b, file("a.png", PNG)));

        assertThat(messageCount(a, b)).isEqualTo(1);
        verify(storage).deleteQuietly(key.get());
    }

    /** 저장소에 쓴 위치를 기억하고, 쓰자마자 after 를 실행해요 */
    private AtomicReference<String> capturedKey(Runnable after) {
        AtomicReference<String> key = new AtomicReference<>();
        doAnswer(call -> {
            StorageService.StoredObject stored = (StorageService.StoredObject) call.callRealMethod();
            key.set(stored.key());
            after.run();
            return stored;
        }).when(storage).save(any());
        return key;
    }

    @Test
    void before_와_size_는_정해진_범위로() {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            ids.add(dm.send(a, b, "a" + i).id());
        }
        for (int i = 0; i < 45; i++) {
            ids.add(dm.send(b, a, "b" + i).id());
        }
        assertThat(page(null, 50)).containsExactlyElementsOf(ids.subList(55, 105));
        assertThat(page(null, 1000)).containsExactlyElementsOf(ids.subList(5, 105));
        assertThat(page(null, 0)).containsExactly(ids.getLast());
        assertThat(page(null, -3)).containsExactly(ids.getLast());
        assertThat(page(ids.get(3), 50)).containsExactlyElementsOf(ids.subList(0, 3));
        assertThat(page(ids.get(3), 2)).containsExactly(ids.get(1), ids.get(2));
        assertThat(page(ids.getFirst(), 50)).isEmpty();
    }

    private List<Long> page(Long before, int size) {
        return dm.messages(a, b, before, size).stream().map(MessageView::id).toList();
    }

    @Test
    void 한_사람이_1분에_60개까지() {
        for (int i = 0; i < 60; i++) {
            dm.send(a, b, "빨리" + i);
        }
        fails(ErrorCode.DM_TOO_MANY, () -> dm.send(a, b, "61번째"));
        fails(ErrorCode.DM_TOO_MANY, () -> dm.sendFile(a, b, file("a.png", PNG)));
        assertThat(ErrorCode.DM_TOO_MANY.status().value()).isEqualTo(429);
        assertThat(messageCount(a, b)).isEqualTo(60);
        dm.send(b, a, "상대는 보낼 수 있어요");
    }

    @Test
    void 같은_두_사람이라도_프로젝트가_다르면_대화가_따로예요() {
        long other = team(a, b);
        In there = new In(other);
        dm.send(a, b, "여기 이야기");
        there.send(a, b, "저기 이야기");
        there.send(a, b, "저기 하나 더");

        assertThat(dm.messages(b, a, null, 50)).extracting(MessageView::body).containsExactly("여기 이야기");
        assertThat(there.messages(b, a, null, 50)).extracting(MessageView::body)
                .containsExactly("저기 이야기", "저기 하나 더");
        assertThat(dm.threads(b)).singleElement().satisfies(t -> assertThat(t.lastText()).isEqualTo("여기 이야기"));
        assertThat(threadCount(a, b)).isEqualTo(2);

        // 안 읽은 수: 이 프로젝트 것과 다른 프로젝트 것을 나눠서
        assertThat(service.unread(b, team))
                .isEqualTo(new DmDtos.Unread(true, 1, List.of(new DmRepository.TeamUnread(other, 2))));
        assertThat(service.unread(b, other))
                .isEqualTo(new DmDtos.Unread(true, 2, List.of(new DmRepository.TeamUnread(team, 1))));
        // 여기서 읽어도 저기 것은 그대로
        dm.read(b, a, Long.MAX_VALUE);
        assertThat(service.unread(b, other).count()).isEqualTo(2);
    }

    @Test
    void 사람_목록은_그_프로젝트_팀원만이고_내가_팀원이_아닌_프로젝트는_403() {
        long c = user("다온");
        long cTeam = team(a, c);
        assertThat(dm.people(a)).containsExactly(new Peer(b, "나래"));
        assertThat(new In(cTeam).people(a)).containsExactly(new Peer(c, "다온"));
        // c 는 team 의 팀원이 아니에요: 이 프로젝트에서는 대화할 수 없어요
        fails(ErrorCode.USER_NOT_FOUND, () -> dm.send(a, c, "여기선 안 돼요"));
        fails(ErrorCode.NOT_TEAM_MEMBER, () -> dm.people(c));
        fails(ErrorCode.NOT_TEAM_MEMBER, () -> dm.send(c, a, "남의 프로젝트"));
    }
}

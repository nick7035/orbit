package com.orbit.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.chat.dto.ChatDtos;
import com.orbit.chat.dto.ChatDtos.SharedFile;
import com.orbit.chat.dto.ChatDtos.SharedLink;
import com.orbit.common.ApiException;

/** 채팅방 모아보기 (파일·링크). ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class ChatSharedDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired ChatService chat;
    @Autowired TransactionTemplate tx;

    private long team;
    private long me;
    private long other;
    private long room;

    @BeforeEach
    void setUp() {
        team = jdbc.queryForObject("insert into teams (name, template) values ('팀', 'DEV') returning id", Long.class);
        me = user("LEADER");
        other = user("MEMBER");
        room = chat.ensureDefaultRoom(team).getId();
    }

    private long user(String role) {
        long id = jdbc.queryForObject("insert into users (email, name) values (?, '나') returning id", Long.class,
                UUID.randomUUID() + "@x.com");
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, ?)", team, id, role);
        return id;
    }

    private long file(String name) {
        return jdbc.queryForObject("insert into files (team_id, name, uploaded_by) values (?, ?, ?) returning id",
                Long.class, team, name, me);
    }

    private List<Long> fileIds() {
        return chat.shared(room, me).files().stream().map(f -> f.file().id()).toList();
    }

    @Test
    void 파일은_최신순으로_한_번씩만_나오고_지운_것은_빠져요() {
        long a = file("a.png"), b = file("b.pdf"), trashed = file("c.pdf"), removed = file("d.pdf");
        chat.shareFile(room, me, a, false);
        chat.shareFile(room, me, b, false);
        chat.shareFile(room, me, trashed, false);
        long gone = chat.shareFile(room, me, removed, false).id();
        long again = chat.shareFile(room, other, a, true).id();
        jdbc.update("update files set deleted_at = now() where id = ?", trashed);
        chat.delete(gone, me);

        assertThat(fileIds()).containsExactly(a, b);
        SharedFile first = chat.shared(room, me).files().getFirst();
        assertThat(first.messageId()).isEqualTo(again);
        assertThat(first.sender().id()).isEqualTo(other);
    }

    @Test
    void 링크는_글마다_모두_나오고_순서로_주소를_찾아요() {
        long m = chat.send(room, me, "https://a.com 이랑 http://localhost:5173/ 봐요", List.of()).id();
        long gone = chat.send(room, me, "https://deleted.com", List.of()).id();
        chat.send(room, me, "링크 없음", List.of());
        chat.delete(gone, me);

        assertThat(chat.shared(room, me).links()).extracting(SharedLink::url)
                .containsExactly("https://a.com", "http://localhost:5173/");
        assertThat(chat.linkUrl(m, 1, other)).isEqualTo("http://localhost:5173/");
        assertThatThrownBy(() -> chat.linkUrl(m, 2, me)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> chat.linkUrl(gone, 0, me)).isInstanceOf(ApiException.class);
    }

    @Test
    void 참여하지_않는_방의_것은_볼_수_없어요() {
        long secret = chat.createRoom(team, me, "비밀", true, List.of()).id();
        long m = chat.send(secret, me, "https://secret.com", List.of()).id();
        chat.send(room, me, "https://open.com", List.of());

        assertThat(chat.teamLinks(team, me)).extracting(SharedLink::url).containsExactly("https://open.com", "https://secret.com");
        assertThat(chat.teamLinks(team, other)).extracting(SharedLink::url).containsExactly("https://open.com");
        assertThatThrownBy(() -> chat.shared(secret, other)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> chat.linkUrl(m, 0, other)).isInstanceOf(ApiException.class);
        long outsider = jdbc.queryForObject("insert into users (email, name) values (?, '남') returning id", Long.class,
                UUID.randomUUID() + "@x.com");
        assertThatThrownBy(() -> chat.teamLinks(team, outsider)).isInstanceOf(ApiException.class);
    }

    // ── 두 번 보내기 · 고치기 · 멤버 (검수에서 나온 것) ──

    private long messages(long roomId) {
        return jdbc.queryForObject("select count(*) from chat_messages where room_id = ?", Long.class, roomId);
    }

    @Test
    void 같은_열쇠로_다시_보내면_한_번만_남아요() {
        long first = chat.send(room, me, "안녕", List.of(), null, "k-1").id();
        assertThat(chat.send(room, me, "안녕", List.of(), null, "k-1").id()).isEqualTo(first);
        assertThat(messages(room)).isEqualTo(1);

        // 열쇠가 다르거나 없으면 따로, 다른 사람의 같은 열쇠도 따로예요
        chat.send(room, me, "안녕", List.of(), null, "k-2");
        chat.send(room, me, "안녕", List.of());
        chat.send(room, other, "안녕", List.of(), null, "k-1");
        assertThat(messages(room)).isEqualTo(4);
    }

    @Test
    void 지운_메시지는_고쳐도_되살아나지_않아요() {
        long id = chat.send(room, me, "처음", List.of()).id();
        chat.delete(id, me);

        assertThatThrownBy(() -> chat.edit(id, me, "되살리기")).isInstanceOf(ApiException.class);
        assertThat(jdbc.queryForObject("select deleted_at is not null from chat_messages where id = ?", Boolean.class, id)).isTrue();
    }

    @Test
    void 고치면서_이름을_지우면_부른_것도_없어져요() {
        jdbc.update("update users set name = '하늘' where id = ?", other);
        long id = chat.send(room, me, "@하늘 봐 주세요", List.of(other)).id();
        assertThat(chat.edit(id, me, "@하늘 이거 봐 주세요").mentions()).hasSize(1);
        assertThat(chat.edit(id, me, "다들 봐 주세요").mentions()).isEmpty();
    }

    @Test
    void 멤버는_넣고_뺀_사람만_바꿔요() {
        long third = user("MEMBER"), fourth = user("MEMBER");
        long secret = chat.createRoom(team, me, "비밀", true, List.of(other, third)).id();
        // 다른 사람이 third 를 뺀 뒤, 옛 목록을 보던 내가 fourth 만 넣어요
        chat.updateRoomMembers(secret, me, new ChatDtos.UpdateRoomMembersRequest(null, List.of(), List.of(third)));
        List<Long> after = chat.updateRoomMembers(secret, me, new ChatDtos.UpdateRoomMembersRequest(null, List.of(fourth), List.of()))
                .stream().map(u -> u.id()).toList();
        assertThat(after).containsExactlyInAnyOrder(me, other, fourth);
    }

    @Test
    void 팀에서_나가는_중인_사람은_비공개방에_남지_않아요() throws Exception {
        long secret = chat.createRoom(team, me, "비밀", true, List.of()).id();
        CountDownLatch leaving = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            var leave = pool.submit(() -> tx.executeWithoutResult(s -> {
                jdbc.update("delete from team_members where team_id = ? and user_id = ?", team, other);
                leaving.countDown();
                await(commit);
            }));
            assertThat(leaving.await(20, TimeUnit.SECONDS)).isTrue();
            // 아직 저장 전이라 팀원으로 보여서 검사는 통과해요
            var invite = pool.submit(() -> chat.updateRoomMembers(secret, me,
                    new ChatDtos.UpdateRoomMembersRequest(null, List.of(other), List.of())));
            Thread.sleep(500);
            assertThat(invite.isDone()).isFalse();
            commit.countDown();
            leave.get(20, TimeUnit.SECONDS);
            invite.get(20, TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("select count(*) from chat_room_members where room_id = ? and user_id = ?",
                Long.class, secret, other)).isZero();
    }

    @Test
    void 같은_방의_글은_번호_순서대로_저장돼요() throws Exception {
        CountDownLatch sent = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> tx.execute(s -> {
                long id = chat.send(room, me, "먼저", List.of()).id();
                sent.countDown();
                await(commit);
                return id;
            }));
            assertThat(sent.await(20, TimeUnit.SECONDS)).isTrue();
            var second = pool.submit(() -> chat.send(room, other, "나중", List.of()).id());
            Thread.sleep(500);
            // 앞 글이 저장되기 전에 뒤 글이 먼저 보이면, 뒤 글까지 읽은 사람은 앞 글을 놓쳐요
            assertThat(second.isDone()).isFalse();
            commit.countDown();
            assertThat(second.get(20, TimeUnit.SECONDS)).isGreaterThan(first.get(20, TimeUnit.SECONDS));
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}

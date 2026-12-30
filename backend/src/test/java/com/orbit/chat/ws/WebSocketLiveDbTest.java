package com.orbit.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.orbit.chat.ChatService;
import com.orbit.chat.dto.ChatDtos.RoomRead;
import com.orbit.common.ApiException;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.realtime.LiveSessions;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/** 진짜 웹소켓으로: 연결 추적, 회의 화면 신호, 끝난 로그인 끊기, 지운 방의 방송 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.ai.stt.worker=false", "orbit.ai.minutes.worker=false", "orbit.meeting.presence.worker=false",
        "orbit.github.client-id=test-id", "orbit.github.client-secret=test-secret",
        "app.jwt.secret=" + WebSocketLiveDbTest.SECRET
})
class WebSocketLiveDbTest {

    static final String SECRET = "websocket-test-secret-0123456789-abcdef";

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired LiveSessions live;
    @Autowired StompAuthInterceptor auth;
    @Autowired SessionExpiry expiry;
    @Autowired ChatService chat;
    @Autowired PlatformTransactionManager transactions;

    private final List<StompSession> sessions = new ArrayList<>();

    @AfterEach
    void 끊기() {
        sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
        sessions.clear();
    }

    private long user() {
        return jdbc.queryForObject("insert into users (email, password_hash, name) values (?, 'x', '소켓') returning id",
                Long.class, "ws-" + System.nanoTime() + "@test.local");
    }

    private long team(long leader, long... members) {
        long team = jdbc.queryForObject("insert into teams (name, template) values ('소켓팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, leader);
        for (long member : members) {
            jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", team, member);
        }
        return team;
    }

    private StompSession connect(String token) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new SimpleMessageConverter());
        StompHeaders headers = new StompHeaders();
        headers.add("Authorization", "Bearer " + token);
        StompSession session = client.connectAsync("ws://localhost:" + port + "/api/ws",
                (WebSocketHttpHeaders) null, headers, new StompSessionHandlerAdapter() {
                }).get(10, TimeUnit.SECONDS);
        sessions.add(session);
        return session;
    }

    private StompSession connect(long userId) throws Exception {
        return connect(tokens.issue(userId).value());
    }

    private String serverSessionId(long userId) {
        return auth.connected().entrySet().stream().filter(e -> e.getValue().userId() == userId)
                .map(java.util.Map.Entry::getKey).findFirst().orElse(null);
    }

    private static void await(BooleanSupplier done) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (!done.getAsBoolean()) {
            assertThat(System.currentTimeMillis()).as("10초 안에 되지 않았어요").isLessThan(deadline);
            Thread.sleep(50);
        }
    }

    private static BlockingQueue<String> subscribe(StompSession session, String destination) {
        BlockingQueue<String> received = new LinkedBlockingQueue<>();
        session.subscribe(destination, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add(new String((byte[]) payload, StandardCharsets.UTF_8));
            }
        });
        return received;
    }

    @Test
    void 서버가_기억하는_연결_id_가_웹소켓_연결과_같고_끊으면_지워져요() throws Exception {
        long user = user();
        StompSession session = connect(user);
        await(() -> serverSessionId(user) != null);
        String id = serverSessionId(user);
        assertThat(live.isOpen(id)).isTrue();

        session.disconnect();

        await(() -> !live.isOpen(id) && serverSessionId(user) == null);
    }

    @Test
    void 회의_화면_신호가_DB_에_남아요() throws Exception {
        long user = user();
        long meeting = jdbc.queryForObject("insert into meetings (team_id, title, started_at) "
                + "values (?, '소켓 회의', now()) returning id", Long.class, team(user));
        jdbc.update("insert into meeting_participants (meeting_id, user_id) values (?, ?)", meeting, user);

        connect(user).send("/app/meetings/" + meeting + "/here", "{\"here\":true}".getBytes(StandardCharsets.UTF_8));

        await(() -> jdbc.queryForObject("select last_seen_at is not null from meeting_participants where meeting_id = ?",
                Boolean.class, meeting));
    }

    @Test
    void 출입증이_끝난_연결은_끊겨요() throws Exception {
        long user = user();
        long other = user();
        String shortToken = Jwts.builder().subject(Long.toString(user)).claim("ver", 0)
                .expiration(Date.from(Instant.now().plusSeconds(4)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
        StompSession expiring = connect(shortToken);
        StompSession stays = connect(other);
        await(() -> serverSessionId(user) != null);
        expiry.sweep();
        assertThat(expiring.isConnected()).isTrue();

        Thread.sleep(4_500);
        expiry.sweep();

        await(() -> !expiring.isConnected());
        assertThat(stays.isConnected()).isTrue();
    }

    @Test
    void 비밀번호를_바꾸기_전의_연결은_끊겨요() throws Exception {
        long user = user();
        StompSession session = connect(user);
        await(() -> serverSessionId(user) != null);

        int version = new TransactionTemplate(transactions)
                .execute(s -> tokens.bumpVersion(user).orElseThrow());
        tokens.notifyRevoked(user, version);
        expiry.sweep();

        await(() -> !session.isConnected());
    }

    @Test
    void 읽은_위치는_앞으로_갈_때만_방에_알리고_방에_있는_사람만_보여요() throws Exception {
        long leader = user(), member = user(), outsider = user();
        long team = team(leader, member, outsider);
        chat.ensureDefaultRoom(team);
        long room = chat.createRoom(team, leader, "비밀", true, List.of(member)).id();
        long first = chat.send(room, leader, "하나", List.of()).id();
        long second = chat.send(room, leader, "둘", List.of()).id();
        BlockingQueue<String> forLeader = subscribe(connect(leader), "/topic/rooms/" + room);
        Thread.sleep(1_000); // 구독이 등록될 때까지

        chat.markRead(room, member, second);
        assertThat(forLeader.poll(10, TimeUnit.SECONDS)).contains("ROOM_READ").contains("\"userId\":" + member)
                .contains("\"messageId\":" + second);
        chat.markRead(room, member, second);
        chat.markRead(room, member, first);
        assertThat(forLeader.poll(1, TimeUnit.SECONDS)).isNull();

        assertThat(chat.reads(room, leader)).contains(new RoomRead(member, second));
        assertThatThrownBy(() -> chat.reads(room, outsider)).isInstanceOf(ApiException.class);
        chat.leaveRoom(room, member);
        assertThat(chat.reads(room, leader)).noneMatch(r -> r.userId() == member);
    }

    @Test
    void 방을_지우면_참여자는_받고_비참여자는_못_받아요() throws Exception {
        long leader = user(), member = user(), outsider = user();
        long team = team(leader, member, outsider);
        chat.ensureDefaultRoom(team);
        long room = chat.createRoom(team, leader, "비밀", true, List.of(member, outsider)).id();
        BlockingQueue<String> forMember = subscribe(connect(member), "/topic/rooms/" + room);
        BlockingQueue<String> forOutsider = subscribe(connect(outsider), "/topic/rooms/" + room);
        Thread.sleep(1_000); // 구독이 등록될 때까지
        jdbc.update("delete from chat_room_members where room_id = ? and user_id = ?", room, outsider);

        chat.deleteRoom(room, leader);

        assertThat(forMember.poll(10, TimeUnit.SECONDS)).contains("ROOM_DELETED");
        assertThat(forOutsider.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    void 팀_전체_방을_지우면_팀원이_받아요() throws Exception {
        long leader = user(), member = user();
        long team = team(leader, member);
        chat.ensureDefaultRoom(team);
        long room = chat.createRoom(team, leader, "모두", false, List.of()).id();
        BlockingQueue<String> forMember = subscribe(connect(member), "/topic/rooms/" + room);
        Thread.sleep(1_000);

        chat.deleteRoom(room, leader);

        assertThat(forMember.poll(10, TimeUnit.SECONDS)).contains("ROOM_DELETED");
    }

    @Test
    void 만든_사람이_나가면_남은_멤버가_방을_지울_수_있어요() {
        long maker = user(), member = user();
        long team = team(maker, member);
        chat.ensureDefaultRoom(team);
        long room = chat.createRoom(team, maker, "초대한 방", true, List.of(member)).id();
        assertThat(chat.rooms(team, member)).filteredOn(r -> r.id() == room).singleElement()
                .satisfies(r -> assertThat(r.canDelete()).isFalse());

        chat.leaveRoom(room, maker);

        assertThat(chat.rooms(team, member)).filteredOn(r -> r.id() == room).singleElement()
                .satisfies(r -> assertThat(r.canDelete()).isTrue());
        chat.deleteRoom(room, member);
        assertThat(chat.rooms(team, member)).noneMatch(r -> r.id() == room);
    }

    @Test
    void 빈_방_목록에는_참여자가_모두_나간_지정_멤버_방만_나와요() {
        long leader = user(), member = user();
        long team = team(leader, member);
        chat.ensureDefaultRoom(team);
        long empty = chat.createRoom(team, member, "모두 나간 방", true, List.of()).id();
        chat.createRoom(team, leader, "참여 중인 방", true, List.of());
        chat.createRoom(team, leader, "모두의 방", false, List.of());
        jdbc.update("delete from team_members where team_id = ? and user_id = ?", team, member); // 팀에서 빠지면 0명

        assertThat(chat.abandonedRooms(team, leader)).extracting(r -> r.id()).containsExactly(empty);

        chat.deleteRoom(empty, leader);
        assertThat(chat.abandonedRooms(team, leader)).isEmpty();
    }
}

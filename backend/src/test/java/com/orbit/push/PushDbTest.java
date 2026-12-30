package com.orbit.push;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.orbit.push.PushSenderTest.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.notification.*;
import com.orbit.dm.DmService;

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
class PushDbTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired PushSubscriptionRepository repo;
    @Autowired TransactionTemplate tx;
    @Autowired NotificationService notifications;
    @Autowired DmService dm;
    @Autowired com.orbit.invite.JoinRequestService joins;
    @Autowired com.orbit.notice.NoticeService notices;
    @Autowired com.orbit.meeting.MeetingService meetings;
    @Autowired PushService original;
    PushSender sender;
    PushService push;
    PushController api;
    long a, b, team;
    String login;
    Clock clock;

    long user(String name) {
        return jdbc.queryForObject("insert into users(email,password_hash,name) values (?, 'x', ?) returning id",
                Long.class, UUID.randomUUID() + "@test.local", name);
    }

    String login(long id) {
        return "Bearer " + tokens.issue(id).value();
    }

    long save(String token, int number) {
        return tx.execute(status -> api.save(token, new PushController.Subscription(
                "https://fcm.googleapis.com/" + team + "/" + number, UA, AUTH, UA)).data().id());
    }

    int count() {
        return jdbc.queryForObject("select count(*) from push_subscriptions where user_id = ?", Integer.class, b);
    }

    @BeforeEach
    void setup() {
        a = user("하늘");
        b = user("가람");
        team = jdbc.queryForObject("insert into teams(name, template) values ('작품','DEV') returning id", Long.class);
        jdbc.update("insert into team_members(team_id,user_id,role) values (?,?,'LEADER'),(?,?,'MEMBER')", team,a,team,b);
        sender = mock(PushSender.class);
        when(sender.key()).thenReturn(UA);
        when(sender.send(any(),any(),any(),anyBoolean(),anyBoolean())).thenReturn(new PushSender.Reply(201,0));
        api = new PushController(tokens, repo, sender);
        login = login(b);
        save(login, 1);
        clock = mock(Clock.class);
        push = new PushService(repo, sender, clock);
        ReflectionTestUtils.setField(notifications, "push", push);
        ReflectionTestUtils.setField(dm, "push", push);
    }

    @AfterEach
    void restore() {
        ReflectionTestUtils.setField(notifications, "push", original);
        ReflectionTestUtils.setField(dm, "push", original);
        push.stop();
        jdbc.update("delete from contracts where workspace_team_id=? and client_id=?",team,b);
        jdbc.update("delete from push_subscriptions where user_id in (?,?)", a,b);
    }

    @Test
    void ownershipAndLimit() {
        long id = save(login,1);
        for (int i=2; i<=10; i++) save(login,i);
        assertThat(save(login,1)).isEqualTo(id);
        assertThat(count()).isEqualTo(10);
        save(login,11);
        assertThat(count()).isEqualTo(10);
        assertThat(jdbc.queryForObject("select count(*) from push_subscriptions where user_id=? and endpoint like '%/2'",
                Integer.class,b)).isZero();
        String other = login(a);
        tx.executeWithoutResult(s -> api.delete(other,id));
        assertThat(count()).isEqualTo(10);
        assertThat(save(other,1)).isEqualTo(id);
        assertThat(count()).isEqualTo(9);
        assertThatThrownBy(() -> api.key(null)).isInstanceOf(BusinessException.class);
    }

    Notice notice() {
        return Notice.of(NotificationType.TASK, team, "비밀").body("비밀").from(a);
    }

    void tick(long seconds) {
        var worker = (ScheduledExecutorService) ReflectionTestUtils.getField(push, "worker");
        CompletableFuture.runAsync(() -> {
            when(clock.millis()).thenReturn(seconds*1000);
            push.tick();
        }, worker).orTimeout(5,TimeUnit.SECONDS).join();
    }

    void none() {
        tick(10);
        verify(sender, after(300).never()).send(any(),any(),any(),anyBoolean(),anyBoolean());
    }

    @Test
    void rollbackSelfDisabledReadAndDm() {
        tx.executeWithoutResult(s -> {
            notifications.send(notice(), b);
            s.setRollbackOnly();
        });
        assertThat(notifications.send(notice(), a)).isEmpty();
        long id = notifications.send(notice(), b).getFirst().id();
        notifications.markRead(b,id);
        jdbc.update("insert into notification_settings(user_id,type,site) values (?,'TASK',false) on conflict (user_id,type) do update set site=false", b);
        assertThat(notifications.send(notice(),b)).isEmpty();
        dm.send(a,team,b,"비밀",null);
        jdbc.update("update dm_members set last_read_id=999999999 where user_id=?",b);
        none();
    }

    @Test
    void versionExpiryAndServerKey() {
        notifications.send(notice(), b);
        jdbc.update("update users set token_version=token_version+1 where id=?",b);
        assertThatThrownBy(() -> save(login,2)).isInstanceOf(BusinessException.class);
        save(login(b),3);
        save(login(b),4);
        jdbc.update("update push_subscriptions set expires_at=now() where user_id=? and endpoint like '%/3'",b);
        jdbc.update("update push_subscriptions set server_key='other' where user_id=? and endpoint like '%/4'",b);
        none();
    }

    @Test
    void chatAndMembership() {
        for (int i=0;i<4;i++) {
            long room = jdbc.queryForObject("insert into chat_rooms(team_id,type,name,is_private) values (?,'TEAM','방',?) returning id",Long.class,team,i==2);
            long msg = jdbc.queryForObject("insert into chat_messages(room_id,sender_id,content) values (?,?,'비밀') returning id",Long.class,room,a);
            notifications.send(Notice.of(NotificationType.MENTION,team,"비밀").chat(room,"방",msg).from(a),b);
            if (i==0) jdbc.update("insert into chat_read_status(room_id,user_id,last_read_message_id) values (?,?,?)",room,b,msg);
            if (i==1) jdbc.update("update chat_messages set deleted_at=now() where id=?",msg);
            if (i==3) jdbc.update("delete from chat_rooms where id=?",room);
        }
        none();
        notifications.send(notice(), b);
        jdbc.update("delete from team_members where team_id=? and user_id=?",team,b);
        tick(20);
        verify(sender, after(300).never()).send(any(),any(),any(),anyBoolean(),anyBoolean());
    }

    @Test
    void deletedTeamAndDeletedNotification() {
        long id = notifications.send(notice(),b).getFirst().id();
        jdbc.update("delete from notifications where id=?",id);
        none();
        notifications.send(notice(),b);
        jdbc.update("delete from teams where id=?",team);
        tick(20);
        verify(sender, after(300).never()).send(any(),any(),any(),anyBoolean(),anyBoolean());
    }

    @Test
    void recipientOnlyOnDm() {
        dm.send(a,team,b,"비밀",null);
        notifications.send(notice(),b);
        tick(20);
        var bodies = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(sender, timeout(3000).times(2)).send(any(),bodies.capture(),any(),anyBoolean(),anyBoolean());
        var texts = bodies.getAllValues().stream()
                .map(raw -> new String(raw,java.nio.charset.StandardCharsets.UTF_8)).toList();
        assertThat(texts).filteredOn(t -> t.contains("\"dm\":" + a)).singleElement().asString().contains("\"u\":" + b);
        assertThat(texts).filteredOn(t -> t.contains("\"dm\":null")).singleElement().asString().contains("\"u\":null");
    }

    @Test
    void oneUnreadInBatch() {
        Notice upload = Notice.of(NotificationType.FILE,team,"비밀").from(a).push("파일을 올렸어요");
        long first = notifications.send(upload,b).getFirst().id();
        long second = notifications.send(upload,b).getFirst().id();
        notifications.markRead(b,first);
        tick(10);
        var body = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(sender, timeout(3000)).send(any(),body.capture(),eq("file-"+team),eq(false),eq(false));
        assertThat(new String(body.getValue(),java.nio.charset.StandardCharsets.UTF_8))
                .contains("\"n\":" + second).doesNotContain("비밀");
    }

    @Test
    void rejectsOldPublicKey() throws Exception {
        var sub = new PushController.Subscription("https://fcm.googleapis.com/test",UA,AUTH,keys()[0]);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> api.save(login,sub)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode().name()).isEqualTo("INVALID_INPUT"));
        assertThat(count()).isOne();
    }

    @Test
    void joinAndRejectNonMember() {
        save(login(a),2);
        jdbc.update("delete from team_members where team_id=? and user_id=?",team,b);
        String slug = "push-" + team;
        jdbc.update("update teams set slug=? where id=?",slug,team);
        var request = joins.submit(slug,b);
        joins.reject(team,request.requestId(),a);
        tick(10);
        var bodies = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(sender,timeout(3000).times(2)).send(any(),bodies.capture(),any(),eq(false),eq(false));
        var messages = bodies.getAllValues().stream().map(raw -> new String(raw,java.nio.charset.StandardCharsets.UTF_8)).toList();
        assertThat(messages).anySatisfy(body -> assertThat(body).contains("가람","작품 · 가입을 신청했어요"));
        assertThat(messages).anySatisfy(body -> assertThat(body).contains("Orbit","작품 · 가입 신청이 거절됐어요")
                .doesNotContain("하늘","가람"));
    }

    @Test
    void noticeAndMeetingDoNotExposeText() {
        notices.create(team,a,new com.orbit.notice.NoticeDtos.NoticeRequest("비밀 제목","비밀 내용",true,false,null,null));
        meetings.create(team,a,"비밀 회의",OffsetDateTime.now().plusDays(1));
        tick(10);
        var bodies = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(sender,timeout(3000).times(2)).send(any(),bodies.capture(),any(),anyBoolean(),anyBoolean());
        var messages = bodies.getAllValues().stream().map(raw -> new String(raw,java.nio.charset.StandardCharsets.UTF_8)).toList();
        assertThat(messages).allSatisfy(body -> assertThat(body).contains("하늘").doesNotContain("비밀"));
        assertThat(messages).anyMatch(body -> body.contains("작품 · 공지를 올렸어요"))
                .anyMatch(body -> body.contains("작품 · 회의가 예약됐어요"));
    }

    @Test
    void notificationQuietAcrossMidnight() {
        Object service = org.springframework.test.util.AopTestUtils.getTargetObject(notifications);
        Object before = ReflectionTestUtils.getField(service,"clock");
        try {
            jdbc.update("update users set dnd_start='22:00',dnd_end='08:00',dnd_days=2,dnd_allow_mention=false where id=?",b);
            Notice mention = Notice.of(NotificationType.MENTION,team,"비밀").from(a);
            // 화요일 밤부터 수요일 새벽까지 화요일 설정을 따라요.
            for (String time : List.of("2026-12-08T14:30:00Z","2026-12-08T18:30:00Z")) {
                ReflectionTestUtils.setField(service,"clock",Clock.fixed(Instant.parse(time),ZoneId.of("Asia/Seoul")));
                assertThat(notifications.send(notice(),b).getFirst().silent()).isTrue();
                assertThat(notifications.send(mention,b).getFirst().silent()).isTrue();
            }
            none();
            jdbc.update("update users set dnd_allow_mention=true where id=?",b);
            assertThat(notifications.send(notice(),b).getFirst().silent()).isTrue();
            long id = notifications.send(mention,b).getFirst().id();
            tick(20);
            verify(sender,timeout(3000)).send(any(),any(),eq("n-"+id),eq(true),eq(false));
            verify(sender,after(300).times(1)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        } finally {
            ReflectionTestUtils.setField(service,"clock",before);
        }
    }

    @Test
    void onlyDmAndMentionGoAfterThreeSeconds() {
        dm.send(a,team,b,"비밀",null);
        long mention = notifications.send(Notice.of(NotificationType.MENTION,team,"비밀").from(a),b).getFirst().id();
        long task = notifications.send(notice(),b).getFirst().id();
        long meeting = notifications.send(Notice.of(NotificationType.MEETING,team,"비밀").from(a),b).getFirst().id();

        tick(2);
        verify(sender, after(300).never()).send(any(),any(),any(),anyBoolean(),anyBoolean());
        tick(3);
        verify(sender, timeout(3000)).send(any(),any(),startsWith("dm-"),eq(true),eq(false));
        verify(sender, timeout(3000)).send(any(),any(),eq("n-"+mention),eq(true),eq(false));
        verify(sender, after(300).times(2)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        tick(9);
        verify(sender, after(300).times(2)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        tick(10);
        verify(sender, timeout(3000)).send(any(),any(),eq("n-"+task),eq(false),eq(false));
        verify(sender, timeout(3000)).send(any(),any(),eq("n-"+meeting),eq(true),eq(true));
    }

    @Test
    void skipsDmAndMentionReadBeforeThreeSeconds() {
        dm.send(a,team,b,"비밀",null);
        long mention = notifications.send(Notice.of(NotificationType.MENTION,team,"비밀").from(a),b).getFirst().id();
        tick(2);
        jdbc.update("update dm_members set last_read_id=999999999 where user_id=?",b);
        notifications.markRead(b,mention);
        tick(3);
        none();
    }

    @Test
    void twoDmsGoOnceThreeSecondsAfterFirst() {
        dm.send(a,team,b,"첫째",null);
        tick(2);
        dm.send(a,team,b,"둘째",null);
        tick(3);
        verify(sender, timeout(3000)).send(any(),any(),startsWith("dm-"),eq(true),eq(false));
        tick(12);
        verify(sender, after(300).times(1)).send(any(),any(),any(),anyBoolean(),anyBoolean());
    }

    @Test
    void delayedAndRetriedOnce() throws Exception {
        when(sender.send(any(),any(),any(),anyBoolean(),anyBoolean())).thenReturn(new PushSender.Reply(429,5));
        notifications.send(notice(), b);
        tick(9);
        verify(sender, after(300).never()).send(any(),any(),any(),anyBoolean(),anyBoolean());
        tick(10);
        verify(sender, timeout(3000)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        save(login,1);
        tick(14);
        verify(sender,after(300).times(1)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        for (int i=0; i<50 && mockingDetails(sender).getInvocations().stream()
                .filter(v -> v.getMethod().getName().equals("send")).count()<2; i++) {
            Thread.sleep(20);
            tick(15+i);
        }
        tick(100);
        verify(sender, after(300).times(2)).send(any(),any(),any(),anyBoolean(),anyBoolean());
    }

    @Test
    void allTypesAndLeftSender() {
        for (var type : NotificationType.values()) {
            notifications.send(Notice.of(type,team,"비밀").body("비밀").from(a),b);
        }
        jdbc.update("delete from team_members where team_id=? and user_id=?",team,a);
        tick(10);
        var bodies = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(sender, timeout(3000).times(NotificationType.values().length)).send(any(),bodies.capture(),any(),anyBoolean(),anyBoolean());
        for (byte[] body : bodies.getAllValues()) {
            assertThat(new String(body,java.nio.charset.StandardCharsets.UTF_8)).contains("Orbit").doesNotContain("비밀","하늘");
        }
    }

    @Autowired com.orbit.user.leave.AccountLeaveService leave;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;

    @Test
    void leaveWhileSaving() throws Exception {
        jdbc.update("update users set password_hash=? where id=?",encoder.encode("test-password"),b);
        var request = new com.orbit.user.leave.AccountLeaveDtos.Request(
                com.orbit.user.leave.AccountLeaveDtos.Reason.RARELY_USED,null,"test-password",null,null);
        var exiting = CompletableFuture.runAsync(() -> leave.leave(b,request));
        try {
            save(login,2);
        } catch (BusinessException e) {
            assertThat(e.getErrorCode().name()).isEqualTo("UNAUTHORIZED");
        }
        exiting.get(10,TimeUnit.SECONDS);
        assertThat(count()).isZero();
    }

    @Test
    void withoutTableOrVersion() {
        var db = mock(JdbcTemplate.class);
        var missing = new PushSubscriptionRepository(db,tokens,Clock.systemUTC());
        assertThat(new PushController(tokens,missing,sender).key(login).data().publicKey()).isNull();
        assertThat(new PushSubscriptionRepository(jdbc,mock(UserTokens.class),Clock.systemUTC()).ready()).isFalse();
        tx.executeWithoutResult(s -> {
            jdbc.execute("alter table orbit.push_subscriptions rename to push_subscriptions_hold");
            assertThat(new PushSubscriptionRepository(jdbc,tokens,Clock.systemUTC()).ready()).isFalse();
            var account = org.springframework.test.util.AopTestUtils.getTargetObject(leave);
            var repository = ReflectionTestUtils.getField(account,"repo");
            ReflectionTestUtils.invokeMethod(repository,"deletePersonal",b,"test@test.local");
            s.setRollbackOnly();
        });
    }

    @Test
    void quietOvernight() {
        var night = Clock.fixed(Instant.parse("2026-12-08T14:30:00Z"),ZoneId.of("Asia/Seoul"));
        Object service = org.springframework.test.util.AopTestUtils.getTargetObject(dm);
        Object before = ReflectionTestUtils.getField(service,"clock");
        try {
            ReflectionTestUtils.setField(service,"clock",night);
            jdbc.update("update users set dnd_start='22:00',dnd_end='08:00',dnd_days=127,dnd_allow_mention=false where id=?",b);
            dm.send(a,team,b,"비밀",null);
            none();
            jdbc.update("update users set dnd_allow_mention=true where id=?",b);
            dm.send(a,team,b,"비밀",null);
            tick(20);
            verify(sender, timeout(3000)).send(any(),any(),startsWith("dm-"),eq(true),eq(false));
        } finally {
            ReflectionTestUtils.setField(service,"clock",before);
        }
    }

    @Test
    void workspaceMeetingAndRejection() {
        long profile = jdbc.queryForObject("insert into market_profiles(owner_type,user_id) values ('USER',?) returning id", Long.class,a);
        jdbc.update("insert into contracts(client_id,profile_id,source,total_amount,workspace_team_id) values (?,?,'QUOTE',0,?)",b,profile,team);
        long room = jdbc.queryForObject("insert into chat_rooms(team_id,type,name) values (?,'MEETING','비밀') returning id",Long.class,team);
        long msg = jdbc.queryForObject("insert into chat_messages(room_id,sender_id,content) values (?,?,'비밀') returning id",Long.class,room,a);
        notifications.send(Notice.of(NotificationType.MENTION,team,"비밀").chat(room,"비밀",msg).from(a),b);
        notifications.send(Notice.of(NotificationType.TEAM,team,"비밀").push("가입 신청이 거절됐어요").from(a).hideSender(),b);
        // 마켓 알림은 종류가 나뉘어도 모두 내용 없이 보내요
        for (NotificationType type : List.of(NotificationType.MARKET,NotificationType.MARKET_REQUEST,
                NotificationType.MARKET_QUOTE,NotificationType.MARKET_DEVLOG)) {
            notifications.send(Notice.of(type,team,"비밀").from(a),b);
        }
        tick(10);
        var bodies = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(sender, timeout(3000).times(6)).send(any(),bodies.capture(),any(),anyBoolean(),anyBoolean());
        for (byte[] raw : bodies.getAllValues()) {
            String body = new String(raw,java.nio.charset.StandardCharsets.UTF_8);
            assertThat(body).doesNotContain("비밀","작품");
            if (body.contains("회의 대화")) assertThat(body).contains("외주 팀","하늘");
            else assertThat(body).contains("Orbit").doesNotContain("하늘");
        }
    }

    @Test
    void responsesAndUpdatedSubscription() {
        long id = save(login,1);
        var d = jdbc.queryForObject("select updated_at from push_subscriptions where id=?",
                (rs,i) -> new PushSubscriptionRepository.Device(id,null,null,null,rs.getObject(1,OffsetDateTime.class)),id);
        repo.finish(d,201);
        assertThat(jdbc.queryForObject("select last_success_at is not null from push_subscriptions where id=?",Boolean.class,id)).isTrue();
        repo.finish(d,403);
        assertThat(count()).isOne();
        save(login,1);
        repo.finish(d,410);
        assertThat(count()).isOne();
        for (int code : new int[]{404,410}) {
            long row = save(login,1);
            repo.finish(new PushSubscriptionRepository.Device(row,null,null,null,
                    jdbc.queryForObject("select updated_at from push_subscriptions where id=?",OffsetDateTime.class,row)),code);
            assertThat(count()).isZero();
        }
    }
}

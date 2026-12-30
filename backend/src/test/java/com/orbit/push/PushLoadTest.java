package com.orbit.push;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import org.junit.jupiter.api.*;

import com.orbit.notification.*;
import com.orbit.notification.NotificationDtos.NotificationDto;
import com.orbit.push.PushSubscriptionRepository.*;

import tools.jackson.databind.json.JsonMapper;

class PushLoadTest {
    final Clock clock = mock(Clock.class);
    final PushSubscriptionRepository repo = mock(PushSubscriptionRepository.class);
    final PushSender sender = mock(PushSender.class);
    final PushService service = new PushService(repo,sender,clock);
    final List<List<PushService.Check>> batches = new CopyOnWriteArrayList<>();
    final CountDownLatch release = new CountDownLatch(1);
    java.util.function.LongPredicate hasDevice = uid -> true;

    final ScheduledExecutorService worker = (ScheduledExecutorService)
            org.springframework.test.util.ReflectionTestUtils.getField(service, "worker");

    void tick(long seconds) throws Exception {
        worker.submit(() -> {
            when(clock.millis()).thenReturn(seconds * 1000);
            service.tick();
        }).get(3,TimeUnit.SECONDS);
    }

    @BeforeEach
    void prepare() {
        when(repo.ready()).thenReturn(true);
        when(sender.key()).thenReturn("test");
        when(repo.eligible(anyString(),anyString())).thenAnswer(call -> {
            var rows = JsonMapper.builder().build().readValue(call.getArgument(0,String.class), PushService.Check[].class);
            batches.add(List.of(rows));
            return Arrays.stream(rows).filter(j -> hasDevice.test(j.uid()))
                    .map(j -> new Delivery(j.idx(), new Device(j.uid(),"","","",null),
                    "작품","하늘",false)).toList();
        });
        when(sender.send(any(),any(),any(),anyBoolean(),anyBoolean())).thenAnswer(call -> {
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            return new PushSender.Reply(200,0);
        });
    }

    @AfterEach
    void stop() {
        service.stop();
        release.countDown();
    }

    NotificationDto dto(long id) {
        return new NotificationDto(id,1L,"팀","TASK","TASK","비밀","비밀",null,false,false,OffsetDateTime.now());
    }

    @Test
    void reachesLastSubscriberInOneTick() throws Exception {
        hasDevice = uid -> uid == 1001;
        Notice deadline = Notice.of(NotificationType.DEADLINE,1L,"비밀");
        for (long uid=1; uid<=1001; uid++) {
            service.notices(deadline, Map.of(uid,dto(uid)));
        }

        tick(10);

        assertThat(batches).hasSize(16);
        assertThat(batches.getLast()).hasSize(41);
        verify(sender,timeout(2000)).send(argThat(d -> d.id() == 1001),any(),eq("n-1001"),eq(false),eq(false));
    }

    @Test
    void priorityAndSlowNetwork() throws Exception {
        var permit = new Semaphore(0);
        doAnswer(call -> {
            try {
                permit.tryAcquire(5,TimeUnit.SECONDS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            return new PushSender.Reply(201,0);
        }).when(sender).send(any(),any(),any(),anyBoolean(),anyBoolean());
        for (long id=1; id<=1000; id++) {
            service.notices(Notice.of(NotificationType.DEADLINE,1L,"비밀"), Map.of(1L,dto(id)));
        }

        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            tick(10);
            service.direct(1,1,2,3,5);
        });
        assertThat(batches).hasSize(1);
        assertThat(batches.getFirst()).hasSize(64);
        verify(sender,timeout(2000).times(16)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        tick(20);
        assertThat(batches).hasSize(1);
        // 한 자리만 비워도 앞서 확인한 보통 알림보다 새 1:1이 먼저 가요.
        permit.release();
        verify(sender,timeout(2000)).send(any(),any(),eq("dm-3"),eq(true),eq(false));
        verify(sender,times(17)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        permit.release(1001);
        verify(sender,timeout(10000).times(1001)).send(any(),any(),any(),anyBoolean(),anyBoolean());
    }

    @Test
    void newerUploadSupersedesRetry() throws Exception {
        doReturn(new PushSender.Reply(429,30), new PushSender.Reply(201,0))
                .when(sender).send(any(),any(),any(),anyBoolean(),anyBoolean());
        Notice upload = Notice.of(NotificationType.FILE,1L,"비밀").push("파일을 올렸어요");
        service.notices(upload, Map.of(1L,dto(1)));
        tick(10);
        verify(sender,timeout(2000)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        // 응답 처리가 끝나서 재시도가 대기할 때까지 기다려요.
        var waiting = (Map<?,?>) org.springframework.test.util.ReflectionTestUtils.getField(service,"waiting");
        for (int i=0; i<100 && worker.submit(waiting::isEmpty).get(); i++) Thread.sleep(10);
        assertThat(worker.submit(waiting::size).get()).isOne();
        service.notices(upload, Map.of(1L,dto(3)));
        service.notices(upload, Map.of(1L,dto(2)));
        tick(20);
        verify(sender,timeout(2000).times(2)).send(any(),any(),any(),anyBoolean(),anyBoolean());
        tick(41);
        var bodies = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(sender,after(300).times(2)).send(any(),bodies.capture(),any(),anyBoolean(),anyBoolean());
        assertThat(new String(bodies.getAllValues().getLast(),java.nio.charset.StandardCharsets.UTF_8)).contains("\"n\":3");
    }

    @Test
    void photoBurst() throws Exception {
        release.countDown();
        for (int photo=0; photo<10; photo++) {
            Map<Long, NotificationDto> saved = new HashMap<>();
            for (long uid=1; uid<=100; uid++) saved.put(uid,dto(photo*100L+uid));
            service.notices(Notice.of(NotificationType.FILE,1L,"비밀").push("파일을 올렸어요"),saved);
        }
        service.notices(Notice.of(NotificationType.FILE,1L,"비밀").push("확인이 필요한 파일이 있어요"),Map.of(1L,dto(1001)));
        tick(10);
        assertThat(batches.getFirst()).hasSize(640);
        verify(sender,timeout(3000).times(100)).send(any(),any(),eq("file-1"),eq(false),eq(false));
        verify(sender,timeout(3000)).send(any(),any(),eq("n-1001"),eq(false),eq(false));
    }
}

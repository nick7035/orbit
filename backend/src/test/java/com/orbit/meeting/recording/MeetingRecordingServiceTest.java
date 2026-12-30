package com.orbit.meeting.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mock.web.MockMultipartFile;

import com.orbit.cloud.RetiredBlobs;
import com.orbit.cloud.storage.StorageService;
import com.orbit.cloud.storage.StorageService.StoredObject;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.meeting.MeetingDtos.MeetingEvent;
import com.orbit.meeting.recording.RecordingDtos.Segment;
import com.orbit.meeting.recording.RecordingDtos.SttResult;
import com.orbit.meeting.recording.RecordingDtos.SttStatus;
import com.orbit.meeting.recording.RecordingDtos.Transcript;
import com.orbit.meeting.recording.RecordingRepository.Audio;
import com.orbit.meeting.recording.RecordingRepository.Job;
import com.orbit.meeting.recording.RecordingRepository.Meeting;
import com.orbit.meeting.recording.RecordingRepository.Part;
import com.orbit.meeting.recording.RecordingRepository.Session;
import com.orbit.meeting.recording.SttClient.SttException;

import tools.jackson.databind.json.JsonMapper;

/** 회의 녹음 (DB 없이 돌아가요) */
class MeetingRecordingServiceTest {

    static final long TEAM = 1;
    static final long MEETING = 5;
    static final long SESSION = 7;
    static final long ME = 10;
    static final long OTHER = 11;
    static final long PART = 100;

    final RecordingRepository repo = mock(RecordingRepository.class);
    final TeamLookup teams = mock(TeamLookup.class);
    final StorageService storage = mock(StorageService.class);
    final RetiredBlobs blobs = mock(RetiredBlobs.class);
    final SttClient stt = mock(SttClient.class);
    final RealtimeRelay relay = mock(RealtimeRelay.class);
    final RecordingQueue queue = mock(RecordingQueue.class);
    final MeetingRecordingService service = new MeetingRecordingService(repo, teams, storage, blobs, stt, relay, queue,
            JsonMapper.builder().build(), true);

    final UserBrief me = new UserBrief(ME, "나", null);
    final UserBrief other = new UserBrief(OTHER, "팀원", null);

    @BeforeEach
    void setUp() {
        when(repo.tableExists()).thenReturn(true);
        meeting(null);
        when(repo.inMeeting(MEETING, ME)).thenReturn(true);
        when(repo.attendedSession(SESSION, ME)).thenReturn(true);
        when(teams.members(TEAM)).thenReturn(List.of(me, other));
        when(teams.user(TEAM, ME)).thenReturn(me);
        when(teams.users(org.mockito.ArgumentMatchers.eq(TEAM), any())).thenReturn(Map.of(ME, me, OTHER, other));
        when(storage.save(any())).thenReturn(new StoredObject("k1", 3));
        when(storage.load(anyString())).thenReturn(new ByteArrayResource(new byte[] {1}));
        when(stt.status()).thenReturn(new SttStatus(true, "m", false, null));
        session(null);
    }

    private void meeting(OffsetDateTime endedAt) {
        when(repo.meeting(MEETING)).thenReturn(Optional.of(new Meeting(MEETING, TEAM, endedAt, ME)));
    }

    private void session(Double endedSecondsAgo) {
        Session s = new Session(SESSION, MEETING, ME, OffsetDateTime.now(), 600_000, endedSecondsAgo);
        when(repo.session(SESSION)).thenReturn(Optional.of(s));
        when(repo.activeSession(MEETING)).thenReturn(Optional.of(s));
    }

    private static MockMultipartFile audio() {
        return new MockMultipartFile("file", "a.webm", "audio/webm;codecs=opus", new byte[] {1, 2, 3});
    }

    private void add(MockMultipartFile file) {
        service.addPart(MEETING, SESSION, ME, "c1", 1000, 60, file);
    }

    private void rejected(Runnable run) {
        assertThatThrownBy(run::run).isInstanceOf(ApiException.class);
    }

    // ── 켜고 끄기 ──

    @Test
    void 녹음을_시작하면_팀원_모두에게_알려요() {
        when(repo.start(MEETING, ME)).thenReturn(true);

        assertThat(service.start(MEETING, ME).sessionId()).isEqualTo(SESSION);

        verify(relay).toUser(eq(OTHER), anyString(), argThat(e -> ((MeetingEvent) e).event().equals("RECORDING_STARTED")));
    }

    @Test
    void 이미_녹음_중이면_같은_녹음을_돌려주고_또_알리지_않아요() {
        when(repo.start(MEETING, ME)).thenReturn(false);

        assertThat(service.start(MEETING, ME).sessionId()).isEqualTo(SESSION);
        verifyNoInteractions(relay);
    }

    @Test
    void 회의_밖에서는_녹음을_켜고_끌_수_없어요() {
        when(repo.inMeeting(MEETING, ME)).thenReturn(false);

        rejected(() -> service.start(MEETING, ME));
        rejected(() -> service.stop(MEETING, ME));
        verify(repo, never()).start(anyLong(), anyLong());
        verify(repo, never()).stop(anyLong(), anyLong());
    }

    @Test
    void 주최자가_아니면_녹음을_켜고_끌_수_없어요() {
        when(repo.meeting(MEETING)).thenReturn(Optional.of(new Meeting(MEETING, TEAM, null, OTHER)));

        rejected(() -> service.start(MEETING, ME));
        rejected(() -> service.stop(MEETING, ME));
        verify(repo, never()).start(anyLong(), anyLong());
        verify(repo, never()).stop(anyLong(), anyLong());
    }

    @Test
    void 끝난_회의는_녹음할_수_없어요() {
        meeting(OffsetDateTime.now());
        rejected(() -> service.start(MEETING, ME));
    }

    @Test
    void 팀원이_아니면_아무것도_못_해요() {
        doThrow(ApiException.forbidden("x")).when(teams).requireMember(TEAM, ME);

        rejected(() -> service.state(MEETING, ME));
        rejected(() -> service.start(MEETING, ME));
        rejected(() -> service.transcript(MEETING, ME));
        rejected(() -> service.retry(MEETING, ME));
        rejected(() -> add(audio()));
        verify(repo, never()).parts(anyLong());
    }

    @Test
    void 표가_없으면_녹음만_꺼지고_조회는_돼요() {
        when(repo.tableExists()).thenReturn(false);

        assertThat(service.state(MEETING, ME).available()).isFalse();
        assertThat(service.transcript(MEETING, ME).available()).isFalse();
        rejected(() -> service.start(MEETING, ME));
        service.sweep();
        verify(repo, never()).closeEnded();
    }

    // ── 조각 올리기 ──

    @Test
    void 조각을_올리면_변환을_기다려요() {
        when(repo.addPart(anyLong(), anyLong(), anyLong(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(Optional.of(PART));

        add(audio());

        verify(repo).addPart(MEETING, SESSION, ME, "c1", 1000, 60, "audio/webm;codecs=opus", "k1");
        verify(queue).submit(eq(PART), any());
    }

    @Test
    void 같은_조각을_다시_보내면_저장하지_않아요() {
        when(repo.partExists(SESSION, ME, "c1")).thenReturn(true);
        add(audio());
        verifyNoInteractions(storage, queue);
    }

    @Test
    void 동시에_같은_조각이_들어오면_파일을_도로_지워요() {
        when(repo.addPart(anyLong(), anyLong(), anyLong(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(Optional.empty());
        add(audio());
        verify(storage).deleteQuietly("k1");
        verifyNoInteractions(queue);
    }

    @Test
    void 빈_녹음이나_음성이_아닌_파일은_거절해요() {
        rejected(() -> add(new MockMultipartFile("file", "a.webm", "audio/webm", new byte[0])));
        rejected(() -> add(new MockMultipartFile("file", "a.html", "text/html", new byte[] {1})));
        rejected(() -> service.addPart(MEETING, SESSION, ME, "c1", -1, 60, audio()));
        rejected(() -> service.addPart(MEETING, SESSION, ME, " ", 0, 60, audio()));
        verifyNoInteractions(storage);
    }

    @Test
    void 녹음할_때_없던_사람은_올릴_수_없어요() {
        when(repo.attendedSession(SESSION, ME)).thenReturn(false);
        rejected(() -> add(audio()));
        verifyNoInteractions(storage);
    }

    @Test
    void 다른_회의의_녹음에는_올릴_수_없어요() {
        when(repo.session(SESSION)).thenReturn(
                Optional.of(new Session(SESSION, 999, ME, OffsetDateTime.now(), 600_000, null)));
        rejected(() -> add(audio()));
    }

    @Test
    void 끝난_뒤에도_잠깐은_받고_오래되면_거절해요() {
        when(repo.addPart(anyLong(), anyLong(), anyLong(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(Optional.of(PART));
        session(60.0);
        add(audio());
        session(MeetingRecordingService.UPLOAD_GRACE_SECONDS + 1);
        rejected(() -> add(audio()));
        verify(storage, times(1)).save(any());
    }

    // ── 변환 ──

    private void job(int attempts) {
        when(repo.job(PART)).thenReturn(Optional.of(new Job(PART, MEETING, TEAM, "k1", attempts, null)));
        when(repo.claim(PART)).thenReturn(Optional.of(attempts + 1));
        when(repo.done(anyLong(), any(), any(), any())).thenReturn(true);
        when(repo.markAudioDeleted(PART)).thenReturn(true);
    }

    @Test
    void 변환에_성공하면_글을_저장하고_음성은_지워요() {
        job(0);
        when(stt.transcribe(any())).thenReturn(new SttResult(List.of(new Segment(0, 900, "안녕하세요")), "m"));

        service.process(PART);

        verify(repo).done(eq(PART), eq("DONE"), argThat(s -> s.contains("안녕하세요")), eq("m"));
        verify(blobs).deleteOrRetry("k1");
    }

    @Test
    void 녹음을_멈춘_뒤의_말은_남기지_않아요() {
        job(0);
        // 멈췄다는 소식을 못 받은 화면이 계속 녹음한 조각. 멈춘 때는 조각이 시작하고 5초 뒤예요
        when(repo.job(PART)).thenReturn(Optional.of(new Job(PART, MEETING, TEAM, "k1", 0, 5000L)));
        when(stt.transcribe(any())).thenReturn(new SttResult(List.of(new Segment(0, 900, "녹음 중 이야기"),
                new Segment(4800, 6200, "멈출 때 하던 말"), new Segment(9000, 9900, "멈춘 뒤 사담")), "m"));

        service.process(PART);

        verify(repo).done(eq(PART), eq("DONE"), argThat(s -> s.contains("녹음 중 이야기") && s.contains("멈출 때 하던 말")
                && !s.contains("사담")), eq("m"));
    }

    @Test
    void 말소리가_없으면_빈_녹음으로_끝내요() {
        job(0);
        when(stt.transcribe(any())).thenReturn(new SttResult(List.of(new Segment(0, 1, "  ")), "m"));

        service.process(PART);

        verify(repo).done(PART, "EMPTY", "[]", "m");
        verify(blobs).deleteOrRetry("k1");
    }

    @Test
    void 실패하면_세_번까지_시도하고_음성은_남겨요() {
        job(0);
        when(stt.transcribe(any())).thenThrow(new SttException("못 읽어요", false));
        service.process(PART);
        verify(repo).fail(PART, "못 읽어요", true);

        job(2);
        service.process(PART);
        verify(repo).fail(PART, "못 읽어요", false);
        verify(blobs, never()).deleteOrRetry(anyString());
    }

    @Test
    void AI_서버가_꺼져_있으면_시도로_치지_않아요() {
        job(0);
        when(stt.status()).thenReturn(new SttStatus(false, null, false, "꺼짐"));
        service.process(PART);
        verify(repo, never()).claim(anyLong());

        when(stt.status()).thenReturn(new SttStatus(true, "m", false, null));
        when(stt.transcribe(any())).thenThrow(new SttException("준비 안 됨", true));
        service.process(PART);
        verify(repo).release(PART);
        verify(repo, never()).fail(anyLong(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void 다른_서버가_먼저_가져갔으면_변환하지_않아요() {
        job(0);
        when(repo.claim(PART)).thenReturn(Optional.empty());
        service.process(PART);
        verify(stt, never()).transcribe(any());
    }

    @Test
    void 이_서버에_파일이_없으면_차례를_미뤄요() {
        job(0);
        when(storage.load("k1")).thenThrow(new IllegalStateException("없음"));
        service.process(PART);
        verify(repo).postpone(PART, MeetingRecordingService.FILE_MISSING, MeetingRecordingService.FILE_WAIT);
        verify(repo, never()).claim(anyLong());
        verify(relay, never()).toUser(anyLong(), anyString(), any()); // 아직 실패가 아니라서 알리지 않아요
    }

    @Test
    void 오래_아무_서버도_못_읽어_실패가_되면_화면에_알려요() {
        job(0);
        when(storage.load("k1")).thenThrow(new IllegalStateException("없음"));
        when(repo.postpone(PART, MeetingRecordingService.FILE_MISSING, MeetingRecordingService.FILE_WAIT))
                .thenReturn(true);
        service.process(PART);
        verify(relay).toUser(eq(ME), anyString(), argThat(e -> ((MeetingEvent) e).event().equals("TRANSCRIPT_CHANGED")));
    }

    @Test
    void 오래된_실패는_음성을_지워요() {
        when(repo.audioToDelete(MeetingRecordingService.FAILED_KEEP_DAYS, 50)).thenReturn(List.of(new Audio(PART, "k1"),
                new Audio(PART + 1, "k2")));
        when(repo.markAudioDeleted(PART)).thenReturn(true); // 두 번째는 그 사이 다시 시도를 눌렀어요
        service.sweep();
        verify(blobs).deleteOrRetry("k1");
        verify(blobs, never()).deleteOrRetry("k2");
    }

    // ── 결과 ──

    private static Part part(long user, long offset, String status, String segments, boolean deleted) {
        return new Part(PART, SESSION, user, OffsetDateTime.parse("2026-12-01T10:00:00+09:00"), offset, status,
                "FAILED".equals(status) ? "못 읽어요" : null, segments, deleted);
    }

    @Test
    void 여러_사람의_말을_시간_순서로_합쳐요() {
        when(repo.parts(MEETING)).thenReturn(List.of(
                part(ME, 0, "DONE", "[{\"startMs\":0,\"endMs\":1,\"text\":\"하나\"},{\"startMs\":9000,\"endMs\":9001,\"text\":\"셋\"}]", true),
                part(OTHER, 2000, "DONE", "[{\"startMs\":1000,\"endMs\":2000,\"text\":\"둘\"}]", true)));

        Transcript t = service.transcript(MEETING, ME);

        assertThat(t.lines()).extracting(RecordingDtos.Line::text).containsExactly("하나", "둘", "셋");
        assertThat(t.lines().get(1).user()).isEqualTo(other);
        assertThat(t.lines().get(1).atMs()).isEqualTo(3000);
        assertThat(t.mine()).isTrue();
    }

    @Test
    void 실패한_이유와_다시_시도할_수_있는지_알려_줘요() {
        when(repo.parts(MEETING)).thenReturn(List.of(part(OTHER, 0, "FAILED", null, false)));
        Transcript t = service.transcript(MEETING, ME);
        assertThat(t.failed()).isEqualTo(1);
        assertThat(t.retryable()).isTrue();
        assertThat(t.mine()).isFalse();
        assertThat(t.message()).isEqualTo("못 읽어요");

        when(repo.parts(MEETING)).thenReturn(List.of(part(OTHER, 0, "FAILED", null, true)));
        assertThat(service.transcript(MEETING, ME).retryable()).isFalse();
    }

    @Test
    void 기다리는_것이_있으면_AI_서버_상태를_알려_줘요() {
        when(repo.parts(MEETING)).thenReturn(List.of(part(ME, 0, "PENDING", null, false)));
        when(stt.status()).thenReturn(new SttStatus(false, null, false, "꺼져 있어요"));
        Transcript t = service.transcript(MEETING, ME);
        assertThat(t.waiting()).isEqualTo(1);
        assertThat(t.engineReady()).isFalse();
        assertThat(t.message()).isEqualTo("꺼져 있어요");
    }

    @Test
    void 녹음을_켰는데_올라온_소리가_없는_것을_구분해요() {
        when(repo.recorded(MEETING)).thenReturn(true);
        Transcript t = service.transcript(MEETING, ME);
        assertThat(t.recorded()).isTrue();
        assertThat(t.total()).isZero();
        verifyNoInteractions(stt);
    }

    @Test
    void 다시_변환할_것이_없으면_알려_줘요() {
        when(repo.retryFailed(MEETING)).thenReturn(0);
        rejected(() -> service.retry(MEETING, ME));
        verifyNoInteractions(queue);
    }

    @Test
    void sweep_은_변환을_직접_하지_않고_하나씩_맡겨요() {
        when(repo.dueIds(20)).thenReturn(List.of(PART, PART + 1));

        service.sweep();

        verify(queue).submit(eq(PART), any());
        verify(queue).submit(eq(PART + 1), any());
        verify(repo, never()).job(anyLong());
    }
}

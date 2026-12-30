package com.orbit.meeting.recording;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.RetiredBlobs;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.ApiException;
import com.orbit.common.TableCheck;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.meeting.MeetingDtos.MeetingEvent;
import com.orbit.meeting.recording.RecordingDtos.Line;
import com.orbit.meeting.recording.RecordingDtos.RecordingState;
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

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 회의 녹음과 음성 → 글.
 *
 * <p>회의 소리는 참여자끼리 바로 주고받아서(P2P) 서버가 들을 수 없어요. 그래서 동의한 참가자의 브라우저가
 * <b>자기 마이크만</b> 녹음해 조각으로 올리고, 누구 말인지는 올린 사람으로 알아요.
 * 흐름: 녹음 시작(회의에 있는 누구나) → 조각 올리기(PENDING) → AI 서버 /transcribe → 글 저장, 음성 파일 삭제.
 */
@Service
public class MeetingRecordingService {

    private static final Logger log = LoggerFactory.getLogger(MeetingRecordingService.class);

    static final String QUEUE = "/queue/meetings";
    static final long MAX_BYTES = 20L * 1024 * 1024;
    static final int MAX_PART_SECONDS = 15 * 60;
    static final int MAX_PARTS = 300;
    /** 녹음이 끝난 뒤에도 마지막 조각은 이만큼 받아 줘요 */
    static final double UPLOAD_GRACE_SECONDS = 2 * 60 * 60;
    static final int MAX_ATTEMPTS = 3;
    /** 화면과 서버가 잰 시각의 차이로 멈추기 직전의 말이 빠지지 않게 두는 틈 */
    static final long STOP_SLACK_MS = 1000;
    static final int FAILED_KEEP_DAYS = 7;
    /** 조각 하나(5분 안팎)를 바꾸는 데 기다리는 시간 */
    static final Duration STT_TIMEOUT = Duration.ofMinutes(20);
    /** 음성 파일을 아무 서버도 못 읽는 채로 이만큼 지나면 실패로 끝내요 (처음 못 읽은 때부터). 사용자가 다시 변환할 수 있어요 */
    static final Duration FILE_WAIT = Duration.ofMinutes(30);
    static final String FILE_MISSING = "음성 파일을 읽을 수 있는 서버가 없어요";

    private final RecordingRepository repo;
    private final TeamLookup teams;
    private final StorageService storage;
    private final RetiredBlobs blobs;
    private final SttClient stt;
    private final RealtimeRelay realtime;
    private final RecordingQueue queue;
    private final JsonMapper json;
    private final boolean workerEnabled;
    private final TableCheck table;

    public MeetingRecordingService(RecordingRepository repo, TeamLookup teams, StorageService storage, RetiredBlobs blobs,
                                   SttClient stt, RealtimeRelay realtime, RecordingQueue queue, JsonMapper json,
                                   @Value("${orbit.ai.stt.worker:true}") boolean workerEnabled) {
        this.repo = repo;
        this.teams = teams;
        this.storage = storage;
        this.blobs = blobs;
        this.stt = stt;
        this.realtime = realtime;
        this.queue = queue;
        this.json = json;
        this.workerEnabled = workerEnabled;
        this.table = new TableCheck("meeting_recording_sessions", "회의 녹음", repo::tableExists, Clock.systemUTC());
    }

    // ------------------------------------------------------------------ 켜고 끄기

    @Transactional(readOnly = true)
    public RecordingState state(long meetingId, long userId) {
        Meeting m = requireMeeting(meetingId, userId);
        if (!table.ready()) {
            return RecordingState.none(false);
        }
        return repo.activeSession(meetingId).map(s -> toState(m.teamId(), s)).orElseGet(() -> RecordingState.none(true));
    }

    @Transactional
    public RecordingState start(long meetingId, long userId) {
        Meeting m = requireMeeting(meetingId, userId);
        requireReady();
        requireInMeeting(m, userId);
        requireHost(m, userId);
        // 둘이 동시에 눌러도 녹음은 하나예요
        boolean created = repo.start(meetingId, userId);
        Session s = repo.activeSession(meetingId).orElseThrow(() -> ApiException.conflict("이미 끝난 회의예요."));
        if (created) {
            emit(m, "RECORDING_STARTED", teams.user(m.teamId(), userId));
        }
        return toState(m.teamId(), s);
    }

    /** 회의를 주최한 사람만 멈출 수 있어요 */
    @Transactional
    public void stop(long meetingId, long userId) {
        Meeting m = requireMeeting(meetingId, userId);
        requireReady();
        requireInMeeting(m, userId);
        requireHost(m, userId);
        if (repo.stop(meetingId, userId)) {
            emit(m, "RECORDING_STOPPED", teams.user(m.teamId(), userId));
        }
    }

    // ------------------------------------------------------------------ 조각 올리기

    /** 내 마이크 녹음 한 조각. 같은 clientKey 로 다시 보내면 조용히 넘어가요 */
    @Transactional
    public void addPart(long meetingId, long sessionId, long userId, String clientKey, long offsetMs, int durationSec,
                        MultipartFile file) {
        Meeting m = requireMeeting(meetingId, userId);
        requireReady();
        Session s = repo.session(sessionId).filter(x -> x.meetingId() == meetingId)
                .orElseThrow(() -> ApiException.notFound("녹음"));
        if (!repo.attendedSession(sessionId, userId)) {
            throw ApiException.forbidden("녹음할 때 회의에 있던 사람만 올릴 수 있어요.");
        }
        if (s.endedSecondsAgo() != null && s.endedSecondsAgo() > UPLOAD_GRACE_SECONDS) {
            throw ApiException.conflict("녹음이 끝난 지 오래돼서 올릴 수 없어요.");
        }
        if (file.isEmpty()) {
            throw ApiException.badRequest("녹음이 비어 있어요.");
        }
        if (file.getSize() > MAX_BYTES) {
            throw ApiException.badRequest("녹음 파일이 너무 커요 (한 조각 20MB 까지).");
        }
        String mime = file.getContentType() == null ? "" : file.getContentType();
        if (!mime.startsWith("audio/")) {
            throw ApiException.badRequest("음성 파일만 올릴 수 있어요.");
        }
        if (clientKey.isBlank() || clientKey.length() > 64 || offsetMs < 0 || offsetMs > s.elapsedMs() + 60_000
                || durationSec < 0 || durationSec > MAX_PART_SECONDS) {
            throw ApiException.badRequest("녹음 정보가 올바르지 않아요.");
        }
        if (repo.partExists(sessionId, userId, clientKey)) {
            return;
        }
        if (repo.countParts(sessionId, userId) >= MAX_PARTS) {
            throw ApiException.badRequest("한 번에 녹음할 수 있는 길이를 넘었어요.");
        }
        String key;
        try (InputStream in = file.getInputStream()) {
            key = storage.save(in).key();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        AfterCommit.onRollback(() -> storage.deleteQuietly(key));
        // 동시에 올리면 위에서 센 개수로는 상한을 넘을 수 있어서, 줄을 세운 뒤 다시 세요
        repo.lockParts(sessionId, userId);
        if (repo.partExists(sessionId, userId, clientKey)) {
            storage.deleteQuietly(key); // 기다리는 사이 같은 조각이 먼저 들어왔어요
            return;
        }
        if (repo.countParts(sessionId, userId) >= MAX_PARTS) {
            throw ApiException.badRequest("한 번에 녹음할 수 있는 길이를 넘었어요.");
        }
        Long id = repo.addPart(meetingId, sessionId, userId, clientKey, offsetMs, durationSec,
                mime.length() > 100 ? mime.substring(0, 100) : mime, key).orElse(null);
        if (id == null) {
            storage.deleteQuietly(key); // 같은 조각이 동시에 먼저 들어왔어요
            return;
        }
        emit(m, "TRANSCRIPT_CHANGED", null);
        if (workerEnabled) {
            AfterCommit.run(() -> queue.submit(id, () -> process(id)));
        }
    }

    // ------------------------------------------------------------------ 결과 보기

    public Transcript transcript(long meetingId, long userId) {
        Meeting m = requireMeeting(meetingId, userId);
        if (!table.ready()) {
            return new Transcript(false, false, false, 0, 0, 0, 0, 0, false, false, false, null, List.of());
        }
        boolean recording = repo.activeSession(meetingId).isPresent();
        List<Part> parts = repo.parts(meetingId);
        int waiting = count(parts, "PENDING") + count(parts, "RUNNING");
        int failed = count(parts, "FAILED");
        boolean retryable = parts.stream().anyMatch(p -> "FAILED".equals(p.status()) && !p.audioDeleted());
        boolean mine = parts.stream().anyMatch(p -> p.userId() == userId);

        boolean engineReady = true;
        String message = null;
        if (waiting > 0) {
            SttStatus st = stt.status();
            engineReady = st.ready();
            message = st.ready() ? null : st.reason();
        } else if (failed > 0) {
            message = parts.stream().filter(p -> "FAILED".equals(p.status()) && p.error() != null).map(Part::error)
                    .findFirst().orElse(null);
        }
        return new Transcript(true, repo.recorded(meetingId), recording, parts.size(), waiting, count(parts, "DONE"),
                count(parts, "EMPTY"), failed, retryable, mine, engineReady, message, lines(m.teamId(), parts));
    }

    /** 조각들을 말한 순서로 합쳐요 */
    private List<Line> lines(long teamId, List<Part> parts) {
        Set<Long> ids = new LinkedHashSet<>();
        parts.forEach(p -> ids.add(p.userId()));
        Map<Long, UserBrief> users = teams.users(teamId, ids);
        List<Line> out = new ArrayList<>();
        for (Part p : parts) {
            if (p.segments() == null) {
                continue;
            }
            List<Segment> segments = json.readValue(p.segments(), new TypeReference<List<Segment>>() {
            });
            for (Segment g : segments) {
                long at = p.offsetMs() + g.startMs();
                out.add(new Line(p.sessionId(), users.get(p.userId()), at,
                        p.sessionStartedAt().plus(at, ChronoUnit.MILLIS), g.text()));
            }
        }
        out.sort(Comparator.comparing(Line::at));
        return out;
    }

    /** 실패한 것 다시 변환 (음성 파일이 남아 있을 때만) */
    @Transactional
    public void retry(long meetingId, long userId) {
        Meeting m = requireMeeting(meetingId, userId);
        requireReady();
        if (repo.retryFailed(meetingId) == 0) {
            throw ApiException.conflict("다시 변환할 녹음이 없어요.");
        }
        emit(m, "TRANSCRIPT_CHANGED", null);
        if (workerEnabled) {
            AfterCommit.run(() -> queue.soon(this::sweep));
        }
    }

    // ------------------------------------------------------------------ 변환 (대기열 스레드)

    void process(long id) {
        Job job = repo.job(id).orElse(null);
        if (job == null) {
            return;
        }
        // AI 서버가 준비되지 않았으면 손대지 않아요. 준비된 다른 팀원 PC 의 서버가 처리할 수 있게요
        if (!stt.status().ready()) {
            return;
        }
        Resource audio;
        try {
            audio = storage.load(job.storageKey());
        } catch (RuntimeException e) {
            // 다른 서버 PC 의 폴더에 있는 파일일 수 있어요. 차례만 뒤로 두고, 오래 아무도 못 읽으면 실패로 끝내요
            if (repo.postpone(id, FILE_MISSING, FILE_WAIT)) {
                emit(new Meeting(job.meetingId(), job.teamId(), null, null), "TRANSCRIPT_CHANGED", null);
            }
            return;
        }
        Integer attempt = repo.claim(id).orElse(null);
        if (attempt == null) {
            return;
        }
        boolean retry = attempt < MAX_ATTEMPTS;
        try {
            SttResult r = stt.transcribe(audio);
            List<Segment> segments = r.segments().stream().filter(g -> g.text() != null && !g.text().isBlank())
                    // 멈췄다는 소식을 늦게 받은 화면은 그 뒤의 말까지 올려요. 멈춘 뒤의 말은 기록에 남기지 않아요
                    .filter(g -> job.untilStopMs() == null || g.startMs() < job.untilStopMs() + STOP_SLACK_MS).toList();
            String status = segments.isEmpty() ? "EMPTY" : "DONE";
            if (repo.done(id, status, json.writeValueAsString(segments), r.model())) {
                deleteAudio(new Audio(id, job.storageKey()));
            }
        } catch (SttException e) {
            if (e.unavailable()) {
                repo.release(id);
            } else {
                repo.fail(id, e.getMessage(), retry);
            }
        } catch (RuntimeException e) {
            log.warn("회의 음성 변환 실패 (조각 {}): {}", id, e.toString());
            repo.fail(id, SttClient.FAILED, retry);
        }
        emit(new Meeting(job.meetingId(), job.teamId(), null, null), "TRANSCRIPT_CHANGED", null);
    }

    /** 1분마다: 남은 것을 정리하고, 남은 변환은 변환 스레드에 맡겨요 */
    void sweep() {
        if (!table.ready()) {
            return;
        }
        repo.closeEnded();
        repo.resetStuck(STT_TIMEOUT.plusMinutes(5), MAX_ATTEMPTS);
        repo.audioToDelete(FAILED_KEEP_DAYS, 50).forEach(this::deleteAudio);
        List<Long> due = repo.dueIds(20);
        if (!due.isEmpty() && stt.status().ready()) {
            due.forEach(id -> queue.submit(id, () -> process(id)));
        }
    }

    private void deleteAudio(Audio a) {
        if (repo.markAudioDeleted(a.id())) {
            blobs.deleteOrRetry(a.storageKey()); // 목소리라서, 저장소가 잠깐 안 돼도 꼭 지워지게요
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startWorker() {
        if (workerEnabled) {
            queue.every(Duration.ofSeconds(30), Duration.ofMinutes(1), this::sweep);
        }
    }

    // ------------------------------------------------------------------ 공통

    private Meeting requireMeeting(long meetingId, long userId) {
        Meeting m = repo.meeting(meetingId).orElseThrow(() -> ApiException.notFound("회의"));
        teams.requireMember(m.teamId(), userId);
        return m;
    }

    private void requireInMeeting(Meeting m, long userId) {
        if (m.endedAt() != null) {
            throw ApiException.conflict("이미 끝난 회의예요.");
        }
        if (!repo.inMeeting(m.id(), userId)) {
            throw ApiException.forbidden("회의에 들어와 있는 사람만 녹음을 켜고 끌 수 있어요.");
        }
    }

    private static void requireHost(Meeting m, long userId) {
        if (m.createdBy() == null || m.createdBy() != userId) {
            throw ApiException.forbidden("회의를 주최한 사람만 녹음을 켜고 끌 수 있어요.");
        }
    }

    private void requireReady() {
        if (!table.ready()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "RECORDING_NOT_READY",
                    "DB 에 회의 녹음 표가 아직 없어요. V42__meeting_recording.sql 마이그레이션을 먼저 실행해 주세요.");
        }
    }

    private RecordingState toState(long teamId, Session s) {
        UserBrief by = s.startedBy() == null ? null : teams.users(teamId, List.of(s.startedBy())).get(s.startedBy());
        return new RecordingState(true, s.id(), by, s.startedAt(), s.elapsedMs());
    }

    private static int count(List<Part> parts, String status) {
        return (int) parts.stream().filter(p -> status.equals(p.status())).count();
    }

    private void emit(Meeting m, String event, UserBrief user) {
        for (UserBrief u : teams.members(m.teamId())) {
            realtime.toUser(u.id(), QUEUE, new MeetingEvent(event, m.id(), m.teamId(), user, null, null));
        }
    }
}

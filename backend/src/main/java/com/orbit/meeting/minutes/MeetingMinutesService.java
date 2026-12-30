package com.orbit.meeting.minutes;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.ai.AiRateLimiter;
import com.orbit.common.AfterCommit;
import com.orbit.common.ApiException;
import com.orbit.common.TableCheck;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.meeting.MeetingDtos.MeetingEvent;
import com.orbit.meeting.minutes.MinutesAiClient.MinutesAiException;
import com.orbit.meeting.minutes.MinutesDtos.ActionItem;
import com.orbit.meeting.minutes.MinutesDtos.Agenda;
import com.orbit.meeting.minutes.MinutesDtos.AiMinutesRequest;
import com.orbit.meeting.minutes.MinutesDtos.AiMinutesResponse;
import com.orbit.meeting.minutes.MinutesDtos.ChatEntry;
import com.orbit.meeting.minutes.MinutesDtos.MinutesContent;
import com.orbit.meeting.minutes.MinutesDtos.MinutesView;
import com.orbit.meeting.minutes.MinutesDtos.TranscriptEntry;
import com.orbit.meeting.minutes.MinutesRepository.ChatLine;
import com.orbit.meeting.minutes.MinutesRepository.MeetingInfo;
import com.orbit.meeting.minutes.MinutesRepository.MinutesRow;
import com.orbit.meeting.recording.RecordingDtos.Segment;
import com.orbit.meeting.recording.RecordingRepository;
import com.orbit.meeting.recording.RecordingRepository.Part;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI 회의록 자동 작성.
 *
 * <p>흐름: 팀원이 "AI 회의록 만들기" 클릭 → 상태·길이·횟수 검사 → meeting_minutes PENDING 저장
 * → 대기열 스레드(MinutesQueue)에서 팀 플랜 시간 제한(기본 30분)으로 음성 기록+회의 채팅 정리
 * → AI 서버 POST /meetings/minutes (긴 회의는 구간 분할 Map-Reduce) → DONE 저장 → 웹소켓 MINUTES_CHANGED.
 */
@Service
public class MeetingMinutesService {

    private static final Logger log = LoggerFactory.getLogger(MeetingMinutesService.class);

    static final String QUEUE = "/queue/meetings";
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    static final int MINUTES_PER_HOUR = 10;
    /** 회의가 끝난 뒤 음성 변환을 이만큼 기다려도 안 끝나면, 있는 내용으로 회의록을 만들 수 있게 해요 */
    static final Duration STT_PATIENCE = Duration.ofMinutes(10);
    static final int MIN_TEXT_CHARS = 30;
    static final int MAX_CHAT_MESSAGES = 500;
    /** AI 서버 MeetingMinutesRequest 의 transcript·attendees 상한 (ai-server/app/schemas.py). 넘으면 422 라서 여기서 잘라요 */
    static final int MAX_TRANSCRIPT = 5000;
    static final int MAX_ATTENDEES = 100;
    static final int MAX_ATTEMPTS = 2;
    /** AI 서버 최악 시간(구간 6 + 합치기 1) × 60초 × 2회 = 14분보다, MinutesAiClient.READ_TIMEOUT(15분)보다 길어야 해요 */
    static final Duration STUCK_TIMEOUT = Duration.ofMinutes(20);

    private record SpokenLine(long userId, OffsetDateTime at, String text) {
    }

    /** truncatedByTime: 시간 제한으로 잘림 (AI 서버에도 알려요). truncatedByCount: 음성 줄이나 채팅 수 상한으로 잘림 */
    private record SourceBundle(List<TranscriptEntry> transcript, List<ChatEntry> chats,
                                boolean truncatedByTime, boolean truncatedByCount, int textChars) {
    }

    private final MinutesRepository repo;
    private final RecordingRepository recordings;
    private final TeamLookup teams;
    private final MeetingMinutesPolicy policy;
    private final MinutesAiClient aiClient;
    private final MinutesQueue queue;
    private final RealtimeRelay realtime;
    private final AiRateLimiter limiter;
    private final JsonMapper json;
    private final boolean workerEnabled;
    private final TableCheck table;

    public MeetingMinutesService(MinutesRepository repo, RecordingRepository recordings, TeamLookup teams,
                                 MeetingMinutesPolicy policy, MinutesAiClient aiClient, MinutesQueue queue,
                                 RealtimeRelay realtime, AiRateLimiter limiter, JsonMapper json,
                                 @Value("${orbit.ai.minutes.worker:true}") boolean workerEnabled) {
        this.repo = repo;
        this.recordings = recordings;
        this.teams = teams;
        this.policy = policy;
        this.aiClient = aiClient;
        this.queue = queue;
        this.realtime = realtime;
        this.limiter = limiter;
        this.json = json;
        this.workerEnabled = workerEnabled;
        this.table = new TableCheck("meeting_minutes.status", "AI 회의록", repo::schemaReady, Clock.systemUTC());
    }

    // ------------------------------------------------------------------ 조회 · 요청

    @Transactional(readOnly = true)
    public MinutesView get(long meetingId, long userId) {
        MeetingInfo m = requireMeeting(meetingId, userId);
        int planLimit = policy.maxMinutesForTeam(m.teamId());
        if (!table.ready()) {
            return new MinutesView(false, "NONE", null, false, null, planLimit, null, null, null, false,
                    "DB 에 AI 회의록 칸이 아직 없어요. V45__meeting_minutes.sql 마이그레이션을 먼저 실행해 주세요.", 0);
        }
        MinutesRow row = repo.find(meetingId).orElse(null);
        return toView(m, row, planLimit);
    }

    /** "AI 회의록 만들기" / "다시 만들기" 버튼 */
    @Transactional
    public MinutesView generate(long meetingId, long userId) {
        MeetingInfo m = requireMeeting(meetingId, userId);
        if (!table.ready()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MINUTES_NOT_READY",
                    "DB 에 AI 회의록 칸이 아직 없어요. V45__meeting_minutes.sql 마이그레이션을 먼저 실행해 주세요.");
        }
        int planLimit = policy.maxMinutesForTeam(m.teamId());
        String block = readinessError(m, planLimit);
        if (block != null) {
            throw ApiException.conflict(block);
        }
        Integer appliedLimit = planLimit > 0 ? planLimit : null;
        if (!repo.enqueue(meetingId, userId, appliedLimit)) {
            throw ApiException.conflict("이미 회의록을 만들고 있어요.");
        }
        // 대기열에 들어간 요청만 한도를 써요. 한도를 넘으면 롤백돼 대기열 등록도 없던 일이 돼요
        limiter.check("meeting-minutes", userId, MINUTES_PER_HOUR);
        emit(m.teamId(), meetingId);
        if (workerEnabled) {
            AfterCommit.run(() -> queue.submit(meetingId, () -> process(meetingId)));
        }
        MinutesRow row = repo.find(meetingId).orElse(null);
        return toView(m, row, planLimit);
    }

    // ------------------------------------------------------------------ 작성 (대기열 스레드)

    void process(long meetingId) {
        if (!table.ready()) {
            return;
        }
        MinutesRow row = repo.find(meetingId).orElse(null);
        if (row == null || !"PENDING".equals(row.status())) {
            return;
        }
        MeetingInfo m = repo.meeting(meetingId).orElse(null);
        if (m == null) {
            return;
        }
        Integer attempt = repo.claim(meetingId).orElse(null);
        if (attempt == null) {
            return;
        }
        emit(m.teamId(), meetingId);

        int planLimit = policy.maxMinutesForTeam(m.teamId());
        Integer appliedLimit = planLimit > 0 ? planLimit : null;
        try {
            SourceBundle bundle = buildSources(m, planLimit, true);
            if (bundle.textChars() < MIN_TEXT_CHARS) {
                repo.fail(meetingId, "정리할 음성 기록이나 회의 채팅이 충분하지 않아요.", false);
                emit(m.teamId(), meetingId);
                return;
            }
            List<String> attendees = attendeeNames(m.teamId(), meetingId);
            String dateStr = (m.startedAt() != null ? m.startedAt() : OffsetDateTime.now())
                    .atZoneSameInstant(SEOUL).toLocalDate().toString();

            AiMinutesRequest req = new AiMinutesRequest(
                    m.title(), dateStr, attendees, bundle.transcript(), bundle.chats(),
                    bundle.truncatedByTime(), appliedLimit);
            AiMinutesResponse resp = aiClient.generate(req);

            MinutesContent content = new MinutesContent(
                    resp.overview(),
                    nonNull(resp.agendas()),
                    nonNull(resp.decided()),
                    nonNull(resp.discussing()),
                    nonNull(resp.actionItems()));
            boolean truncated = bundle.truncatedByTime() || bundle.truncatedByCount() || resp.truncated();
            // 시간은 안 넘었는데 채팅이 길어 잘렸으면 "처음 30분까지" 라고 하지 않게, 시간 제한은 빼고 남겨요
            Integer shownLimit = truncated && !bundle.truncatedByTime() ? null : appliedLimit;
            repo.done(meetingId, json.writeValueAsString(content), resp.model(), truncated, shownLimit);
        } catch (MinutesAiException e) {
            boolean retry = e.retryable() && attempt < MAX_ATTEMPTS;
            repo.fail(meetingId, e.getMessage(), retry);
        } catch (RuntimeException e) {
            log.warn("AI 회의록 작성 실패 (회의 {}): {}", meetingId, e.toString());
            repo.fail(meetingId, MinutesAiClient.FAILED, attempt < MAX_ATTEMPTS);
        }
        emit(m.teamId(), meetingId);
    }

    void sweep() {
        if (!table.ready()) {
            return;
        }
        repo.resetStuck(STUCK_TIMEOUT, MAX_ATTEMPTS);
        for (Long id : repo.dueIds(10)) {
            queue.submit(id, () -> process(id));
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startWorker() {
        if (workerEnabled) {
            queue.every(Duration.ofSeconds(35), Duration.ofMinutes(1), this::sweep);
        }
    }

    // ------------------------------------------------------------------ 내부

    private MeetingInfo requireMeeting(long meetingId, long userId) {
        MeetingInfo m = repo.meeting(meetingId).orElseThrow(() -> ApiException.notFound("회의"));
        teams.requireMember(m.teamId(), userId);
        return m;
    }

    private MinutesView toView(MeetingInfo m, MinutesRow row, int planLimit) {
        String status = row == null ? "NONE" : row.status();
        MinutesContent content = parseContent(row == null ? null : row.summaryJson());
        boolean busy = "PENDING".equals(status) || "RUNNING".equals(status);
        String block = busy ? null : readinessError(m, planLimit);
        boolean canGenerate = !busy && block == null;
        return new MinutesView(
                true,
                status,
                content,
                row != null && row.truncated(),
                row == null ? null : row.limitMinutes(),
                planLimit,
                row == null ? null : row.model(),
                row == null ? null : row.error(),
                row == null ? null : row.updatedAt(),
                canGenerate,
                block,
                waitingParts(m.id()));
    }

    /** 지금 회의록을 만들 수 없으면 그 이유, 가능하면 null */
    private String readinessError(MeetingInfo m, int planLimit) {
        if (m.endedAt() == null) {
            return "회의가 끝나면 AI 회의록을 만들 수 있어요.";
        }
        if (recordings.tableExists()) {
            if (recordings.activeSession(m.id()).isPresent()) {
                return "녹음이 끝난 뒤에 AI 회의록을 만들 수 있어요.";
            }
        }
        boolean waiting = waitingParts(m.id()) > 0;
        // 음성 변환 서버가 꺼져 있으면 끝없이 기다리게 돼서, 조금 기다린 뒤에는 있는 내용으로 만들 수 있게 해요
        if (waiting && m.endedAt().isAfter(OffsetDateTime.now().minus(STT_PATIENCE))) {
            return "음성을 글로 바꾸는 중이에요. 회의가 끝나고 " + STT_PATIENCE.toMinutes()
                    + "분이 지나도 안 끝나면 있는 내용으로 만들 수 있어요.";
        }
        SourceBundle bundle = buildSources(m, planLimit, false);
        if (bundle.textChars() < MIN_TEXT_CHARS) {
            return waiting ? "아직 음성이 글로 바뀌지 않았고, 회의 채팅만으로는 정리할 내용이 충분하지 않아요."
                    : "정리할 음성 기록이나 회의 채팅이 충분하지 않아요.";
        }
        return null;
    }

    /** 아직 글로 바뀌지 않은 녹음 조각 수 */
    private int waitingParts(long meetingId) {
        if (!recordings.tableExists()) {
            return 0;
        }
        return (int) recordings.parts(meetingId).stream()
                .filter(p -> "PENDING".equals(p.status()) || "RUNNING".equals(p.status())).count();
    }

    /**
     * 음성 기록과 회의 채팅을 시간순으로 모으고, 팀 플랜 시간 제한(예: 30분)을 적용해요.
     * 기준 시각은 실제 음성·채팅이 시작된 가장 이른 시각이라 회의 시작 후 한참 뒤 녹음해도 30분을 온전히 정리해요.
     */
    private SourceBundle buildSources(MeetingInfo m, int planLimitMinutes, boolean resolveNames) {
        List<SpokenLine> spoken = readSpokenLines(m.id());
        // 회의가 시작되기 전 채팅은 이 회의 이야기가 아니라서 빼요 (SQL 에서 걸러야 500개 상한을 차지하지 않아요)
        // 하나 더 읽어서, 상한을 넘어 빠진 글이 있는지 알아요
        List<ChatLine> chats = m.roomId() == null ? List.of()
                : repo.chatMessages(m.roomId(), m.startedAt(), MAX_CHAT_MESSAGES + 1);

        OffsetDateTime baseTime = earliestTime(spoken, chats);
        OffsetDateTime cutoff = (planLimitMinutes > 0 && baseTime != null)
                ? baseTime.plusMinutes(planLimitMinutes) : null;

        boolean truncatedByTime = false;
        List<SpokenLine> keptSpoken = new ArrayList<>();
        for (SpokenLine s : spoken) {
            if (cutoff != null && s.at().isAfter(cutoff)) {
                truncatedByTime = true;
            } else {
                keptSpoken.add(s);
            }
        }
        // AI 서버 상한(5000줄)을 넘으면 앞부분만 써요. 시간 제한과는 따로 알려요 (truncatedByTime 은 "시간 제한" 뜻)
        boolean truncatedByCount = keptSpoken.size() > MAX_TRANSCRIPT;
        if (truncatedByCount) {
            keptSpoken = new ArrayList<>(keptSpoken.subList(0, MAX_TRANSCRIPT));
        }
        List<ChatLine> keptChats = new ArrayList<>();
        for (ChatLine c : chats) {
            if (cutoff != null && c.createdAt() != null && c.createdAt().isAfter(cutoff)) {
                truncatedByTime = true;
            } else {
                keptChats.add(c);
            }
        }
        if (keptChats.size() > MAX_CHAT_MESSAGES) {
            truncatedByCount = true;
            keptChats = keptChats.subList(0, MAX_CHAT_MESSAGES);
        }

        int textChars = 0;
        for (SpokenLine s : keptSpoken) {
            textChars += s.text().trim().length();
        }
        for (ChatLine c : keptChats) {
            textChars += c.content().trim().length();
        }
        if (!resolveNames) {
            return new SourceBundle(List.of(), List.of(), truncatedByTime, truncatedByCount, textChars);
        }

        Set<Long> userIds = new LinkedHashSet<>();
        keptSpoken.forEach(s -> userIds.add(s.userId()));
        keptChats.stream().map(ChatLine::senderId).filter(java.util.Objects::nonNull).forEach(userIds::add);
        Map<Long, UserBrief> users = teams.users(m.teamId(), userIds);

        List<TranscriptEntry> transcriptEntries = keptSpoken.stream()
                .map(s -> new TranscriptEntry(
                        nameOf(users.get(s.userId()), "알 수 없음"),
                        formatClock(s.at()),
                        s.text()))
                .toList();
        List<ChatEntry> chatEntries = keptChats.stream()
                .map(c -> new ChatEntry(
                        c.senderId() == null ? "알림" : nameOf(users.get(c.senderId()), "알 수 없음"),
                        formatClock(c.createdAt()),
                        c.content()))
                .toList();
        return new SourceBundle(transcriptEntries, chatEntries, truncatedByTime, truncatedByCount, textChars);
    }

    private List<SpokenLine> readSpokenLines(long meetingId) {
        if (!recordings.tableExists()) {
            return List.of();
        }
        List<Part> parts = recordings.parts(meetingId);
        List<SpokenLine> out = new ArrayList<>();
        for (Part p : parts) {
            if (p.segments() == null) {
                continue;
            }
            List<Segment> segments = json.readValue(p.segments(), new TypeReference<List<Segment>>() {
            });
            for (Segment g : segments) {
                if (g.text() == null || g.text().isBlank()) {
                    continue;
                }
                long atMs = p.offsetMs() + g.startMs();
                out.add(new SpokenLine(p.userId(), p.sessionStartedAt().plus(atMs, ChronoUnit.MILLIS), g.text().trim()));
            }
        }
        out.sort(Comparator.comparing(SpokenLine::at));
        return out;
    }

    private static OffsetDateTime earliestTime(List<SpokenLine> spoken, List<ChatLine> chats) {
        OffsetDateTime min = spoken.isEmpty() ? null : spoken.getFirst().at();
        for (ChatLine c : chats) {
            if (c.createdAt() != null && (min == null || c.createdAt().isBefore(min))) {
                min = c.createdAt();
            }
        }
        return min;
    }

    private List<String> attendeeNames(long teamId, long meetingId) {
        List<Long> ids = repo.attendeeIds(meetingId);
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, UserBrief> users = teams.users(teamId, ids);
        return ids.stream().map(users::get).filter(java.util.Objects::nonNull).map(UserBrief::name)
                .limit(MAX_ATTENDEES).toList();
    }

    private MinutesContent parseContent(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            MinutesContent c = json.readValue(raw, MinutesContent.class);
            return new MinutesContent(c.overview(), nonNull(c.agendas()), nonNull(c.decided()),
                    nonNull(c.discussing()), nonNull(c.actionItems()));
        } catch (RuntimeException e) {
            log.warn("저장된 회의록 JSON 읽기 실패: {}", e.toString());
            return null;
        }
    }

    private void emit(long teamId, long meetingId) {
        for (UserBrief u : teams.members(teamId)) {
            realtime.toUser(u.id(), QUEUE, new MeetingEvent("MINUTES_CHANGED", meetingId, teamId, null, null, null));
        }
    }

    private static String formatClock(OffsetDateTime at) {
        return at == null ? null : at.atZoneSameInstant(SEOUL).format(HH_MM);
    }

    private static String nameOf(UserBrief u, String fallback) {
        return u != null && u.name() != null && !u.name().isBlank() ? u.name() : fallback;
    }

    private static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }
}

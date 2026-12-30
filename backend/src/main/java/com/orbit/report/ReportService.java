package com.orbit.report;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.ai.AiClient;
import com.orbit.chat.ChatService;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.report.ReportDtos.AiCommentRequest;
import com.orbit.report.ReportDtos.AiCommentResult;
import com.orbit.report.ReportDtos.AiInsight;
import com.orbit.report.ReportDtos.AiMember;
import com.orbit.report.ReportDtos.AiNote;
import com.orbit.report.ReportDtos.AiSignal;
import com.orbit.report.ReportDtos.AiTask;
import com.orbit.report.ReportDtos.CompletedTask;
import com.orbit.report.ReportDtos.Content;
import com.orbit.report.ReportDtos.Goal;
import com.orbit.report.ReportDtos.GoalBrief;
import com.orbit.report.ReportDtos.GoalItem;
import com.orbit.report.ReportDtos.GoalStatus;
import com.orbit.report.ReportDtos.Insight;
import com.orbit.report.ReportDtos.InsightKind;
import com.orbit.report.ReportDtos.NextTask;
import com.orbit.report.ReportDtos.NextWeek;
import com.orbit.report.ReportDtos.Period;
import com.orbit.report.ReportDtos.Progress;
import com.orbit.report.ReportDtos.Report;
import com.orbit.report.ReportDtos.ReportListItem;
import com.orbit.report.ReportDtos.StoredReport;
import com.orbit.report.ReportDtos.Summary;
import com.orbit.report.ReportDtos.TaskRow;
import com.orbit.report.ReportSignals.Signal;
import com.orbit.team.TeamAccess;

import tools.jackson.databind.json.JsonMapper;

/**
 * 주간 리포트. 설계: docs/주간리포트.md
 *
 * <ul>
 *   <li>한 주 = 한국 시간 월요일 00:00 ~ 다음 월요일 00:00 전</li>
 *   <li>목표 = 그 주에 마감인 카드. 주가 끝나기 전에 완료했으면 달성(DONE), 마감이 지났으면 못 함(MISSED),
 *       아직 마감 전이면(이번 주 미리 보기) PENDING</li>
 *   <li>밀린 일 = 완료 안 됐고 마감이 지난 카드. 지난 주는 주 끝, 이번 주는 지금 기준. 다음 주로 넘어가요</li>
 *   <li>다음 주에 할 일 = 밀린 일(넘어온 일) + 다음 주에 마감인 미완료 카드</li>
 * </ul>
 *
 * 저장된 리포트(weekly_reports)는 만든 때의 모습 그대로예요. 나중에 카드 이름이 바뀌어도 그대로 보여요.
 * 매주 자동으로 만드는 건 {@link ReportScheduler} 가 {@link #save} 와 {@link #addAiComment} 를 불러요.
 */
@Service
public class ReportService {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 목록에 보여 줄 최대 리포트 수 (약 1년) */
    static final int LIST_MAX = 60;

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    private final ReportRepository repository;
    private final TeamAccess teamAccess;
    private final ChatService chat;
    private final AiClient ai;
    private final JsonMapper json;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean aiComment;

    @Autowired
    public ReportService(ReportRepository repository, TeamAccess teamAccess, ChatService chat, AiClient ai,
                         JsonMapper json, TransactionTemplate tx,
                         @Value("${orbit.report.ai-comment:true}") boolean aiComment) {
        this(repository, teamAccess, chat, ai, json, tx, Clock.system(SEOUL), aiComment);
    }

    /** 테스트용: 시계를 멈춰 둘 수 있어요 */
    ReportService(ReportRepository repository, TeamAccess teamAccess, ChatService chat, AiClient ai,
                  JsonMapper json, TransactionTemplate tx, Clock clock, boolean aiComment) {
        this.repository = repository;
        this.teamAccess = teamAccess;
        this.chat = chat;
        this.ai = ai;
        this.json = json;
        this.tx = tx;
        this.clock = clock;
        this.aiComment = aiComment;
    }

    ZonedDateTime now() {
        return ZonedDateTime.now(clock).withZoneSameInstant(SEOUL);
    }

    // ── 화면이 부르는 것 (팀원만) ───────────────────────────────

    /** 이번 주 지금까지 (저장 안 함) */
    @Transactional(readOnly = true)
    public Report preview(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        ZonedDateTime now = now();
        LocalDate weekStart = weekStartOf(now.toLocalDate());
        Content c = build(teamId, weekStart, now);
        c = c.with(c.summary().withProgressDelta(deltaFromPrevious(teamId, weekStart, c)), null);
        return new Report(null, weekStart, null, true, c);
    }

    /** 저장된 리포트 목록. 최신 주부터 */
    @Transactional(readOnly = true)
    public List<ReportListItem> list(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return repository.list(teamId, LIST_MAX).stream().map(s -> {
            Content c = parse(s);
            return new ReportListItem(s.id(), s.weekStart(), s.createdAt(), c.period(), c.summary(),
                    GoalBrief.of(c.goal()));
        }).toList();
    }

    @Transactional(readOnly = true)
    public Report get(long teamId, long reportId, long userId) {
        teamAccess.requireMember(teamId, userId);
        StoredReport s = repository.find(teamId, reportId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REPORT_NOT_FOUND));
        return new Report(s.id(), s.weekStart(), s.createdAt(), false, parse(s));
    }

    // ── 만들기 (스케줄러·개발용 API 가 불러요) ─────────────────────

    /**
     * 지금 만들어야 할 주: 이번 주 월요일 generateHour 시가 지났으면 지난주. 아직이면 빈 값.
     * 월요일에 서버가 꺼져 있었어도, 그 주 안에 서버를 켜면 만들어요.
     */
    static Optional<LocalDate> weekToGenerate(ZonedDateTime now, int generateHour) {
        LocalDate thisMonday = weekStartOf(now.toLocalDate());
        if (now.isBefore(thisMonday.atTime(generateHour, 0).atZone(SEOUL))) {
            return Optional.empty();
        }
        return Optional.of(thisMonday.minusWeeks(1));
    }

    /** 그 주 리포트가 아직 없는 팀 (그 주가 끝나기 전에 만든 팀, 카드가 있는 팀만) */
    public List<Long> teamsWithoutReport(LocalDate weekStart) {
        return repository.findTeamsWithoutReport(weekStart, startOf(weekStart.plusWeeks(1)));
    }

    /** 리포트를 만들고 AI 한마디까지 채워서 돌려줘요 (개발용 API). 이미 있으면 빈 값 */
    public Optional<Report> generate(long teamId, LocalDate weekStart) {
        return save(teamId, weekStart).map(report -> addAiComment(teamId, report));
    }

    /**
     * 한 팀의 한 주 리포트를 AI 한마디 없이 만들어 저장하고 팀 채팅에 올려요.
     * 이미 있으면(다른 서버가 먼저 만들었으면) 아무것도 안 하고 빈 값을 돌려줘요.
     */
    public Optional<Report> save(long teamId, LocalDate weekStart) {
        LocalDate monday = weekStartOf(weekStart);
        if (repository.exists(teamId, monday)) {
            return Optional.empty();
        }
        Content built = build(teamId, monday, now());
        Content content = built.with(built.summary().withProgressDelta(deltaFromPrevious(teamId, monday, built)), null);
        String contentJson = json.writeValueAsString(content);

        return tx.execute(status -> repository.insert(teamId, monday, contentJson).map(reportId -> {
            long messageId = chat.postReportNotice(teamId, reportId, chatText(content));
            repository.setMessageId(reportId, messageId);
            log.info("주간 리포트를 만들었어요: 팀 {} · {} 주 · 리포트 {}", teamId, monday, reportId);
            return new Report(reportId, monday, OffsetDateTime.now(clock), false, content);
        }));
    }

    /**
     * 저장한 리포트에 AI 한마디를 채워요. 몇 초 걸릴 수 있어서 트랜잭션·서버 잠금 밖에서 불러요.
     * {@link #save} 에 성공한 서버만 부르니 AI 는 리포트마다 한 번이에요.
     */
    public Report addAiComment(long teamId, Report report) {
        Content content = report.content();
        AiNote note = aiNoteFor(teamId, content);
        if (note == null) {
            return report;
        }
        repository.setAiNote(report.id(), note.comment(), json.writeValueAsString(note.insights()));
        return new Report(report.id(), report.weekStart(), report.createdAt(), false, content.withAi(note));
    }

    // ── 계산 ─────────────────────────────────────────

    /** 그 날짜가 속한 주의 월요일 */
    static LocalDate weekStartOf(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /**
     * 한 주 리포트 내용을 계산해요 (저장은 안 해요). progressDelta, aiComment 는 비어 있어요.
     * @param weekStart 그 주 월요일
     * @param now       지금 (한국 시간). 이번 주면 "지금까지", 지난 주면 그 주 전체를 봐요
     */
    Content build(long teamId, LocalDate weekStart, ZonedDateTime now) {
        LocalDate nextMonday = weekStart.plusWeeks(1);
        OffsetDateTime from = startOf(weekStart);
        OffsetDateTime to = startOf(nextMonday);
        OffsetDateTime nextTo = startOf(nextMonday.plusWeeks(1));
        LocalDate today = now.toLocalDate();

        // 밀린 일을 따지는 기준: 이번 주면 지금, 지난 주면 그 주 끝
        boolean ongoing = now.toOffsetDateTime().isBefore(to);
        OffsetDateTime overdueBefore = ongoing ? now.toOffsetDateTime() : to;
        LocalDate overdueAsOf = ongoing ? today : nextMonday;

        Goal goal = goal(repository.findDueBetween(teamId, from, to), to, today);

        List<CompletedTask> completed = repository.findCompletedBetween(teamId, from, to).stream()
                .map(t -> new CompletedTask(t.id(), t.number(), t.title(), t.assigneeId(), t.assigneeName(),
                        t.completedAt()))
                .toList();

        List<TaskRow> carried = repository.findOpenDueBefore(teamId, overdueBefore);
        List<NextTask> nextItems = new ArrayList<>();
        for (TaskRow t : carried) {
            nextItems.add(new NextTask(t.id(), t.number(), t.title(), t.assigneeId(), t.assigneeName(), t.dueDate(),
                    true, (int) ChronoUnit.DAYS.between(t.dueDate(), overdueAsOf)));
        }
        for (TaskRow t : repository.findOpenDueBetween(teamId, to, nextTo)) {
            nextItems.add(new NextTask(t.id(), t.number(), t.title(), t.assigneeId(), t.assigneeName(), t.dueDate(),
                    false, null));
        }

        int[] progress = repository.countProgress(teamId);
        Summary summary = new Summary(completed.size(), repository.countCreatedBetween(teamId, from, to),
                carried.size(), Progress.of(progress[0], progress[1]), null);

        return new Content(ReportDtos.CONTENT_VERSION,
                new Period(weekStart, nextMonday.minusDays(1)),
                summary,
                goal,
                completed,
                new NextWeek(new Period(nextMonday, nextMonday.plusDays(6)), List.copyOf(nextItems)),
                repository.memberStats(teamId, from, to),
                null, List.of());
    }

    /** 목표: 그 주에 마감인 카드마다 달성 / 못 함 / 마감 전 */
    static Goal goal(List<TaskRow> dueThisWeek, OffsetDateTime weekEnd, LocalDate today) {
        List<GoalItem> items = dueThisWeek.stream().map(t -> {
            GoalStatus status = status(t, weekEnd, today);
            return new GoalItem(t.id(), t.number(), t.title(), t.assigneeId(), t.assigneeName(), t.dueDate(),
                    status, status == GoalStatus.DONE ? t.completedAt() : null);
        }).toList();
        int done = (int) items.stream().filter(i -> i.status() == GoalStatus.DONE).count();
        int pending = (int) items.stream().filter(i -> i.status() == GoalStatus.PENDING).count();
        Integer percent = items.isEmpty() ? null : (int) Math.round(done * 100.0 / items.size());
        return new Goal(items.size(), done, pending, percent, items);
    }

    static GoalStatus status(TaskRow t, OffsetDateTime weekEnd, LocalDate today) {
        if (t.done() && t.completedAt() != null && t.completedAt().isBefore(weekEnd)) {
            return GoalStatus.DONE;
        }
        // 마감일 밤 23:59:59 까지는 아직 할 수 있어요
        return t.dueDate().isBefore(today) ? GoalStatus.MISSED : GoalStatus.PENDING;
    }

    /** 지난주 저장된 리포트 대비 진행률 변화 (%p). 지난주 리포트가 없으면 null */
    private Integer deltaFromPrevious(long teamId, LocalDate weekStart, Content current) {
        return repository.findByWeek(teamId, weekStart.minusWeeks(1))
                .map(prev -> current.summary().progress().percent() - parse(prev).summary().progress().percent())
                .orElse(null);
    }

    private Content parse(StoredReport s) {
        return json.readValue(s.contentJson(), Content.class);
    }

    // ── 채팅 · AI ─────────────────────────────────────────

    /** 2026-11-16 → 11월 3주차 (화면의 weekLabel 과 같아요) */
    static String weekLabel(LocalDate monday) {
        return "%d월 %d주차".formatted(monday.getMonthValue(), (monday.getDayOfMonth() + 6) / 7);
    }

    /** 팀 채팅에 올릴 한 줄. 예: 📊 11월 3주차 주간 리포트 · 목표 5/7 달성 · 완료 8 · 넘어온 일 2 */
    static String chatText(Content c) {
        StringBuilder sb = new StringBuilder("📊 ").append(weekLabel(c.period().start())).append(" 주간 리포트");
        Goal g = c.goal();
        sb.append(g.total() == 0 ? " · 목표 없음" : " · 목표 %d/%d 달성".formatted(g.done(), g.total()));
        sb.append(" · 완료 ").append(c.summary().done());
        if (c.summary().overdue() > 0) {
            sb.append(" · 넘어온 일 ").append(c.summary().overdue());
        }
        return sb.toString();
    }

    /** AI 한마디. AI 서버가 꺼져 있거나 실패하면 null (리포트는 그대로 만들어요) */
    private AiNote aiNoteFor(long teamId, Content c) {
        if (!aiComment) {
            return null;
        }
        try {
            List<Signal> signals = signals(teamId, c);
            AiCommentResult result = ai.reportComment(
                    toAiRequest(repository.teamName(teamId).orElse(null), c, signals));
            if (result == null || result.comment() == null || result.comment().isBlank()) {
                return null;
            }
            return new AiNote(result.comment(), insights(result.insights(), signals));
        } catch (RuntimeException e) {
            log.warn("주간 리포트 AI 한마디를 받지 못했어요 (한마디 없이 만들어요): {}", e.getMessage());
            return null;
        }
    }

    /** 이 리포트에서 짚을 만한 것을 규칙으로 찾아요 (밀린 선행 작업, 한 사람에게 몰린 마감, 오래 기다리는 검토 …) */
    List<Signal> signals(long teamId, Content c) {
        LocalDate nextMonday = c.nextWeek().period().start();
        OffsetDateTime end = startOf(nextMonday);
        ReportSignals.Facts facts = new ReportSignals.Facts(
                repository.findBlockers(teamId, end),
                repository.findWaitingReviews(teamId, end.minusDays(ReportSignals.REVIEW_WAIT_DAYS)),
                repository.findEndingMilestones(teamId, nextMonday, c.nextWeek().period().end()),
                repository.findOpenTopics(teamId, startOf(c.period().start()), end));
        return ReportSignals.find(c.nextWeek().items(), c.members().size(), facts, nextMonday);
    }

    /** 화면에 보여 줄 만큼만: 짚은 것 최대 수 */
    static final int MAX_INSIGHTS = 6;

    /** AI 가 쓴 것 중 근거(우리가 준 신호)가 있는 것만 남기고, 근거 카드·회의를 붙여요. 모르는 종류와 빈 글은 버려요 */
    static List<Insight> insights(List<AiInsight> written, List<Signal> signals) {
        if (written == null) {
            return List.of();
        }
        List<Insight> out = new ArrayList<>();
        for (AiInsight w : written) {
            InsightKind kind = Arrays.stream(InsightKind.values()).filter(k -> k.name().equals(w.kind()))
                    .findFirst().orElse(null);
            List<Signal> basis = w.signals() == null ? List.of()
                    : signals.stream().filter(s -> w.signals().contains(s.id())).toList();
            if (kind == null || w.text() == null || w.text().isBlank() || basis.isEmpty()) {
                continue;
            }
            Signal meeting = basis.stream().filter(s -> s.meetingId() != null).findFirst().orElse(null);
            out.add(new Insight(kind, w.text().strip(),
                    basis.stream().flatMap(s -> s.cards().stream()).distinct().limit(ReportSignals.MAX_CARDS).toList(),
                    meeting == null ? null : meeting.meetingId(), meeting == null ? null : meeting.meetingTitle(),
                    basis.stream().map(Signal::action).filter(Objects::nonNull).findFirst().orElse(null)));
            if (out.size() == MAX_INSIGHTS) {
                break;
            }
        }
        // 위험 → 제안 → 회의 안건 순으로
        out.sort(Comparator.comparing(Insight::kind));
        return List.copyOf(out);
    }

    /** AI 서버 ReportCommentRequest 의 목록 상한 (ai-server/app/schemas.py). 넘으면 422 라서 여기서 잘라요 */
    static final int AI_MAX_TASKS = 200;
    static final int AI_MAX_MEMBERS = 100;

    static AiCommentRequest toAiRequest(String teamName, Content c, List<Signal> signals) {
        Goal g = c.goal();
        return new AiCommentRequest(teamName, c.period().start(), c.period().end(),
                g.total(), g.done(), g.percent(),
                c.summary().progress().percent(), c.summary().progressDelta(),
                g.items().stream().limit(AI_MAX_TASKS)
                        .map(i -> new AiTask(i.title(), i.assigneeName(), i.status().name(), i.dueDate(), null))
                        .toList(),
                c.completed().stream().limit(AI_MAX_TASKS)
                        .map(t -> new AiTask(t.title(), t.assigneeName(), null, null, null)).toList(),
                c.nextWeek().items().stream().filter(NextTask::carriedOver).limit(AI_MAX_TASKS)
                        .map(t -> new AiTask(t.title(), t.assigneeName(), null, t.dueDate(), t.daysOverdue())).toList(),
                c.nextWeek().items().stream().filter(t -> !t.carriedOver()).limit(AI_MAX_TASKS)
                        .map(t -> new AiTask(t.title(), t.assigneeName(), null, t.dueDate(), null)).toList(),
                c.members().stream().limit(AI_MAX_MEMBERS)
                        .map(m -> new AiMember(m.name(), m.done(), m.uploads())).toList(),
                signals.stream().map(s -> new AiSignal(s.id(), s.text())).toList());
    }

    private static OffsetDateTime startOf(LocalDate date) {
        return date.atStartOfDay(SEOUL).toOffsetDateTime();
    }
}

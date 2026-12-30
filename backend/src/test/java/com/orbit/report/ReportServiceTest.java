package com.orbit.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.ai.AiClient;
import com.orbit.chat.ChatService;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.report.ReportDtos.Content;
import com.orbit.report.ReportDtos.Goal;
import com.orbit.report.ReportDtos.GoalItem;
import com.orbit.report.ReportDtos.GoalStatus;
import com.orbit.report.ReportDtos.NextTask;
import com.orbit.report.ReportDtos.Report;
import com.orbit.report.ReportDtos.StoredReport;
import com.orbit.report.ReportDtos.TaskRow;
import com.orbit.team.TeamAccess;

import tools.jackson.databind.json.JsonMapper;

/** 주간 리포트 계산 규칙 (DB 없이 돌아가요) */
class ReportServiceTest {

    static final long TEAM = 1L, ME = 10L;

    ReportRepository repo;
    TeamAccess teamAccess;
    ChatService chat;
    AiClient ai;
    TransactionTemplate tx;
    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repo = mock(ReportRepository.class);
        teamAccess = mock(TeamAccess.class);
        chat = mock(ChatService.class);
        ai = mock(AiClient.class);
        tx = mock(TransactionTemplate.class);
        // 트랜잭션 안의 일을 바로 실행
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<Object>) inv.getArgument(0)).doInTransaction(null));
        when(repo.countProgress(TEAM)).thenReturn(new int[] {10, 4});
        when(repo.teamName(TEAM)).thenReturn(Optional.of("오르빗"));
    }

    /** 2026년 11월 어느 날 hour 시 (한국 시간) */
    static ZonedDateTime at(int month, int day, int hour) {
        return LocalDateTime.of(2026, month, day, hour, 0).atZone(ReportService.SEOUL);
    }

    static OffsetDateTime kst(int month, int day, int hour) {
        return at(month, day, hour).toOffsetDateTime();
    }

    ReportService serviceAt(ZonedDateTime now) {
        return new ReportService(repo, teamAccess, chat, ai, json, tx, Clock.fixed(now.toInstant(), ReportService.SEOUL),
                true);
    }

    static TaskRow card(long id, LocalDate due, boolean done, OffsetDateTime completedAt) {
        return new TaskRow(id, (int) id, "카드 " + id, ME, "나", due, done, completedAt);
    }

    static LocalDate nov(int day) {
        return LocalDate.of(2026, 11, day);
    }

    // ── 한 주 ─────────────────────────────────────────

    @Test
    void 한_주는_월요일부터_일요일까지() {
        assertThat(ReportService.weekStartOf(nov(25))).isEqualTo(nov(23)); // 수 → 월
        assertThat(ReportService.weekStartOf(nov(23))).isEqualTo(nov(23)); // 월 → 그날
        assertThat(ReportService.weekStartOf(nov(29))).isEqualTo(nov(23)); // 일 → 그 주 월
        assertThat(ReportService.weekStartOf(nov(30))).isEqualTo(nov(30)); // 다음 월
    }

    @Test
    void 미리_보기는_이번_주_월요일_0시부터_다음_월요일_0시_전까지_본다() {
        Report r = serviceAt(at(11, 25, 10)).preview(TEAM, ME);

        assertThat(r.preview()).isTrue();
        assertThat(r.id()).isNull();
        assertThat(r.weekStart()).isEqualTo(nov(23));
        assertThat(r.content().period().start()).isEqualTo(nov(23));
        assertThat(r.content().period().end()).isEqualTo(nov(29));
        assertThat(r.content().nextWeek().period().start()).isEqualTo(nov(30));
        assertThat(r.content().nextWeek().period().end()).isEqualTo(LocalDate.of(2026, 12, 6));

        verify(repo).findDueBetween(TEAM, kst(11, 23, 0), kst(11, 30, 0));
        verify(repo).findCompletedBetween(TEAM, kst(11, 23, 0), kst(11, 30, 0));
        verify(repo).findOpenDueBetween(TEAM, kst(11, 30, 0), kst(12, 7, 0));
        // 이번 주는 "지금" 기준으로 밀린 일을 봐요
        verify(repo).findOpenDueBefore(TEAM, kst(11, 25, 10));
    }

    @Test
    void 팀원이_아니면_볼_수_없다() {
        doThrow(new BusinessException(ErrorCode.NOT_TEAM_MEMBER)).when(teamAccess).requireMember(TEAM, ME);

        assertThatThrownBy(() -> serviceAt(at(11, 25, 10)).preview(TEAM, ME))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.NOT_TEAM_MEMBER);
        verify(repo, never()).findDueBetween(anyLong(), any(), any());
    }

    // ── 목표 ─────────────────────────────────────────

    @Test
    void 목표는_달성_못함_마감전으로_나눈다() {
        // 오늘 11/25(수). 이번 주 마감인 카드 4장
        when(repo.findDueBetween(eq(TEAM), any(), any())).thenReturn(List.of(
                card(1, nov(24), true, kst(11, 24, 15)), // 끝냄 → 달성
                card(2, nov(24), false, null),           // 어제 마감, 못 끝냄 → 못 함
                card(3, nov(25), false, null),           // 오늘 마감 → 아직 할 수 있어요
                card(4, nov(27), false, null)));         // 금요일 마감 → 마감 전

        Goal goal = serviceAt(at(11, 25, 10)).preview(TEAM, ME).content().goal();

        assertThat(goal.items()).extracting(GoalItem::status).containsExactly(
                GoalStatus.DONE, GoalStatus.MISSED, GoalStatus.PENDING, GoalStatus.PENDING);
        assertThat(goal.total()).isEqualTo(4);
        assertThat(goal.done()).isEqualTo(1);
        assertThat(goal.pending()).isEqualTo(2);
        assertThat(goal.percent()).isEqualTo(25);
        assertThat(goal.items().get(0).completedAt()).isEqualTo(kst(11, 24, 15));
        assertThat(goal.items().get(1).completedAt()).isNull();
    }

    @Test
    void 지난_주는_주가_끝난_뒤에_끝낸_카드를_못_함으로_센다() {
        OffsetDateTime weekEnd = kst(11, 30, 0);
        Goal goal = ReportService.goal(List.of(
                card(1, nov(26), true, kst(11, 29, 23)),   // 일요일 밤에 끝냄 → 달성
                card(2, nov(26), true, kst(11, 30, 10)),   // 주가 끝난 뒤(월요일)에 끝냄 → 못 함
                card(3, nov(28), false, null)),            // 안 끝냄 → 못 함
                weekEnd, LocalDate.of(2026, 12, 1));

        assertThat(goal.items()).extracting(GoalItem::status)
                .containsExactly(GoalStatus.DONE, GoalStatus.MISSED, GoalStatus.MISSED);
        assertThat(goal.pending()).isZero();
        assertThat(goal.percent()).isEqualTo(33);
    }

    @Test
    void 완료_칸에서_다시_뺀_카드는_달성이_아니다() {
        // completed_at 이 남아 있어도 지금 완료 칸이 아니면 달성 아님
        GoalStatus s = ReportService.status(card(1, nov(24), false, kst(11, 24, 9)), kst(11, 30, 0), nov(25));
        assertThat(s).isEqualTo(GoalStatus.MISSED);
    }

    @Test
    void 이번_주에_마감인_카드가_없으면_목표가_없다() {
        Goal goal = ReportService.goal(List.of(), kst(11, 30, 0), nov(25));

        assertThat(goal.total()).isZero();
        assertThat(goal.percent()).isNull();
        assertThat(goal.items()).isEmpty();
    }

    // ── 다음 주에 할 일 ─────────────────────────────────

    @Test
    void 다음_주에_할_일은_넘어온_일_먼저_그다음_다음_주_마감() {
        when(repo.findOpenDueBefore(eq(TEAM), any())).thenReturn(List.of(card(9, nov(19), false, null)));
        when(repo.findOpenDueBetween(eq(TEAM), any(), any())).thenReturn(List.of(
                card(30, LocalDate.of(2026, 12, 1), false, null)));

        Content c = serviceAt(at(11, 25, 10)).preview(TEAM, ME).content();

        assertThat(c.nextWeek().items()).extracting(NextTask::taskId, NextTask::carriedOver, NextTask::daysOverdue)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(9L, true, 6),     // 11/19 마감 → 오늘(11/25) 기준 6일 지남
                        org.assertj.core.groups.Tuple.tuple(30L, false, null));
        assertThat(c.summary().overdue()).isEqualTo(1);
    }

    @Test
    void 지난_주_리포트의_밀린_일은_주_끝_기준으로_센다() {
        when(repo.findOpenDueBefore(eq(TEAM), any())).thenReturn(List.of(card(9, nov(26), false, null)));

        // 12/1(화)에 지난주(11/23~29) 리포트를 계산
        Content c = serviceAt(at(12, 1, 9)).build(TEAM, nov(23), at(12, 1, 9));

        verify(repo).findOpenDueBefore(TEAM, kst(11, 30, 0));
        // 11/26 마감 → 다음 주 월요일(11/30) 기준 4일 지남
        assertThat(c.nextWeek().items().getFirst().daysOverdue()).isEqualTo(4);
    }

    // ── 요약 ─────────────────────────────────────────

    @Test
    void 요약은_완료_새로_생긴_밀린_진행률을_센다() {
        when(repo.findCompletedBetween(eq(TEAM), any(), any())).thenReturn(List.of(
                card(1, null, true, kst(11, 23, 11)), card(2, null, true, kst(11, 24, 18))));
        when(repo.countCreatedBetween(eq(TEAM), any(), any())).thenReturn(3);

        Content c = serviceAt(at(11, 25, 10)).preview(TEAM, ME).content();

        assertThat(c.summary().done()).isEqualTo(2);
        assertThat(c.summary().created()).isEqualTo(3);
        assertThat(c.summary().overdue()).isZero();
        assertThat(c.summary().progress()).isEqualTo(new ReportDtos.Progress(10, 4, 40));
        assertThat(c.summary().progressDelta()).isNull();
        assertThat(c.completed()).extracting(ReportDtos.CompletedTask::taskId).containsExactly(1L, 2L);
        assertThat(c.version()).isEqualTo(ReportDtos.CONTENT_VERSION);
    }

    // ── 저장 · 채팅 · AI (2·3·5단계) ─────────────────────────

    /** 지난주(11/16~22) 목표 2개 중 1개 달성, 넘어온 일 1개인 팀 */
    void lastWeekWithOneMissed() {
        when(repo.findDueBetween(eq(TEAM), any(), any())).thenReturn(List.of(
                card(1, nov(18), true, kst(11, 18, 15)), card(2, nov(20), false, null)));
        when(repo.findCompletedBetween(eq(TEAM), any(), any())).thenReturn(List.of(card(1, nov(18), true, kst(11, 18, 15))));
        when(repo.findOpenDueBefore(eq(TEAM), any())).thenReturn(List.of(card(2, nov(20), false, null)));
    }

    @Test
    void 만들면_저장하고_팀_채팅에_올리고_메시지를_연결한다() {
        lastWeekWithOneMissed();
        when(ai.reportComment(any())).thenReturn(new ReportDtos.AiCommentResult("목표 2개 중 1개를 끝냈어요.", null));
        when(repo.insert(eq(TEAM), eq(nov(16)), any())).thenReturn(Optional.of(7L));
        when(chat.postReportNotice(eq(TEAM), eq(7L), any())).thenReturn(99L);

        Report r = serviceAt(at(11, 23, 9)).generate(TEAM, nov(16)).orElseThrow();

        assertThat(r.id()).isEqualTo(7L);
        assertThat(r.preview()).isFalse();
        assertThat(r.content().aiComment()).isEqualTo("목표 2개 중 1개를 끝냈어요.");
        verify(chat).postReportNotice(TEAM, 7L, "📊 11월 3주차 주간 리포트 · 목표 1/2 달성 · 완료 1 · 넘어온 일 1");
        verify(repo).setMessageId(7L, 99L);

        // 한마디 없이 먼저 저장하고, 받은 한마디는 따로 채워요
        verify(repo).setAiNote(7L, "목표 2개 중 1개를 끝냈어요.", "[]");
        // 저장한 JSON 을 다시 읽으면 같은 내용이에요 (시각은 UTC 로 읽혀서, 같은 순간인지로 비교해요)
        ArgumentCaptor<String> saved = ArgumentCaptor.forClass(String.class);
        verify(repo).insert(eq(TEAM), eq(nov(16)), saved.capture());
        assertThat(json.readValue(saved.getValue(), ReportDtos.Content.class))
                .usingRecursiveComparison()
                .withComparatorForType(java.util.Comparator.comparing(OffsetDateTime::toInstant), OffsetDateTime.class)
                .isEqualTo(r.content().with(r.content().summary(), null));
    }

    @Test
    void AI_서버가_꺼져_있어도_한마디_없이_만든다() {
        lastWeekWithOneMissed();
        when(ai.reportComment(any())).thenThrow(new BusinessException(ErrorCode.AI_SERVER_UNAVAILABLE));
        when(repo.insert(eq(TEAM), eq(nov(16)), any())).thenReturn(Optional.of(7L));

        Report r = serviceAt(at(11, 23, 9)).generate(TEAM, nov(16)).orElseThrow();

        assertThat(r.content().aiComment()).isNull();
        verify(chat).postReportNotice(eq(TEAM), eq(7L), any());
    }

    @Test
    void 이미_있으면_만들지도_올리지도_않는다() {
        when(repo.exists(TEAM, nov(16))).thenReturn(true);

        assertThat(serviceAt(at(11, 23, 9)).generate(TEAM, nov(16))).isEmpty();
        verify(repo, never()).insert(anyLong(), any(), any());
        verify(ai, never()).reportComment(any());
        verify(chat, never()).postReportNotice(anyLong(), anyLong(), any());
    }

    @Test
    void 다른_서버가_먼저_저장했으면_채팅에_올리지_않는다() {
        // exists 확인 뒤, insert 하기 전에 다른 서버가 먼저 저장한 경우
        when(repo.insert(eq(TEAM), eq(nov(16)), any())).thenReturn(Optional.empty());

        assertThat(serviceAt(at(11, 23, 9)).generate(TEAM, nov(16))).isEmpty();
        verify(chat, never()).postReportNotice(anyLong(), anyLong(), any());
        verify(ai, never()).reportComment(any()); // 저장에 성공한 서버만 AI 를 불러요
    }

    @Test
    void 진행률_변화는_지난주_리포트와_비교한다() throws Exception {
        // 지난주(11/9) 리포트의 진행률 30%, 지금 40% → +10
        ReportDtos.Content prev = serviceAt(at(11, 16, 9)).build(TEAM, nov(9), at(11, 16, 9));
        prev = prev.with(new ReportDtos.Summary(0, 0, 0, new ReportDtos.Progress(10, 3, 30), null), null);
        when(repo.findByWeek(TEAM, nov(9))).thenReturn(Optional.of(
                new StoredReport(5L, nov(9), kst(11, 16, 9), json.writeValueAsString(prev))));
        when(repo.insert(eq(TEAM), eq(nov(16)), any())).thenReturn(Optional.of(7L));

        Report r = serviceAt(at(11, 23, 9)).generate(TEAM, nov(16)).orElseThrow();

        assertThat(r.content().summary().progressDelta()).isEqualTo(10);
    }

    @Test
    void 자동_만들기는_월요일_9시부터_지난주를_만든다() {
        assertThat(ReportService.weekToGenerate(at(11, 23, 8), 9)).isEmpty();               // 월 8시: 아직
        assertThat(ReportService.weekToGenerate(at(11, 23, 9), 9)).contains(nov(16));       // 월 9시: 지난주
        assertThat(ReportService.weekToGenerate(at(11, 25, 14), 9)).contains(nov(16));      // 수요일에 켜도 지난주
        assertThat(ReportService.weekToGenerate(at(11, 29, 23), 9)).contains(nov(16));      // 일요일 밤까지
    }

    @Test
    void 남의_팀_리포트는_찾을_수_없다() {
        when(repo.find(TEAM, 5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> serviceAt(at(11, 25, 10)).get(TEAM, 5L, ME))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.REPORT_NOT_FOUND);
    }

    @Test
    void 채팅_문구는_주차와_목표와_완료를_보여_준다() {
        assertThat(ReportService.weekLabel(nov(2))).isEqualTo("11월 1주차");
        assertThat(ReportService.weekLabel(nov(30))).isEqualTo("11월 5주차");
        assertThat(ReportService.weekLabel(LocalDate.of(2026, 12, 7))).isEqualTo("12월 1주차");

        ReportDtos.Content empty = serviceAt(at(11, 25, 10)).build(TEAM, nov(16), at(11, 25, 10));
        assertThat(ReportService.chatText(empty)).isEqualTo("📊 11월 3주차 주간 리포트 · 목표 없음 · 완료 0");
    }

    @Test
    void 예전_리포트_JSON에_chats가_남아_있어도_문제없이_읽는다() {
        String legacy = """
                {
                  "version": 1,
                  "period": {"start": "2026-11-16", "end": "2026-11-22"},
                  "summary": {"done": 1, "created": 1, "overdue": 0, "progress": {"total": 2, "done": 1, "percent": 50}, "progressDelta": null},
                  "goal": {"total": 0, "done": 0, "pending": 0, "percent": null, "items": []},
                  "completed": [],
                  "nextWeek": {"period": {"start": "2026-11-23", "end": "2026-11-29"}, "items": []},
                  "members": [{"userId": 3, "name": "김오빗", "done": 3, "chats": 41, "uploads": 2}],
                  "aiComment": null
                }
                """;
        when(repo.find(TEAM, 5L)).thenReturn(Optional.of(new StoredReport(5L, nov(16), kst(11, 23, 9), legacy)));

        Report r = serviceAt(at(11, 25, 10)).get(TEAM, 5L, ME);

        assertThat(r.content().insights()).isEmpty(); // 예전 리포트에는 없어요
        assertThat(r.content().members()).containsExactly(new ReportDtos.MemberStat(3L, "김오빗", 3, 2));
        assertThat(ReportService.toAiRequest("오르빗", r.content(), List.of()).members())
                .containsExactly(new ReportDtos.AiMember("김오빗", 3, 2));
    }

    @Test
    void AI_한마디_요청은_AI_서버_목록_상한에_맞춰_자른다() {
        var period = new ReportDtos.Period(nov(16), nov(22));
        var goalItems = java.util.stream.IntStream.range(0, 250).mapToObj(i -> new GoalItem(null, i, "목표" + i, null,
                null, nov(17), GoalStatus.DONE, null)).toList();
        var completed = java.util.stream.IntStream.range(0, 250).mapToObj(i -> new ReportDtos.CompletedTask(null, i,
                "완료" + i, null, null, null)).toList();
        // 넘어온 일 아닌 것 50개가 앞에 있어도, 넘어온 일은 filter 뒤에 200개까지 남아야 해요
        var next = new java.util.ArrayList<NextTask>();
        for (int i = 0; i < 50; i++) {
            next.add(new NextTask(null, i, "다음" + i, null, null, nov(24), false, null));
        }
        for (int i = 0; i < 250; i++) {
            next.add(new NextTask(null, 100 + i, "넘어옴" + i, null, null, nov(10), true, 3));
        }
        for (int i = 0; i < 250; i++) {
            next.add(new NextTask(null, 400 + i, "다음주" + i, null, null, nov(25), false, null));
        }
        var members = java.util.stream.IntStream.range(0, 130)
                .mapToObj(i -> new ReportDtos.MemberStat((long) i, "팀원" + i, 1, 0)).toList();
        Content content = new Content(1, period, new ReportDtos.Summary(0, 0, 0, ReportDtos.Progress.of(0, 0), null),
                new Goal(250, 250, 0, 100, goalItems), completed,
                new ReportDtos.NextWeek(new ReportDtos.Period(nov(23), nov(29)), next), members, null, null);

        var req = ReportService.toAiRequest("오르빗", content, List.of());

        assertThat(req.goals()).hasSize(200);
        assertThat(req.completed()).hasSize(200);
        assertThat(req.carriedOver()).hasSize(200).allSatisfy(t -> assertThat(t.title()).startsWith("넘어옴"));
        assertThat(req.nextWeek()).hasSize(200);
        assertThat(req.members()).hasSize(100);
    }

    // ── 신호와 짚은 것 ─────────────────────────────────

    static ReportDtos.CardRef ref(long id) {
        return new ReportDtos.CardRef(id, (int) id, "카드 " + id);
    }

    static NextTask next(long id, Long assignee) {
        return new NextTask(id, (int) id, "카드 " + id, assignee, assignee == null ? null : "팀원" + assignee, nov(25), false, null);
    }

    static final ReportSignals.Facts NOTHING = new ReportSignals.Facts(List.of(), List.of(), List.of(), List.of());

    @Test
    void 마감이_한_사람에게_몰리면_신호가_되고_담당자를_바꿀_수_있다() {
        List<NextTask> items = List.of(next(1, 1L), next(2, 1L), next(3, 1L), next(4, 1L), next(5, 2L), next(6, 2L));

        var signals = ReportSignals.find(items, 3, NOTHING, nov(23));

        assertThat(signals).hasSize(1);
        assertThat(signals.getFirst().text()).contains("6개 중 4개", "팀원1");
        assertThat(signals.getFirst().action()).isEqualTo("ASSIGN");
        assertThat(signals.getFirst().cards()).extracting(ReportDtos.CardRef::taskId).containsExactly(1L, 2L, 3L, 4L);
        // 혼자 쓰는 팀이거나 딱 절반이면 몰린 게 아니에요
        assertThat(ReportSignals.find(items, 1, NOTHING, nov(23))).isEmpty();
        assertThat(ReportSignals.find(items.subList(1, 6), 3, NOTHING, nov(23))).hasSize(1);
        assertThat(ReportSignals.find(items.subList(2, 6), 3, NOTHING, nov(23))).isEmpty();
    }

    @Test
    void 밀린_선행_작업과_기다리는_검토와_마일스톤과_회의도_신호가_된다() {
        var facts = new ReportSignals.Facts(
                List.of(new ReportSignals.Blocker(ref(1), nov(18), List.of(ref(2), ref(3), ref(4)))),
                List.of(new ReportSignals.Waiting(ref(5), nov(17))),
                List.of(new ReportSignals.Milestone("기획안", nov(27), List.of(ref(6)))),
                List.of(new ReportSignals.OpenTopic(77L, "정기 회의", "발표 순서")));

        var signals = ReportSignals.find(List.of(next(8, null)), 3, facts, nov(23));

        assertThat(signals).extracting(ReportSignals.Signal::id).containsExactly("S1", "S2", "S3", "S4", "S5");
        assertThat(signals.get(0).text()).contains("마감을 5일 넘겼고", "3개");
        assertThat(signals.get(0).cards()).hasSize(4);
        assertThat(signals.get(1).text()).contains("담당자가 없는");
        assertThat(signals.get(2).text()).contains("기획안");
        assertThat(signals.get(3).text()).contains("6일");
        assertThat(signals.get(4).meetingId()).isEqualTo(77L);
    }

    @Test
    void AI_가_쓴_것_중_근거가_있는_것만_남긴다() {
        var signals = ReportSignals.find(List.of(next(1, null)), 3, new ReportSignals.Facts(
                List.of(new ReportSignals.Blocker(ref(2), nov(18), List.of(ref(3)))), List.of(), List.of(), List.of()), nov(23));

        var kept = ReportService.insights(List.of(
                new ReportDtos.AiInsight("AGENDA", "담당을 정해요", List.of("S2")),
                new ReportDtos.AiInsight("RISK", " 뒤의 일이 못 시작해요 ", List.of("S1", "S99")),
                new ReportDtos.AiInsight("RISK", "근거 없는 말", List.of("S99")),
                new ReportDtos.AiInsight("RISK", "근거를 안 댄 말", null),
                new ReportDtos.AiInsight("RANK", "모르는 종류", List.of("S1")),
                new ReportDtos.AiInsight("SUGGEST", "  ", List.of("S1"))), signals);

        assertThat(kept).extracting(ReportDtos.Insight::text).containsExactly("뒤의 일이 못 시작해요", "담당을 정해요");
        assertThat(kept.get(0).cards()).containsExactly(ref(2), ref(3));
        assertThat(kept.get(0).action()).isNull();
        assertThat(kept.get(1).action()).isEqualTo("ASSIGN");
    }
}

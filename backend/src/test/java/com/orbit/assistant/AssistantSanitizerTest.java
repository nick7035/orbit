package com.orbit.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/** AI 가 준 제안을 다시 검사하는 규칙 (서버 없이) */
class AssistantSanitizerTest {

    /** 2026-12-02 (수) 14:05 서울 */
    static final ZonedDateTime NOW = ZonedDateTime.parse("2026-12-02T14:05:00+09:00[Asia/Seoul]");

    static AssistantDtos.AiAction event(String title, String start, String end, boolean allDay) {
        return new AssistantDtos.AiAction("CREATE_EVENT", title, start, end, allDay, "도서관", "메모");
    }

    static AssistantDtos.AiAction meeting(String title, String start) {
        return new AssistantDtos.AiAction("CREATE_MEETING", title, start, "2026-12-03T10:00", false, "어딘가", "무시돼요");
    }

    static AssistantDtos.ChatResponse run(String reply, AssistantDtos.AiAction... actions) {
        return AssistantSanitizer.sanitize(new AssistantDtos.AiResult(reply, Arrays.asList(actions), false), NOW, true, true);
    }

    @Test
    void 모르는_종류는_버리고_답은_살려요() {
        var bad = new AssistantDtos.AiAction("UPDATE_EVENT", "고치기", "2026-12-03T09:00", null, false, null, null);

        var out = run("그건 못 해요", bad, event("자료조사", "2026-12-03", null, true));

        assertThat(out.reply()).isEqualTo("그건 못 해요");
        assertThat(out.actions()).hasSize(1);
        assertThat(out.actions().get(0).kind()).isEqualTo("CREATE_EVENT");
    }

    @Test
    void 끝이_시작보다_이르면_그_제안만_버려요() {
        var out = run("네", event("거꾸로", "2026-12-03T10:00", "2026-12-03T09:00", false), event("정상", "2026-12-03T10:00", "2026-12-03T11:00", false));

        assertThat(out.actions()).extracting(AssistantDtos.Action::title).containsExactly("정상");
    }

    @Test
    void 일정_길이는_60일까지() {
        // 시각 일정: 정확히 60일은 되고, 1분만 넘어도 안 돼요
        var ok = event("긴 일정", "2026-12-03T09:00", "2027-02-01T09:00", false);
        var tooLong = event("너무 김", "2026-12-03T09:00", "2027-02-01T09:01", false);
        // 종일: 끝날 23:59 까지 세요. 12/3 ~ 1/31 은 59일 23시간 59분, 2/2 는 61일
        var allDayOk = event("종일 길게", "2026-12-03", "2027-01-31", true);
        var allDayTooLong = event("종일 너무 김", "2026-12-03", "2027-02-02", true);

        var out = run("네", ok, tooLong, allDayOk, allDayTooLong);

        assertThat(out.actions()).extracting(AssistantDtos.Action::title).containsExactly("긴 일정", "종일 길게");
    }

    @Test
    void 종일은_시작일_0시부터_끝날_23시59분까지로_바꿔요() {
        var out = run("네", event("자료조사", "2026-12-03", "2026-12-07", true));

        var a = out.actions().get(0);
        assertThat(a.allDay()).isTrue();
        assertThat(a.startsAt().toString()).isEqualTo("2026-12-03T00:00+09:00");
        assertThat(a.endsAt().toString()).isEqualTo("2026-12-07T23:59+09:00");
        assertThat(a.id()).isNotBlank();
    }

    @Test
    void 종일인데_시각이_붙어_오거나_끝이_없으면_날짜만_쓰고_당일로() {
        var out = run("네", event("종일", "2026-12-03T09:00", null, true));

        var a = out.actions().get(0);
        assertThat(a.startsAt().toString()).isEqualTo("2026-12-03T00:00+09:00");
        assertThat(a.endsAt().toString()).isEqualTo("2026-12-03T23:59+09:00");
    }

    @Test
    void 시각만_있고_끝이_없으면_한_시간() {
        var out = run("네", event("스터디", "2026-12-03T14:00", null, false));

        var a = out.actions().get(0);
        assertThat(a.allDay()).isFalse();
        assertThat(a.endsAt().toString()).isEqualTo("2026-12-03T15:00+09:00");
    }

    @Test
    void 시각이_없는데_종일_표시도_없으면_종일_일정으로() {
        var out = run("네", event("마감", "2026-12-10", null, false));

        assertThat(out.actions().get(0).allDay()).isTrue();
    }

    @Test
    void 회의는_시작_시각만_쓰고_끝_장소_메모는_비워요() {
        var out = run("네", meeting("스프린트 회의", "2026-12-03T09:00"));

        var a = out.actions().get(0);
        assertThat(a.kind()).isEqualTo("CREATE_MEETING");
        assertThat(a.allDay()).isFalse();
        assertThat(a.startsAt().toString()).isEqualTo("2026-12-03T09:00+09:00");
        assertThat(a.endsAt()).isNull();
        assertThat(a.location()).isNull();
        assertThat(a.description()).isNull();
    }

    @Test
    void 회의_제목이_비면_회의_100자로_자르고_시각이_없으면_버려요() {
        var blank = meeting("  ", "2026-12-03T09:00");
        var longTitle = meeting("가".repeat(150), "2026-12-04T09:00");
        var noTime = meeting("시각 없음", "2026-12-05");
        var allDay = new AssistantDtos.AiAction("CREATE_MEETING", "종일 회의", "2026-12-06T09:00", null, true, null, null);

        var out = run("네", blank, longTitle, noTime, allDay);

        assertThat(out.actions()).hasSize(3);
        assertThat(out.actions().get(0).title()).isEqualTo("회의");
        assertThat(out.actions().get(1).title()).hasSize(100);
        assertThat(out.actions().get(2).allDay()).isFalse(); // 회의는 종일이 될 수 없어요
        assertThat(out.actions()).noneMatch(a -> a.title().equals("시각 없음"));
    }

    @Test
    void 일정_제목이_비면_버리고_200자로_자르고_장소_메모도_자르고_비면_null() {
        var blank = event("   ", "2026-12-03", null, true);
        var longOne = new AssistantDtos.AiAction("CREATE_EVENT", "나".repeat(250), "2026-12-04", null, true, "장".repeat(300), "메".repeat(2500));
        var empty = new AssistantDtos.AiAction("CREATE_EVENT", "빈 값", "2026-12-05", null, true, "  ", "");

        var out = run("네", blank, longOne, empty);

        assertThat(out.actions()).hasSize(2);
        assertThat(out.actions().get(0).title()).hasSize(200);
        assertThat(out.actions().get(0).location()).hasSize(200);
        assertThat(out.actions().get(0).description()).hasSize(2000);
        assertThat(out.actions().get(1).location()).isNull();
        assertThat(out.actions().get(1).description()).isNull();
    }

    @Test
    void 지난_시각은_막지_않고_경고를_붙여요() {
        var past = event("지난 일", "2026-12-02T09:00", "2026-12-02T10:00", false);
        var running = event("진행 중", "2026-12-02T14:00", "2026-12-02T15:00", false);
        var todayAllDay = event("오늘 종일", "2026-12-02", null, true);
        var yesterdayAllDay = event("어제 종일", "2026-12-01", null, true);
        var pastMeeting = meeting("지난 회의", "2026-12-02T08:00");

        var out = run("네", past, running, todayAllDay, yesterdayAllDay, pastMeeting);

        // 최대 3개만 남으니 앞의 셋: 지난 일(경고), 진행 중(경고 없음), 오늘 종일(경고 없음)
        assertThat(out.actions()).hasSize(3);
        assertThat(out.actions().get(0).warning()).isEqualTo("지난 시각이에요");
        assertThat(out.actions().get(1).warning()).isNull();
        assertThat(out.actions().get(2).warning()).isNull();
        var rest = AssistantSanitizer.sanitize(new AssistantDtos.AiResult("네", List.of(yesterdayAllDay, pastMeeting), false), NOW, true, true);
        assertThat(rest.actions()).extracting(AssistantDtos.Action::warning).containsExactly("지난 시각이에요", "지난 시각이에요");
    }

    @Test
    void 없는_날짜_시각과_범위_밖_연도는_그_제안만_버려요() {
        var feb30 = event("2월 30일", "2026-02-30", null, true);
        var h24 = event("24시", "2026-12-03T24:00", null, false);
        var garbage = event("글자", "내일", null, false);
        var farFuture = event("먼 미래", "2029-01-01", null, true);
        var longPast = event("먼 과거", "2025-11-01", null, true);
        var fine = event("정상", "2026-12-03", null, true);

        var out = run("알겠어요", feb30, h24, garbage, farFuture, longPast, fine);

        assertThat(out.reply()).isEqualTo("알겠어요");
        assertThat(out.actions()).extracting(AssistantDtos.Action::title).containsExactly("정상");
    }

    @Test
    void 중복은_하나로_최대_3개만() {
        var a = event("같은 일", "2026-12-03", null, true);
        var b = event("같은 일", "2026-12-03", null, true);
        var out = run("네", a, b, event("하나", "2026-12-04", null, true), event("둘", "2026-12-05", null, true),
                event("셋", "2026-12-06", null, true), event("넷", "2026-12-07", null, true));

        assertThat(out.actions()).extracting(AssistantDtos.Action::title).containsExactly("같은 일", "하나", "둘");
    }

    @Test
    void 비어_오는_것들() {
        var nothing = AssistantSanitizer.sanitize(new AssistantDtos.AiResult(null, null, null), NOW, true, true);
        assertThat(nothing.reply()).isNotBlank();
        assertThat(nothing.actions()).isEmpty();
        assertThat(nothing.needInfo()).isFalse();

        var nullResult = AssistantSanitizer.sanitize(null, NOW, true, true);
        assertThat(nullResult.actions()).isEmpty();

        var withAction = run("  ", event("일", "2026-12-03", null, true));
        assertThat(withAction.reply()).isEqualTo("이렇게 만들까요?");

        var asking = AssistantSanitizer.sanitize(new AssistantDtos.AiResult("몇 시에 할까요?", new ArrayList<>(), true), NOW, true, true);
        assertThat(asking.needInfo()).isTrue();

        var longReply = AssistantSanitizer.sanitize(new AssistantDtos.AiResult("답".repeat(2000), List.of(), false), NOW, true, true);
        assertThat(longReply.reply()).hasSize(1500);
    }

    @Test
    void 메뉴를_껐거나_회의를_못_쓰는_팀은_그_종류를_버려요() {
        var both = new AssistantDtos.AiResult("네", List.of(event("일정", "2026-12-03", null, true), meeting("회의", "2026-12-03T09:00")), false);

        var noMeeting = AssistantSanitizer.sanitize(both, NOW, true, false);
        var noEvent = AssistantSanitizer.sanitize(both, NOW, false, true);

        assertThat(noMeeting.actions()).extracting(AssistantDtos.Action::kind).containsExactly("CREATE_EVENT");
        assertThat(noEvent.actions()).extracting(AssistantDtos.Action::kind).containsExactly("CREATE_MEETING");
    }

    @Test
    void 시간대_표시가_붙어_와도_서울_시각으로_읽어요() {
        var out = run("네", event("표시 붙음", "2026-12-03T09:00:00+09:00", null, false));

        assertThat(out.actions().get(0).startsAt().toString()).isEqualTo("2026-12-03T09:00+09:00");
    }

    @Test
    void 제목_장소는_한_줄로_설명과_답은_줄바꿈을_살려요() {
        char nl = 10;
        var action = new AssistantDtos.AiAction("CREATE_EVENT", "발표" + nl + "준비", "2026-12-03", null, true,
                "도서관" + nl + "3층", "첫 줄" + nl + "둘째 줄");

        var out = AssistantSanitizer.sanitize(new AssistantDtos.AiResult("가" + nl + "나", List.of(action), false), NOW, true, true);

        var a = out.actions().get(0);
        assertThat(a.title()).isEqualTo("발표 준비");
        assertThat(a.location()).isEqualTo("도서관 3층");
        assertThat(a.description()).isEqualTo("첫 줄" + nl + "둘째 줄");
        assertThat(out.reply()).isEqualTo("가" + nl + "나");
    }

    @Test
    void 길이는_length_기준이고_서로게이트_반쪽은_자르지_않아요() {
        String emoji = new String(Character.toChars(0x1F600)); // 2칸
        String title = "가".repeat(199) + emoji + emoji;

        var out = run("네", event(title, "2026-12-03", null, true));

        assertThat(out.actions().get(0).title()).isEqualTo("가".repeat(199)); // 200칸에서 반쪽이 걸려 통째로 뺐어요
    }

    // ── 지우기·취소 ──────────────────────────────────────────

    static AssistantRepository.EventRow row(long id, boolean meeting, String title, boolean allDay) {
        return new AssistantRepository.EventRow(id, meeting, title, java.time.OffsetDateTime.parse("2026-12-04T00:00:00+09:00"),
                java.time.OffsetDateTime.parse("2026-12-05T23:59:00+09:00"), allDay, "도서관", 1L, false);
    }

    static AssistantSanitizer.Targets targets(AssistantRepository.EventRow... rows) {
        java.util.Map<Long, AssistantRepository.EventRow> events = new java.util.HashMap<>();
        java.util.Map<Long, AssistantRepository.EventRow> meetings = new java.util.HashMap<>();
        for (var r : rows) {
            (r.meeting() ? meetings : events).put(r.id(), r);
        }
        return new AssistantSanitizer.Targets(events, meetings);
    }

    static AssistantDtos.AiAction remove(String kind, Long targetId) {
        return new AssistantDtos.AiAction(kind, "AI 제목", "", null, false, null, null, targetId);
    }

    static AssistantDtos.ChatResponse run(String reply, boolean canEvent, boolean canMeeting, AssistantSanitizer.Targets targets, AssistantDtos.AiAction... actions) {
        return AssistantSanitizer.sanitize(new AssistantDtos.AiResult(reply, Arrays.asList(actions), false), NOW, canEvent, canMeeting, targets);
    }

    @Test
    void targetId_가_없는_지우기는_버려요() {
        var out = run("지울게요", true, true, targets(row(1, false, "일정", true)), remove("DELETE_EVENT", null));

        assertThat(out.actions()).isEmpty();
    }

    @Test
    void 회의가_꺼진_팀에서는_취소를_버리고_일정_지우기는_살려요() {
        var out = run("네", true, false, targets(row(1, false, "일정", true), row(2, true, "회의", false)),
                remove("CANCEL_MEETING", 2L), remove("DELETE_EVENT", 1L));

        assertThat(out.actions()).extracting(AssistantDtos.Action::kind).containsExactly("DELETE_EVENT");
    }

    @Test
    void 종일_일정_지우기_카드는_DB의_종일_값을_그대로_가져요() {
        var out = run("지울게요", true, true, targets(row(1, false, "종일 일정", true), row(2, false, "시간 일정", false)),
                remove("DELETE_EVENT", 1L), remove("DELETE_EVENT", 2L));

        assertThat(out.actions()).extracting(AssistantDtos.Action::allDay).containsExactly(true, false);
        assertThat(out.actions().get(0).title()).isEqualTo("종일 일정");
        assertThat(out.actions().get(0).targetId()).isEqualTo(1L);
    }

    @Test
    void 만들기와_지우기를_합쳐_세_개까지만() {
        var out = run("네", true, true, targets(row(1, false, "하나", false), row(2, false, "둘", false)),
                event("새 일정", "2026-12-06", null, true), remove("DELETE_EVENT", 1L), remove("DELETE_EVENT", 2L),
                meeting("새 회의", "2026-12-07T09:00"));

        assertThat(out.actions()).hasSize(3);
        assertThat(out.actions()).extracting(AssistantDtos.Action::kind).containsExactly("CREATE_EVENT", "DELETE_EVENT", "DELETE_EVENT");
    }

    @Test
    void 답이_비었을_때_기본_문구는_제안_종류에_맞아요() {
        var t = targets(row(1, false, "일정", false), row(2, true, "회의", false));

        assertThat(run(null, true, true, t, event("만들기", "2026-12-06", null, true)).reply()).isEqualTo("이렇게 만들까요?");
        assertThat(run(" ", true, true, t, remove("DELETE_EVENT", 1L)).reply()).isEqualTo("아래 내용을 지울까요?");
        assertThat(run("", true, true, t, remove("CANCEL_MEETING", 2L)).reply()).isEqualTo("아래 내용을 지울까요?");
        assertThat(run(null, true, true, t, event("만들기", "2026-12-06", null, true), remove("DELETE_EVENT", 1L)).reply())
                .isEqualTo("아래 내용을 확인해 주세요.");
        assertThat(run(null, true, true, t).reply()).isEqualTo("잘 알아듣지 못했어요. 다시 한번 말해 주세요.");
    }
}

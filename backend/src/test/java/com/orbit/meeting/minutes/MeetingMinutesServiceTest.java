package com.orbit.meeting.minutes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.orbit.ai.AiRateLimiter;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.meeting.MeetingDtos.MeetingEvent;
import com.orbit.meeting.minutes.MinutesAiClient.MinutesAiException;
import com.orbit.meeting.minutes.MinutesDtos.ActionItem;
import com.orbit.meeting.minutes.MinutesDtos.Agenda;
import com.orbit.meeting.minutes.MinutesDtos.AiMinutesRequest;
import com.orbit.meeting.minutes.MinutesDtos.AiMinutesResponse;
import com.orbit.meeting.minutes.MinutesDtos.MinutesView;
import com.orbit.meeting.minutes.MinutesRepository.ChatLine;
import com.orbit.meeting.minutes.MinutesRepository.MeetingInfo;
import com.orbit.meeting.minutes.MinutesRepository.MinutesRow;
import com.orbit.meeting.recording.RecordingRepository;
import com.orbit.meeting.recording.RecordingRepository.Part;
import com.orbit.meeting.recording.RecordingRepository.Session;

import tools.jackson.databind.json.JsonMapper;

/** AI 회의록 작성 (DB 없이 돌아가요) */
class MeetingMinutesServiceTest {

    static final long TEAM = 1;
    static final long MEETING = 5;
    static final long ROOM = 20;
    static final long ME = 10;
    static final long OTHER = 11;
    static final OffsetDateTime BASE = OffsetDateTime.parse("2026-12-02T10:00:00+09:00");

    final MinutesRepository repo = mock(MinutesRepository.class);
    final RecordingRepository recordings = mock(RecordingRepository.class);
    final TeamLookup teams = mock(TeamLookup.class);
    final MinutesAiClient aiClient = mock(MinutesAiClient.class);
    final MinutesQueue queue = mock(MinutesQueue.class);
    final RealtimeRelay relay = mock(RealtimeRelay.class);
    final AiRateLimiter limiter = mock(AiRateLimiter.class);
    final JsonMapper json = JsonMapper.builder().build();

    MeetingMinutesService service;

    final UserBrief me = new UserBrief(ME, "민수", null);
    final UserBrief other = new UserBrief(OTHER, "지은", null);

    @BeforeEach
    void setUp() {
        service = serviceWithLimit(30);
        when(repo.schemaReady()).thenReturn(true);
        when(recordings.tableExists()).thenReturn(true);
        when(recordings.activeSession(MEETING)).thenReturn(Optional.empty());
        meeting(BASE.plusMinutes(40));
        when(teams.members(TEAM)).thenReturn(List.of(me, other));
        when(teams.users(org.mockito.ArgumentMatchers.eq(TEAM), any())).thenReturn(Map.of(ME, me, OTHER, other));
        when(repo.attendeeIds(MEETING)).thenReturn(List.of(ME, OTHER));
        when(repo.chatMessages(eq(ROOM), any(), anyInt())).thenReturn(List.of());
        when(recordings.parts(MEETING)).thenReturn(List.of(donePart(ME, 0,
                "[{\"startMs\":0,\"endMs\":5000,\"text\":\"오늘 중간 발표 순서랑 역할 분담을 확정하고 다음 주 일정까지 같이 정리해 봅시다. 자료 초안은 금요일까지 올릴게요.\"}]")));
    }

    private MeetingMinutesService serviceWithLimit(int maxMinutes) {
        return new MeetingMinutesService(repo, recordings, teams, new MeetingMinutesPolicy(maxMinutes),
                aiClient, queue, relay, limiter, json, true);
    }

    private void meeting(OffsetDateTime endedAt) {
        when(repo.meeting(MEETING)).thenReturn(
                Optional.of(new MeetingInfo(MEETING, TEAM, ROOM, "중간 발표 회의", BASE, endedAt)));
    }

    private static Part donePart(long userId, long offsetMs, String segments) {
        return new Part(100, 7, userId, BASE, offsetMs, "DONE", null, segments, true);
    }

    @Test
    void 팀원이_아니면_조회와_생성_모두_막아요() {
        doThrow(ApiException.forbidden("x")).when(teams).requireMember(TEAM, ME);

        assertThatThrownBy(() -> service.get(MEETING, ME)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.generate(MEETING, ME)).isInstanceOf(ApiException.class);
        verify(repo, never()).enqueue(anyLong(), anyLong(), any());
    }

    @Test
    void 마이그레이션이_없으면_조회만_안전하게_내려줘요() {
        when(repo.schemaReady()).thenReturn(false);

        MinutesView v = service.get(MEETING, ME);
        assertThat(v.available()).isFalse();
        assertThat(v.planLimitMinutes()).isEqualTo(30);
        assertThatThrownBy(() -> service.generate(MEETING, ME)).isInstanceOf(ApiException.class);
    }

    @Test
    void 회의_진행_중이거나_음성_변환_중이면_생성할_수_없어요() {
        meeting(null);
        assertThat(service.get(MEETING, ME).canGenerate()).isFalse();
        assertThatThrownBy(() -> service.generate(MEETING, ME)).isInstanceOf(ApiException.class);

        meeting(BASE.plusMinutes(20));
        when(recordings.activeSession(MEETING)).thenReturn(Optional.of(new Session(7, MEETING, ME, BASE, 1000, null)));
        assertThat(service.get(MEETING, ME).canGenerate()).isFalse();

        when(recordings.activeSession(MEETING)).thenReturn(Optional.empty());
        meeting(OffsetDateTime.now().minusMinutes(1));
        when(recordings.parts(MEETING)).thenReturn(List.of(new Part(100, 7, ME, BASE, 0, "PENDING", null, null, false)));
        MinutesView waiting = service.get(MEETING, ME);
        assertThat(waiting.canGenerate()).isFalse();
        assertThat(waiting.blockReason()).contains("음성을 글로 바꾸는 중");
        assertThat(waiting.waitingParts()).isEqualTo(1);
    }

    @Test
    void 음성_변환이_오래_안_끝나면_있는_내용으로_만들_수_있어요() {
        meeting(OffsetDateTime.now().minusMinutes(11));
        Part done = recordings.parts(MEETING).getFirst();
        Part stuck = new Part(101, 7, OTHER, BASE, 0, "PENDING", null, null, false);
        when(recordings.parts(MEETING)).thenReturn(List.of(done, stuck));

        MinutesView view = service.get(MEETING, ME);
        assertThat(view.canGenerate()).isTrue();
        assertThat(view.waitingParts()).isEqualTo(1); // 화면이 "빠지는 말이 있어요" 라고 물어봐요

        // 바뀐 글도 채팅도 없으면 만들 것이 없어요
        when(recordings.parts(MEETING)).thenReturn(List.of(stuck));
        assertThat(service.get(MEETING, ME).blockReason()).contains("아직 음성이 글로 바뀌지 않았고");
    }

    @Test
    void 내용이_너무_짧으면_생성을_막아요() {
        when(recordings.parts(MEETING)).thenReturn(List.of(donePart(ME, 0,
                "[{\"startMs\":0,\"endMs\":1000,\"text\":\"안녕하세요\"}]")));

        MinutesView v = service.get(MEETING, ME);
        assertThat(v.canGenerate()).isFalse();
        assertThatThrownBy(() -> service.generate(MEETING, ME)).isInstanceOf(ApiException.class);
    }

    @Test
    void 생성을_요청하면_대기열에_넣고_팀원에게_알려요() {
        when(repo.enqueue(MEETING, ME, 30)).thenReturn(true);
        when(repo.find(MEETING)).thenReturn(Optional.of(
                new MinutesRow(MEETING, "PENDING", null, null, false, 30, null, 0, BASE)));

        MinutesView v = service.generate(MEETING, ME);

        assertThat(v.status()).isEqualTo("PENDING");
        verify(limiter).check("meeting-minutes", ME, MeetingMinutesService.MINUTES_PER_HOUR);
        verify(queue).submit(eq(MEETING), any());
        verify(relay).toUser(eq(OTHER), anyString(), argThat(e -> ((MeetingEvent) e).event().equals("MINUTES_CHANGED")));
    }

    @Test
    void 이미_작성_중이면_중복_요청을_거절해요() {
        when(repo.enqueue(MEETING, ME, 30)).thenReturn(false);

        assertThatThrownBy(() -> service.generate(MEETING, ME)).isInstanceOf(ApiException.class);
        verifyNoInteractions(queue, limiter); // 거절된 요청은 한도를 쓰지 않아요
    }

    @Test
    void 기본_30분_제한으로_뒤쪽_발화와_채팅을_자르고_truncated를_표시해요() {
        long min35Ms = 35L * 60 * 1000;
        when(recordings.parts(MEETING)).thenReturn(List.of(
                donePart(ME, 0, "[{\"startMs\":0,\"endMs\":5000,\"text\":\"초반 30분 안의 핵심 안건과 결정 사항을 충분히 논의하고 정리했습니다.\"}]"),
                donePart(OTHER, min35Ms, "[{\"startMs\":0,\"endMs\":3000,\"text\":\"35분째 발화는 기본 플랜에서 제외돼요.\"}]")));
        when(repo.chatMessages(eq(ROOM), any(), anyInt())).thenReturn(List.of(
                new ChatLine(ME, "10분째 공유 링크", BASE.plusMinutes(10)),
                new ChatLine(OTHER, "38분째 채팅은 제외", BASE.plusMinutes(38))));
        when(repo.find(MEETING)).thenReturn(Optional.of(
                new MinutesRow(MEETING, "PENDING", null, null, false, 30, null, 0, BASE)));
        when(repo.claim(MEETING)).thenReturn(Optional.of(1));
        when(aiClient.generate(any())).thenReturn(new AiMinutesResponse(
                "요약입니다.", List.of(new Agenda("안건", List.of("포인트"))),
                List.of("결정"), List.of(), List.of(new ActionItem("할일", "민수", "2026-12-05", null)),
                false, 1, "claude-haiku-5-5"));

        service.process(MEETING);

        ArgumentCaptor<AiMinutesRequest> cap = ArgumentCaptor.forClass(AiMinutesRequest.class);
        verify(aiClient).generate(cap.capture());
        AiMinutesRequest sent = cap.getValue();
        assertThat(sent.truncatedByTime()).isTrue();
        assertThat(sent.limitMinutes()).isEqualTo(30);
        assertThat(sent.transcript()).hasSize(1);
        assertThat(sent.chats()).hasSize(1);
        verify(repo).done(eq(MEETING), argThat(s -> s.contains("요약입니다.")), eq("claude-haiku-5-5"), eq(true), eq(30));
    }

    @Test
    void 플랜_제한을_늘리면_35분째_발화도_포함돼요() {
        service = serviceWithLimit(120);
        long min35Ms = 35L * 60 * 1000;
        when(recordings.parts(MEETING)).thenReturn(List.of(
                donePart(ME, 0, "[{\"startMs\":0,\"endMs\":5000,\"text\":\"초반 안건에 대해 팀원들이 모두 의견을 모아서 정리했습니다.\"}]"),
                donePart(OTHER, min35Ms, "[{\"startMs\":0,\"endMs\":3000,\"text\":\"35분째 발화도 120분 플랜에서는 함께 들어가요.\"}]")));
        when(repo.find(MEETING)).thenReturn(Optional.of(
                new MinutesRow(MEETING, "PENDING", null, null, false, 120, null, 0, BASE)));
        when(repo.claim(MEETING)).thenReturn(Optional.of(1));
        when(aiClient.generate(any())).thenReturn(new AiMinutesResponse(
                "전체 요약", List.of(), List.of(), List.of(), List.of(), false, 1, "claude-haiku-5-5"));

        service.process(MEETING);

        ArgumentCaptor<AiMinutesRequest> cap = ArgumentCaptor.forClass(AiMinutesRequest.class);
        verify(aiClient).generate(cap.capture());
        assertThat(cap.getValue().truncatedByTime()).isFalse();
        assertThat(cap.getValue().transcript()).hasSize(2);
        verify(repo).done(eq(MEETING), any(), eq("claude-haiku-5-5"), eq(false), eq(120));
    }

    @Test
    void 회의_시작_전_채팅은_SQL_에서_빼도록_시작_시각부터_읽어요() {
        when(repo.find(MEETING)).thenReturn(Optional.of(
                new MinutesRow(MEETING, "PENDING", null, null, false, 30, null, 0, BASE)));
        when(repo.claim(MEETING)).thenReturn(Optional.of(1));
        when(aiClient.generate(any())).thenReturn(new AiMinutesResponse(
                "요약", List.of(), List.of(), List.of(), List.of(), false, 1, "m"));

        service.process(MEETING);

        verify(repo, org.mockito.Mockito.atLeastOnce()).chatMessages(ROOM, BASE, MeetingMinutesService.MAX_CHAT_MESSAGES + 1);
        verify(repo, never()).chatMessages(eq(ROOM), isNull(), anyInt());
    }

    @Test
    void 음성_줄이_AI_서버_상한을_넘으면_앞_5000줄만_보내고_저장은_truncated_로_해요() {
        service = serviceWithLimit(0); // 시간 제한 없음: 시간 때문에 잘린 것과 섞이지 않는지 봐요
        StringBuilder segments = new StringBuilder("[");
        for (int i = 0; i < MeetingMinutesService.MAX_TRANSCRIPT + 100; i++) {
            segments.append(i == 0 ? "" : ",").append("{\"startMs\":").append(i * 1000L).append(",\"endMs\":")
                    .append(i * 1000L + 500).append(",\"text\":\"발언 번호 ").append(i).append("\"}");
        }
        segments.append("]");
        when(recordings.parts(MEETING)).thenReturn(List.of(donePart(ME, 0, segments.toString())));
        when(repo.find(MEETING)).thenReturn(Optional.of(
                new MinutesRow(MEETING, "PENDING", null, null, false, null, null, 0, BASE)));
        when(repo.claim(MEETING)).thenReturn(Optional.of(1));
        when(aiClient.generate(any())).thenReturn(new AiMinutesResponse(
                "요약", List.of(), List.of(), List.of(), List.of(), false, 1, "m"));

        service.process(MEETING);

        ArgumentCaptor<AiMinutesRequest> cap = ArgumentCaptor.forClass(AiMinutesRequest.class);
        verify(aiClient).generate(cap.capture());
        assertThat(cap.getValue().transcript()).hasSize(MeetingMinutesService.MAX_TRANSCRIPT);
        assertThat(cap.getValue().transcript().getFirst().text()).isEqualTo("발언 번호 0");
        assertThat(cap.getValue().truncatedByTime()).isFalse(); // "시간 제한" 뜻이라 개수로 잘린 것과 섞지 않아요
        verify(repo).done(eq(MEETING), any(), eq("m"), eq(true), isNull());
    }

    @Test
    void 채팅이_상한을_넘으면_앞의_것만_보내고_잘렸다고_남겨요() {
        List<ChatLine> many = java.util.stream.IntStream.rangeClosed(0, MeetingMinutesService.MAX_CHAT_MESSAGES)
                .mapToObj(i -> new ChatLine(ME, "채팅 번호 " + i, BASE.plusSeconds(i))).toList();
        when(repo.chatMessages(eq(ROOM), any(), anyInt())).thenReturn(many);
        when(repo.find(MEETING)).thenReturn(Optional.of(
                new MinutesRow(MEETING, "PENDING", null, null, false, 30, null, 0, BASE)));
        when(repo.claim(MEETING)).thenReturn(Optional.of(1));
        when(aiClient.generate(any())).thenReturn(new AiMinutesResponse(
                "요약", List.of(), List.of(), List.of(), List.of(), false, 1, "m"));

        service.process(MEETING);

        ArgumentCaptor<AiMinutesRequest> cap = ArgumentCaptor.forClass(AiMinutesRequest.class);
        verify(aiClient).generate(cap.capture());
        assertThat(cap.getValue().chats()).hasSize(MeetingMinutesService.MAX_CHAT_MESSAGES);
        assertThat(cap.getValue().truncatedByTime()).isFalse();
        verify(repo).done(eq(MEETING), any(), eq("m"), eq(true), isNull()); // "처음 30분까지" 로 보이지 않게
    }

    @Test
    void 참석자_이름은_AI_서버_상한까지만_보내요() {
        List<Long> ids = java.util.stream.LongStream.rangeClosed(1000, 1130).boxed().toList();
        when(repo.attendeeIds(MEETING)).thenReturn(ids);
        when(teams.users(org.mockito.ArgumentMatchers.eq(TEAM), any())).thenAnswer(inv -> {
            Map<Long, UserBrief> all = new java.util.HashMap<>(Map.of(ME, me, OTHER, other));
            ids.forEach(id -> all.put(id, new UserBrief(id, "팀원" + id, null)));
            return all;
        });
        when(repo.find(MEETING)).thenReturn(Optional.of(
                new MinutesRow(MEETING, "PENDING", null, null, false, 30, null, 0, BASE)));
        when(repo.claim(MEETING)).thenReturn(Optional.of(1));
        when(aiClient.generate(any())).thenReturn(new AiMinutesResponse(
                "요약", List.of(), List.of(), List.of(), List.of(), false, 1, "m"));

        service.process(MEETING);

        ArgumentCaptor<AiMinutesRequest> cap = ArgumentCaptor.forClass(AiMinutesRequest.class);
        verify(aiClient).generate(cap.capture());
        assertThat(cap.getValue().attendees()).hasSize(MeetingMinutesService.MAX_ATTENDEES);
    }

    @Test
    void 멈춤_판단_시간은_AI_호출_읽기_제한보다_길어야_해요() {
        assertThat(MeetingMinutesService.STUCK_TIMEOUT).isGreaterThan(MinutesAiClient.READ_TIMEOUT);
        assertThat(MinutesAiClient.READ_TIMEOUT).isGreaterThanOrEqualTo(java.time.Duration.ofMinutes(14));
    }

    @Test
    void 일시적_오류는_재시도하고_치명적_오류는_바로_실패_처리해요() {
        when(repo.find(MEETING)).thenReturn(Optional.of(
                new MinutesRow(MEETING, "PENDING", null, null, false, 30, null, 0, BASE)));
        when(repo.claim(MEETING)).thenReturn(Optional.of(1));
        doThrow(new MinutesAiException("일시 오류", true)).when(aiClient).generate(any());

        service.process(MEETING);
        verify(repo).fail(MEETING, "일시 오류", true);

        doThrow(new MinutesAiException("요청 거부", false)).when(aiClient).generate(any());
        service.process(MEETING);
        verify(repo).fail(MEETING, "요청 거부", false);
    }

    private static String anyString() {
        return org.mockito.ArgumentMatchers.anyString();
    }
}

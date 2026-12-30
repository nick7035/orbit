package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.weather.Sky;
import com.orbit.weather.WeatherDtos;

/** 여행 도우미 규칙 (DB·AI·카카오 없이 Mockito) */
class TripChatServiceTest {

    private static final long TEAM = 7L;
    private static final long ME = 1L;

    private TripChatRepository chats;
    private TripRepository trips;
    private PlaceRepository places;
    private KakaoLocalClient kakao;
    private AiClient ai;
    private AiRateLimiter limiter;
    private TripWeatherService weather;
    private TripPlaceFinder finder;
    private TripChatService service;

    @BeforeEach
    void setUp() {
        chats = mock(TripChatRepository.class);
        trips = mock(TripRepository.class);
        places = mock(PlaceRepository.class);
        kakao = mock(KakaoLocalClient.class);
        ai = mock(AiClient.class);
        limiter = mock(AiRateLimiter.class);
        weather = mock(TripWeatherService.class);
        finder = new TripPlaceFinder(kakao);
        TeamLookup team = mock(TeamLookup.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        service = new TripChatService(chats, trips, places, mock(TripService.class), team, kakao, ai, limiter, clock,
                finder, weather);
        when(chats.ready()).thenReturn(true);
        when(trips.info(TEAM)).thenReturn(new TripRepository.InfoRow(TEAM, "강릉·속초", "GANGWON_EAST",
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), 600_000, null, null, true));
        when(trips.teamName(TEAM)).thenReturn("강릉 겨울 여행");
        when(team.members(TEAM)).thenReturn(List.of(new TeamLookup.UserBrief(ME, "나", null)));
        when(chats.insertExchange(anyLong(), anyLong(), anyString(), anyString(), any(), any()))
                .thenReturn(new TripChatRepository.Exchange(1, 2));
    }

    private static TripChatService.AiPlace idea(String name) {
        return idea(name, null);
    }

    private static TripChatService.AiPlace idea(String name, Integer ref) {
        return new TripChatService.AiPlace(name, "강릉", "맛있어요", "2026-12-20", "12:00", 60, "식사", ref);
    }

    private List<TripChatService.ChatPlace> resolve(List<TripChatService.AiPlace> ideas) {
        return service.resolve(ideas, List.of(), List.of(), finder.open("강릉·속초", List.of()));
    }

    private static KakaoLocalClient.Doc doc(String id, String name, String code) {
        return new KakaoLocalClient.Doc(id, name, "음식점 > 한식", code, null, "강릉시", null, 37.7, 128.9,
                "https://place.map.kakao.com/" + id, null);
    }

    @Test
    void 답을_받은_뒤에_질문과_답을_함께_저장한다() {
        when(ai.postQuick(eq("/travel/chat"), any(), eq(TripChatService.AiReply.class)))
                .thenReturn(new TripChatService.AiReply("첫날 점심은 순두부 어때요?", List.of(), "claude"));

        var out = service.send(TEAM, ME, "  첫날 점심 추천해줘 ");

        assertThat(out).extracting(TripChatService.Message::role).containsExactly("user", "assistant");
        verify(chats).insertExchange(eq(TEAM), eq(ME), eq("첫날 점심 추천해줘"), eq("첫날 점심은 순두부 어때요?"), any(),
                eq("claude"));
        verify(limiter).check("trip-chat", ME, TripChatService.PER_HOUR);
    }

    @Test
    void AI_가_실패하면_아무것도_저장하지_않는다() {
        when(ai.postQuick(anyString(), any(), any())).thenThrow(new BusinessException(
                com.orbit.common.error.ErrorCode.AI_SERVER_UNAVAILABLE));

        assertThatThrownBy(() -> service.send(TEAM, ME, "안녕")).isInstanceOf(BusinessException.class);
        verify(chats, never()).insertExchange(anyLong(), anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    void 답을_기다리는_중에_또_보내면_409_이고_실패해도_다시_물을_수_있다() {
        when(ai.postQuick(anyString(), any(), any())).thenAnswer(inv -> {
            // 첫 질문의 답을 기다리는 중
            assertThatThrownBy(() -> service.send(TEAM, ME, "또")).isInstanceOf(ApiException.class)
                    .hasMessage(TripChatService.STILL_ANSWERING);
            throw new BusinessException(com.orbit.common.error.ErrorCode.AI_SERVER_UNAVAILABLE);
        }).thenReturn(new TripChatService.AiReply("좋아요", List.of(), "fake"));

        assertThatThrownBy(() -> service.send(TEAM, ME, "안녕")).isInstanceOf(BusinessException.class);
        verify(limiter).check("trip-chat", ME, TripChatService.PER_HOUR); // 막힌 요청은 횟수를 안 세요

        assertThat(service.send(TEAM, ME, "다시")).hasSize(2);
    }

    @Test
    void 빈_질문과_너무_긴_질문은_AI_를_부르지_않는다() {
        assertThatThrownBy(() -> service.send(TEAM, ME, "   ")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.send(TEAM, ME, "가".repeat(TripChatService.MAX_INPUT + 1)))
                .isInstanceOf(BusinessException.class);
        verify(ai, never()).postQuick(anyString(), any(), any());
    }

    @Test
    void V60_전이면_빈_기록과_안내() {
        when(chats.ready()).thenReturn(false);

        assertThat(service.history(TEAM, ME).ready()).isFalse();
        assertThatThrownBy(() -> service.send(TEAM, ME, "안녕"))
                .isInstanceOf(ApiException.class).hasMessage(TripChatService.NOT_READY);
    }

    @Test
    void 이전_대화와_여행_정보를_함께_보낸다() {
        when(chats.recent(TEAM, ME, TripChatService.CONTEXT_TURNS)).thenReturn(List.of(
                new TripChatRepository.Row(1, "user", "안녕", List.of(), null, Instant.EPOCH),
                new TripChatRepository.Row(2, "assistant", "네", List.of(), "fake", Instant.EPOCH)));
        when(trips.schedule(TEAM)).thenReturn(List.of(new TripDtos.ScheduleItem(3, LocalDate.of(2026, 12, 20), 1,
                LocalTime.of(9, 0), 60, "안목해변 산책", "안목해변", null, "NORMAL", null, false, false, "관광")));
        when(ai.postQuick(anyString(), any(), any())).thenReturn(new TripChatService.AiReply("좋아요", List.of(), "fake"));

        var out = service.send(TEAM, ME, "점심은?");

        ArgumentCaptor<TripChatService.AiRequest> sent = ArgumentCaptor.forClass(TripChatService.AiRequest.class);
        verify(ai).postQuick(eq("/travel/chat"), sent.capture(), eq(TripChatService.AiReply.class));
        var req = sent.getValue();
        assertThat(req.conversation()).extracting(TripChatService.Turn::text).containsExactly("안녕", "네", "점심은?");
        assertThat(req.destination()).isEqualTo("강릉·속초");
        assertThat(req.now()).isEqualTo("2026-12-02T10:00");
        assertThat(req.schedule()).containsExactly("2026-12-20 09:00 (60분) 안목해변 산책 [관광] @안목해변");
        assertThat(out.get(1).fake()).isTrue();
    }

    @Test
    void 추천_장소는_카카오에서_찾고_못_찾으면_찾지_못했어요() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(37.75, 128.9, "강릉");
        when(kakao.locate("강릉")).thenReturn(center);
        when(kakao.findAll("강릉 초당순두부마을", center, 5)).thenReturn(List.of(doc("11", "초당순두부마을", "FD6")));

        var out = resolve(List.of(idea("초당순두부마을"), idea("없는가게")));

        assertThat(out.get(0).found()).isTrue();
        assertThat(out.get(0).place().kind()).isEqualTo("FOOD");
        assertThat(out.get(0).place().externalId()).isEqualTo("11");
        assertThat(out.get(1).found()).isFalse();
        assertThat(out.get(1).note()).isEqualTo(TripChatService.NOT_FOUND);
    }

    @Test
    void 카카오_키가_없으면_장소만_설정_안내() {
        when(kakao.configured()).thenReturn(false);

        var out = resolve(List.of(idea("경포대")));

        assertThat(out.get(0).found()).isFalse();
        assertThat(out.get(0).note()).isEqualTo(TripChatService.NO_KAKAO);
        verify(kakao, never()).findAll(anyString(), any(), anyInt());
    }

    @Test
    void 장소는_다섯_곳까지만_찾는다() {
        when(kakao.configured()).thenReturn(true);
        var ideas = List.of(idea("a"), idea("b"), idea("c"), idea("d"), idea("e"), idea("f"));

        assertThat(resolve(ideas)).hasSize(5);
    }

    @Test
    void 카카오_분류로_장소_종류를_정한다() {
        assertThat(TripChatService.kindOf("CE7")).isEqualTo("FOOD");
        assertThat(TripChatService.kindOf("AD5")).isEqualTo("STAY");
        assertThat(TripChatService.kindOf("AT4")).isEqualTo("SIGHT");
        assertThat(TripChatService.kindOf(null)).isEqualTo("SIGHT");
    }

    @Test
    void 분류가_꺾쇠뿐이어도_마지막_조각을_안전하게_꺼낸다() {
        assertThat(TripChatService.lastCategory(">")).isEmpty();
        assertThat(TripChatService.lastCategory(" > ")).isEmpty();
        assertThat(TripChatService.lastCategory("음식점 > 한식 > 순두부")).isEqualTo("순두부");
        assertThat(TripChatService.lastCategory("음식점 > 한식 >")).isEqualTo("한식");
        assertThat(TripChatService.lastCategory("카페")).isEqualTo("카페");
    }

    private static PlaceDtos.Saved saved(String name, String category) {
        return new PlaceDtos.Saved(1, "KAKAO", "1", "FOOD", name, category, null, null, null, null, null, null, null,
                null, 0);
    }

    @Test
    void 분류가_이상한_저장_장소가_있어도_AI_요청을_만든다() {
        when(places.listOnMap(TEAM)).thenReturn(List.of(saved("경포대", ">"), saved("오죽헌", null),
                saved("초당순두부", "음식점 > 한식 > 순두부")));
        when(ai.postQuick(anyString(), any(), any())).thenReturn(new TripChatService.AiReply("좋아요", List.of(), "fake"));

        service.send(TEAM, ME, "점심은?");

        ArgumentCaptor<TripChatService.AiRequest> sent = ArgumentCaptor.forClass(TripChatService.AiRequest.class);
        verify(ai).postQuick(eq("/travel/chat"), sent.capture(), eq(TripChatService.AiReply.class));
        assertThat(sent.getValue().savedPlaces()).containsExactly("경포대", "오죽헌", "초당순두부 (순두부)");
    }

    @Test
    void 이전_대화가_길면_AI_서버_상한까지만_보내고_저장한_내용은_그대로() {
        String longText = "가".repeat(TripChatService.MAX_TURN + 500);
        when(chats.recent(TEAM, ME, TripChatService.CONTEXT_TURNS)).thenReturn(List.of(
                new TripChatRepository.Row(1, "assistant", longText, List.of(), null, Instant.EPOCH)));
        when(ai.postQuick(anyString(), any(), any())).thenReturn(new TripChatService.AiReply("답", List.of(), "fake"));

        service.send(TEAM, ME, "더 알려줘");

        ArgumentCaptor<TripChatService.AiRequest> sent = ArgumentCaptor.forClass(TripChatService.AiRequest.class);
        verify(ai).postQuick(eq("/travel/chat"), sent.capture(), eq(TripChatService.AiReply.class));
        assertThat(sent.getValue().conversation().get(0).text()).hasSize(TripChatService.MAX_TURN);
        assertThat(sent.getValue().conversation().get(1).text()).isEqualTo("더 알려줘");
        verify(chats).insertExchange(eq(TEAM), eq(ME), eq("더 알려줘"), eq("답"), any(), eq("fake"));
    }

    @Test
    void 자른_끝이_이모지_반쪽이면_한_글자_더_줄인다() {
        String text = "가".repeat(TripChatService.MAX_TURN - 1) + "😀😀";

        String cut = TripChatService.clip(text);

        assertThat(cut).hasSize(TripChatService.MAX_TURN - 1);
        assertThat(Character.isHighSurrogate(cut.charAt(cut.length() - 1))).isFalse();
        assertThat(TripChatService.clip("짧은 글")).isEqualTo("짧은 글");
        assertThat(TripChatService.clip("가".repeat(TripChatService.MAX_TURN))).hasSize(TripChatService.MAX_TURN);
        assertThat(TripChatService.clip(null)).isNull();
    }

    // ── 후보 ───────────────────────────────────────

    /** 카카오 키가 있고, AI 가 "순두부" 를 찾아 달라고 해서 후보 두 곳이 나오는 상황 */
    private void withCandidates(TripChatService.AiPlace... ideas) {
        when(kakao.configured()).thenReturn(true);
        when(kakao.locate("강릉")).thenReturn(new KakaoLocalClient.Point(37.75, 128.9, "강릉시청"));
        when(kakao.search(any(), any(), any(), anyBoolean(), anyInt())).thenReturn(new KakaoLocalClient.Page(
                List.of(doc("11", "초당순두부", "FD6"), doc("12", "동화가든", "FD6")), true, 2));
        when(ai.postQuick(eq("/travel/searches"), any(), eq(TripChatService.AiSearches.class))).thenReturn(
                new TripChatService.AiSearches(List.of(new TripPlaceFinder.Search("", "순두부", "FOOD")), "claude"));
        chatReplies(ideas);
    }

    private void chatReplies(TripChatService.AiPlace... ideas) {
        when(ai.postQuick(eq("/travel/chat"), any(), eq(TripChatService.AiReply.class)))
                .thenReturn(new TripChatService.AiReply("좋아요", List.of(ideas), "claude"));
    }

    private TripChatService.AiRequest sentToChat() {
        ArgumentCaptor<TripChatService.AiRequest> sent = ArgumentCaptor.forClass(TripChatService.AiRequest.class);
        verify(ai).postQuick(eq("/travel/chat"), sent.capture(), eq(TripChatService.AiReply.class));
        return sent.getValue();
    }

    @Test
    void 후보를_AI_에게_보내고_번호로_연결한다() {
        withCandidates(idea("동화가든", 2));

        var out = service.send(TEAM, ME, "점심 추천");

        assertThat(sentToChat().candidates()).containsExactly(
                "초당순두부 · 한식 · 강릉시",
                "동화가든 · 한식 · 강릉시");
        assertThat(out.get(1).places().get(0).place().externalId()).isEqualTo("12");
        verify(kakao, never()).findAll(anyString(), any(), anyInt()); // 후보에 있으면 다시 안 찾아요
        verify(limiter).check("trip-chat", ME, TripChatService.PER_HOUR);
    }

    @Test
    void 번호와_이름이_다르면_이름_쪽이고_같은_곳은_한_번만() {
        withCandidates(idea("동화가든", 1), idea("동화 가든", null), idea("초당순두부", 99));

        var out = service.send(TEAM, ME, "점심 추천");

        assertThat(out.get(1).places()).extracting(p -> p.place().externalId()).containsExactly("12", "11");
    }

    @Test
    void 후보에_없으면_저장한_장소에_연결한다() {
        when(places.listOnMap(TEAM)).thenReturn(List.of(new PlaceDtos.Saved(5, "KAKAO", "77", "SIGHT", "오죽헌", null,
                null, "강릉시", null, 37.77, 128.88, null, null, null, 0)));
        withCandidates(idea("오죽헌"));

        var out = service.send(TEAM, ME, "어디 갈까");

        var place = out.get(1).places().get(0);
        assertThat(place.found()).isTrue();
        assertThat(place.place().externalId()).isEqualTo("77");
        assertThat(place.place().savedId()).isEqualTo(5L);
        verify(kakao, never()).findAll(anyString(), any(), anyInt());
    }

    @Test
    void 저장한_후보는_저장한_곳이라고_적는다() {
        when(places.listOnMap(TEAM)).thenReturn(List.of(new PlaceDtos.Saved(5, "KAKAO", "11", "FOOD", "초당순두부", null,
                null, null, null, null, null, null, null, null, 0)));
        withCandidates();

        service.send(TEAM, ME, "점심 추천");

        assertThat(sentToChat().candidates().get(0)).isEqualTo("초당순두부 · 한식 · 강릉시 · 저장한 곳");
    }

    private static TripDtos.ScheduleItem item(int day, Integer hour, String title, String placeName, Long placeId) {
        return new TripDtos.ScheduleItem(1, LocalDate.of(2026, 12, day), 1,
                hour == null ? null : LocalTime.of(hour, 0), null, title, placeName, placeId, "NORMAL", null, false);
    }

    private static PlaceDtos.Saved spot(long id, String name, Double lat, Double lng) {
        return new PlaceDtos.Saved(id, "KAKAO", "s" + id, "SIGHT", name, null, null, null, null, lat, lng, null,
                null, null, 0);
    }

    @Test
    void 일정_줄에_바로_앞_일정에서의_거리를_붙인다() {
        var saved = List.of(spot(1, "경포대", 37.795, 128.896), spot(2, "안목 해변", 37.772, 128.948),
                spot(3, "좌표 없음", null, null));
        var lines = TripChatService.scheduleLines(List.of(
                item(20, 9, "산책", "다른 이름", 1L),
                item(20, 11, "커피", "안목해변", null),
                item(20, 13, "점심", "모르는 곳", null),
                item(20, 15, "구경", "경포대", null),
                item(20, 17, "또", null, 3L),
                item(20, null, "시간 없음", "경포대", null),
                item(21, 9, "다음 날", "경포대", null),
                item(21, 10, "근처", "안목해변", null)), saved);

        assertThat(lines.get(0)).doesNotContain("직선");
        assertThat(lines.get(1)).isEqualTo("2026-12-20 11:00 커피 @안목해변 (앞 일정에서 직선 5.2km)");
        assertThat(lines.subList(2, 7)).noneMatch(l -> l.contains("직선"));
        assertThat(lines.get(7)).endsWith("(앞 일정에서 직선 5.2km)");
    }

    @Test
    void 후보_거리는_오늘부터_날마다_가장_가까운_일정이고_지난_일정만_있으면_안_적는다() {
        var saved = List.of(spot(1, "가까운 곳", 37.701, 128.9), spot(2, "먼 곳", 37.8, 128.9));
        var candidate = new TripPlaceFinder.Candidate(doc("11", "초당순두부", "FD6"), "교동 쪽");
        var past = item(1, 9, "지난 일정", "가까운 곳", null);

        var lines = service.candidateLines(List.of(candidate), List.of(past,
                item(2, 9, "오늘", "먼 곳", null),
                item(2, 12, "아주아주아주아주아주아주 긴 일정 이름이에요", null, 1L),
                item(3, 9, "내일", "먼 곳", null)), saved);

        // 장소 이름이 없으면 일정 이름 (20자까지)
        assertThat(lines.get(0)).endsWith(
                "교동 쪽 · 2026-12-02 아주아주아주아주아주아주 긴 일정 이름에서 직선 110m, 2026-12-03 먼 곳에서 직선 11.1km");
        assertThat(service.candidateLines(List.of(candidate), List.of(past), saved))
                .containsExactly("초당순두부 · 한식 · 강릉시 · 교동 쪽");
    }

    @Test
    void 후보_주소는_지번이_먼저이고_없으면_도로명() {
        var both = new KakaoLocalClient.Doc("1", "가", null, null, null, "강릉시 교동 1", "강릉시 율곡로 1", 37.7,
                128.9, null, null);
        var road = new KakaoLocalClient.Doc("2", "나", null, null, null, null, "강릉시 율곡로 2", 37.7, 128.9, null,
                null);

        assertThat(service.candidateLines(List.of(new TripPlaceFinder.Candidate(both, ""),
                new TripPlaceFinder.Candidate(road, "")), List.of(), List.of()))
                .containsExactly("가 · 강릉시 교동 1", "나 · 강릉시 율곡로 2");
    }

    // ── 실패해도 답은 나와요 ─────────────────────────────

    @Test
    void 검색어를_못_만들어도_답이_나온다() {
        withCandidates();
        when(ai.postQuick(eq("/travel/searches"), any(), eq(TripChatService.AiSearches.class)))
                .thenThrow(new BusinessException(ErrorCode.AI_FAILED));

        assertThat(service.send(TEAM, ME, "점심")).hasSize(2);
        assertThat(sentToChat().candidates()).isEmpty();
        verify(kakao, never()).search(any(), any(), any(), anyBoolean(), anyInt());
    }

    @Test
    void 검색어가_너무_늦으면_후보_없이_답한다() {
        withCandidates();
        service.searchesWait = Duration.ofMillis(100);
        when(ai.postQuick(eq("/travel/searches"), any(), eq(TripChatService.AiSearches.class))).thenAnswer(inv -> {
            Thread.sleep(5000);
            return null;
        });

        assertThat(service.send(TEAM, ME, "점심")).hasSize(2);
        assertThat(sentToChat().candidates()).isEmpty();
    }

    @Test
    void AI_서버가_꺼져_있으면_바로_알리고_chat_을_안_부른다() {
        withCandidates();
        when(ai.postQuick(eq("/travel/searches"), any(), eq(TripChatService.AiSearches.class)))
                .thenThrow(new BusinessException(ErrorCode.AI_SERVER_UNAVAILABLE));

        assertThatThrownBy(() -> service.send(TEAM, ME, "점심")).isInstanceOf(BusinessException.class);
        verify(ai, never()).postQuick(eq("/travel/chat"), any(), any());
    }

    @Test
    void 후보를_찾다_오류가_나거나_늦어도_답이_나온다() {
        withCandidates();
        when(kakao.search(any(), any(), any(), anyBoolean(), anyInt())).thenThrow(new IllegalStateException("고장"));

        assertThat(service.send(TEAM, ME, "점심")).hasSize(2);

        service.candidatesWait = Duration.ofMillis(100);
        when(kakao.locate("강릉")).thenAnswer(inv -> {
            Thread.sleep(5000);
            return null;
        });
        assertThat(service.send(TEAM, ME, "점심")).hasSize(2);
    }

    @Test
    void 카카오_키가_없으면_검색어를_묻지_않는다() {
        chatReplies();

        service.send(TEAM, ME, "점심");

        verify(ai, never()).postQuick(eq("/travel/searches"), any(), any());
        assertThat(sentToChat().candidates()).isEmpty();
    }

    // ── 날씨 ───────────────────────────────────────

    private void tripDates(LocalDate start, LocalDate end) {
        when(trips.info(TEAM)).thenReturn(new TripRepository.InfoRow(TEAM, "강릉", "GANGWON_EAST", start, end,
                0, null, null, true));
    }

    private static TripDtos.TripWeather forecast(List<TripDtos.WeatherDay> days) {
        return new TripDtos.TripWeather("READY", null, "강원 영동", "강릉", days, List.of(), null, null);
    }

    @Test
    void 날씨_줄_모양() {
        tripDates(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 5));
        LocalDate d = LocalDate.of(2026, 12, 1);
        when(weather.weather(TEAM, ME)).thenReturn(forecast(List.of(
                new TripDtos.WeatherDay(d, "PAST", null),
                new TripDtos.WeatherDay(d.plusDays(1), "FORECAST", new WeatherDtos.DayForecast(d.plusDays(1), 2, 8,
                        Sky.RAIN, "흐리고 비", 60, new WeatherDtos.HalfDay(Sky.PARTLY_CLOUDY, "구름많음", 30),
                        new WeatherDtos.HalfDay(Sky.RAIN, "비", 60), "SHORT")),
                new TripDtos.WeatherDay(d.plusDays(2), "FORECAST", new WeatherDtos.DayForecast(d.plusDays(2), null,
                        8, null, null, null, null, new WeatherDtos.HalfDay(null, null, 20), "MID")),
                new TripDtos.WeatherDay(d.plusDays(3), "NOT_YET", null))));
        chatReplies();

        service.send(TEAM, ME, "날씨 어때");

        assertThat(sentToChat().weather()).containsExactly(
                "예보 지역: 강원 영동 (강릉)",
                "2026-12-02: 흐리고 비, 최저 2도, 최고 8도, 강수확률 60% (오전 구름많음 30% / 오후 비 60%)",
                "2026-12-03: 최고 8도 (오후 20%)",
                "2026-12-04: 아직 예보 없음");
    }

    @Test
    void 날씨_날짜는_지난_날을_빼고_15일까지이고_없으면_빈_목록() {
        LocalDate d = LocalDate.of(2026, 12, 1);
        List<TripDtos.WeatherDay> days = new java.util.ArrayList<>();
        days.add(new TripDtos.WeatherDay(d, "PAST", null));
        for (int i = 1; i <= 20; i++) {
            days.add(new TripDtos.WeatherDay(d.plusDays(i), "NOT_YET", null));
        }

        assertThat(TripChatService.weatherLines(forecast(days))).hasSize(16)
                .element(1).isEqualTo("2026-12-02: 아직 예보 없음");
        assertThat(TripChatService.weatherLines(forecast(days.subList(0, 1)))).isEmpty();
        assertThat(TripChatService.weatherLines(
                new TripDtos.TripWeather("NO_KEY", "x", null, null, List.of(), List.of(), null, null))).isEmpty();
    }

    @Test
    void 예보가_있을_수_없는_날짜면_날씨를_안_부른다() {
        chatReplies();
        tripDates(null, null);
        service.send(TEAM, ME, "1");
        tripDates(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1)); // 끝난 여행
        service.send(TEAM, ME, "2");
        tripDates(LocalDate.of(2026, 12, 13), null); // 오늘+11일
        service.send(TEAM, ME, "3");

        verify(weather, never()).weather(anyLong(), anyLong());

        tripDates(LocalDate.of(2026, 12, 12), null); // 오늘+10일
        service.send(TEAM, ME, "4");
        verify(weather).weather(TEAM, ME);
    }

    @Test
    void 날씨가_실패하거나_늦어도_답이_나온다() {
        tripDates(LocalDate.of(2026, 12, 3), null);
        chatReplies();
        when(weather.weather(TEAM, ME)).thenThrow(new IllegalStateException("고장"));
        assertThat(service.send(TEAM, ME, "1")).hasSize(2);

        service.weatherWait = Duration.ofMillis(100);
        org.mockito.Mockito.doAnswer(inv -> {
            Thread.sleep(2000);
            return null;
        }).when(weather).weather(TEAM, ME);
        assertThat(service.send(TEAM, ME, "2")).hasSize(2);
    }

    // ── 이전 추천 ───────────────────────────────────

    @Test
    void 이전에_추천한_장소를_같이_보낸다() {
        var found = new PlaceDtos.Place("KAKAO", "1", "FOOD", "초당순두부 본점", null, null, null, null, null, null,
                null, null, null);
        when(chats.recent(TEAM, ME, TripChatService.CONTEXT_TURNS)).thenReturn(List.of(
                new TripChatRepository.Row(1, "user", "추천", List.of(), null, Instant.EPOCH),
                new TripChatRepository.Row(2, "assistant", "여기요", List.of(
                        chatPlace("초당순두부", true, found),
                        chatPlace("없는가게", false, null),
                        chatPlace("예전 기록", true, null),
                        chatPlace(null, true, null),
                        chatPlace(" ", false, null)), null, Instant.EPOCH)));
        chatReplies();

        service.send(TEAM, ME, "두 번째는?");

        var talk = sentToChat().conversation();
        assertThat(talk.get(0).places()).isEmpty();
        assertThat(talk.get(1).places()).containsExactly("초당순두부 본점", "없는가게 (카카오맵에서 못 찾음)", "예전 기록");
        assertThat(talk.get(2).places()).isEmpty();
    }

    private static TripChatService.ChatPlace chatPlace(String name, boolean found, PlaceDtos.Place place) {
        return new TripChatService.ChatPlace(name, "이유", null, null, null, "", found, place, null);
    }

    // ── 즐겨찾기와 일정에만 쓰는 장소 ─────────────────────

    private static PlaceDtos.Saved scheduleOnly(long id, String externalId, String name, double lat, double lng) {
        return new PlaceDtos.Saved(id, "KAKAO", externalId, "SIGHT", name, null, null, null, null, lat, lng, null,
                null, null, 1, false);
    }

    @Test
    void 즐겨찾기가_아닌_일정_장소는_거리_계산에는_쓰고_저장한_장소로는_보내지_않는다() {
        when(places.listOnMap(TEAM)).thenReturn(List.of(scheduleOnly(1, "a", "경포대", 37.795, 128.896),
                scheduleOnly(2, "b", "안목해변", 37.772, 128.948), spot(3, "오죽헌", 37.779, 128.878)));
        when(trips.schedule(TEAM)).thenReturn(List.of(item(20, 9, "산책", "경포대", 1L), item(20, 11, "커피", "안목해변", 2L)));
        chatReplies();

        service.send(TEAM, ME, "어디 갈까");

        assertThat(sentToChat().savedPlaces()).containsExactly("오죽헌");
        assertThat(sentToChat().schedule().get(1)).endsWith("(앞 일정에서 직선 5.2km)");
    }

    @Test
    void 즐겨찾기가_아닌_장소는_저장한_곳이라고_적지_않고_savedId_도_없다() {
        when(places.listOnMap(TEAM)).thenReturn(List.of(scheduleOnly(5, "11", "초당순두부", 37.7, 128.9),
                scheduleOnly(6, "77", "오죽헌", 37.77, 128.88)));
        withCandidates(idea("초당순두부", 1), idea("오죽헌"));

        var out = service.send(TEAM, ME, "점심 추천");

        assertThat(sentToChat().candidates().get(0)).isEqualTo("초당순두부 · 한식 · 강릉시");
        assertThat(out.get(1).places()).extracting(p -> p.place().externalId()).containsExactly("11", "77");
        assertThat(out.get(1).places()).extracting(p -> p.place().savedId()).containsOnlyNulls();
    }

    @Test
    void 답을_기다리는_동안_새_대화를_시작하면_늦게_온_답을_저장하지_않는다() {
        when(ai.postQuick(eq("/travel/chat"), any(), any())).thenAnswer(inv -> {
            service.clear(TEAM, ME); // 다른 탭에서 새 대화
            return new TripChatService.AiReply("늦은 답", List.of(), "fake");
        });

        assertThatThrownBy(() -> service.send(TEAM, ME, "안녕")).isInstanceOf(ApiException.class)
                .hasMessage(TripChatService.CLEARED);
        verify(chats).clear(TEAM, ME);
        verify(chats, never()).insertExchange(anyLong(), anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    void 장소가_빠진_예전_추천은_못_찾은_곳으로_보낸다() {
        var old = new TripChatService.ChatPlace("옛 가게", "맛있어요", null, null, null, "식사", true, null, null);
        when(chats.recent(TEAM, ME, TripChatService.HISTORY)).thenReturn(List.of(
                new TripChatRepository.Row(2, "assistant", "추천이에요", List.of(old), "claude", Instant.EPOCH)));

        var place = service.history(TEAM, ME).messages().get(0).places().get(0);
        assertThat(place.found()).isFalse();
        assertThat(place.note()).isEqualTo(TripChatService.NOT_FOUND);
    }
}

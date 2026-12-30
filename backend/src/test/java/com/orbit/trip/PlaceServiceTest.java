package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;

import tools.jackson.databind.json.JsonMapper;

/** 장소 찾기·상세 보강·즐겨찾기 규칙 (외부 API 는 부르지 않아요) */
class PlaceServiceTest {

    private TripService trip;
    private PlaceRepository repo;
    private KakaoLocalClient kakao;
    private TourApiClient tour;
    private PlaceService service;

    @BeforeEach
    void setUp() {
        trip = mock(TripService.class);
        repo = mock(PlaceRepository.class);
        kakao = mock(KakaoLocalClient.class);
        tour = mock(TourApiClient.class);
        service = new PlaceService(trip, repo, kakao, tour, Clock.systemUTC(), new PlaceLimiter());
        when(trip.info(1, 1)).thenReturn(new TripDtos.Info(1, "강릉", "GANGWON_EAST", "강원 영동", null, null, 0, null, true));
    }

    private static KakaoLocalClient.Doc doc(String id, String name, int distance) {
        return new KakaoLocalClient.Doc(id, name, "음식점 > 한식", "FD6", null, "강원 강릉시", null, 37.75, 128.9,
                "http://place.map.kakao.com/" + id, distance);
    }

    @Test
    void 키가_없으면_카카오를_부르지_않고_설정_안내() {
        when(kakao.configured()).thenReturn(false);

        PlaceDtos.Search s = service.search(1, 1, "FOOD", null, null, null, "distance", 1);

        assertThat(s.state()).isEqualTo("NO_KEY");
        assertThat(s.message()).contains("KAKAO_REST_KEY");
        assertThat(s.area()).isEqualTo("강릉");
        verify(kakao, never()).locate(anyString());
    }

    @Test
    void 키가_막히면_안내_문구로_바꾼다() {
        when(kakao.configured()).thenReturn(true);
        when(kakao.locate("강릉")).thenThrow(new PlaceApiException(PlaceApiException.Kind.KEY_REJECTED, "HTTP 401"));

        PlaceDtos.Search s = service.search(1, 1, "FOOD", null, null, null, "distance", 1);

        assertThat(s.state()).isEqualTo("KEY_REJECTED");
        assertThat(s.message()).isEqualTo(PlaceService.KAKAO_REJECTED);
    }

    @Test
    void 여러_곳을_적은_여행지는_첫_곳을_기본_지역으로() {
        assertThat(PlaceService.primaryArea("강릉·속초")).isEqualTo("강릉");
        assertThat(PlaceService.primaryArea("부산, 경주")).isEqualTo("부산");
        assertThat(PlaceService.primaryArea("제주")).isEqualTo("제주");
        assertThat(PlaceService.primaryArea("·속초")).isEqualTo("속초");
        assertThat(PlaceService.primaryArea("·")).isNull();
        assertThat(PlaceService.primaryArea("/ ,")).isNull();
    }

    @Test
    void 지역을_못_찾으면_NO_AREA() {
        when(kakao.configured()).thenReturn(true);
        when(kakao.locate("없는곳")).thenReturn(null);

        assertThat(service.search(1, 1, "SIGHT", null, "없는곳", null, "distance", 1).state()).isEqualTo("NO_AREA");
    }

    @Test
    void 이름순은_받은_결과를_가나다로_정렬하고_저장한_곳을_표시한다() {
        when(kakao.configured()).thenReturn(true);
        when(kakao.locate("강릉")).thenReturn(new KakaoLocalClient.Point(37.75, 128.9, "강릉"));
        when(kakao.search(eq("순두부"), eq("FD6"), any(), eq(false), eq(1))).thenReturn(new KakaoLocalClient.Page(
                List.of(doc("2", "하늘순두부", 300), doc("1", "가람순두부", 900)), true, 2));
        when(repo.savedIds(1)).thenReturn(Map.of("KAKAO:1", 55L));

        PlaceDtos.Search s = service.search(1, 1, "FOOD", null, null, "순두부", "name", 1);

        assertThat(s.state()).isEqualTo("READY");
        assertThat(s.places()).extracting(PlaceDtos.Place::name).containsExactly("가람순두부", "하늘순두부");
        assertThat(s.places().get(0).savedId()).isEqualTo(55L);
        assertThat(s.places().get(1).savedId()).isNull();
    }

    @Test
    void 종류에_없는_분류는_거부한다() {
        assertThatThrownBy(() -> service.search(1, 1, "STAY", "FD6", null, null, "distance", 1))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.search(1, 1, "SHOP", null, null, null, "distance", 1))
                .isInstanceOf(BusinessException.class);
        verify(kakao, never()).search(any(), any(), any(), anyBoolean(), anyInt());
    }

    @Test
    void 관광공사_장소는_좌표가_500m_안일_때만_같은_곳으로_본다() {
        var far = new TourApiClient.Item("1", "12", "경포해변", 37.80, 128.90, null); // 약 5.5km
        var near = new TourApiClient.Item("2", "12", "경포해변", 37.7552, 128.8960, null);

        assertThat(PlaceService.pick(List.of(far, near), "경포해변", 37.7550, 128.8960)).isEqualTo(near);
        assertThat(PlaceService.pick(List.of(far), "경포해변", 37.7550, 128.8960)).isNull();
    }

    @Test
    void 관광공사_키가_없으면_부르지_않는다() {
        when(tour.configured()).thenReturn(false);

        assertThat(service.detail(1, 1, "경포해변", 37.75, 128.89).state()).isEqualTo("NO_KEY");
        verify(tour, never()).searchKeyword(anyString());
    }

    @Test
    void 관광공사_소개_칸은_값이_있는_것만_HTML_을_벗겨서() {
        var n = JsonMapper.builder().build().readTree("""
                {"usetime":"09:00~18:00<br>입장 마감 17:30","restdate":"","parking":"가능 &amp; 무료"}""");

        List<PlaceDtos.Fact> facts = PlaceService.facts("12", n);

        assertThat(facts).extracting(PlaceDtos.Fact::label).containsExactly("이용 시간", "주차");
        assertThat(facts.get(0).value()).isEqualTo("09:00~18:00\n입장 마감 17:30");
        assertThat(facts.get(1).value()).isEqualTo("가능 & 무료");
    }

    @Test
    void 즐겨찾기는_카카오_결과_모양만_받는다() {
        var ok = new PlaceDtos.SaveRequest("KAKAO", "12345", "FOOD", "가람", null, null, null, null, 37.7, 128.9,
                "http://place.map.kakao.com/12345", null);
        PlaceService.validate(ok);

        assertThatThrownBy(() -> PlaceService.validate(new PlaceDtos.SaveRequest("KAKAO", "12345", "FOOD", "가람", null,
                null, null, null, 37.7, 128.9, "https://evil.example/12345", null))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PlaceService.validate(new PlaceDtos.SaveRequest("GOOGLE", "12345", "FOOD", "가람", null,
                null, null, null, 37.7, 128.9, null, null))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PlaceService.validate(new PlaceDtos.SaveRequest("KAKAO", "12345", "FOOD", "가람", null,
                null, null, null, 37.7, 128.9, null, "http://tracker.example/a.png"))).isInstanceOf(BusinessException.class);
    }

    @Test
    void 카카오_응답을_그대로_읽는다() {
        KakaoLocalClient client = new KakaoLocalClient("", "https://dapi.kakao.com");
        String body = """
                {"documents":[{"id":"26338954","place_name":"초당순두부","category_name":"음식점 > 한식",
                  "category_group_code":"FD6","phone":"","address_name":"강원 강릉시 초당동 1",
                  "road_address_name":"","x":"128.91","y":"37.79","place_url":"http://place.map.kakao.com/26338954",
                  "distance":"812"}],
                 "meta":{"is_end":false,"pageable_count":45,"total_count":120}}""";

        KakaoLocalClient.Page page = client.parse(new KakaoLocalClient.Response(200, body));

        assertThat(page.end()).isFalse();
        assertThat(page.total()).isEqualTo(45);
        KakaoLocalClient.Doc d = page.docs().get(0);
        assertThat(d.name()).isEqualTo("초당순두부");
        assertThat(d.phone()).isNull(); // 빈 값은 지어내지 않고 비워요
        assertThat(d.roadAddress()).isNull();
        assertThat(d.lat()).isEqualTo(37.79);
        assertThat(d.lng()).isEqualTo(128.91);
        assertThat(d.distance()).isEqualTo(812);
    }

    @Test
    void 카카오_권한_오류는_KEY_REJECTED() {
        KakaoLocalClient client = new KakaoLocalClient("", "https://dapi.kakao.com");

        assertThatThrownBy(() -> client.parse(new KakaoLocalClient.Response(403,
                "{\"errorType\":\"NotAuthorizedError\",\"message\":\"App disabled OPEN_MAP_AND_LOCAL service.\"}")))
                .isInstanceOf(PlaceApiException.class)
                .extracting(e -> ((PlaceApiException) e).kind()).isEqualTo(PlaceApiException.Kind.KEY_REJECTED);
    }

    @Test
    void 관광공사_응답은_빈_결과와_키_오류를_구분한다() {
        TourApiClient client = new TourApiClient("", "https://apis.data.go.kr/B551011/KorService2");

        assertThat(client.items("""
                {"response":{"header":{"resultCode":"0000","resultMsg":"OK"},"body":{"items":"","numOfRows":10,"pageNo":1,"totalCount":0}}}""")).isEmpty();
        assertThat(client.items("""
                {"response":{"header":{"resultCode":"0000","resultMsg":"OK"},"body":{"items":{"item":[{"contentid":"1"},{"contentid":"2"}]}}}}""")).hasSize(2);
        assertThatThrownBy(() -> client.items("""
                <OpenAPI_ServiceResponse><cmmMsgHeader><errMsg>SERVICE ERROR</errMsg><returnAuthMsg>SERVICE_KEY_IS_NOT_REGISTERED_ERROR</returnAuthMsg><returnReasonCode>30</returnReasonCode></cmmMsgHeader></OpenAPI_ServiceResponse>"""))
                .isInstanceOf(PlaceApiException.class)
                .extracting(e -> ((PlaceApiException) e).kind()).isEqualTo(PlaceApiException.Kind.KEY_REJECTED);
        // 일시 장애 때 오는 빈 응답은 "정보 없음"이 아니에요
        assertThatThrownBy(() -> client.items("{}")).isInstanceOf(PlaceApiException.class)
                .extracting(e -> ((PlaceApiException) e).kind()).isEqualTo(PlaceApiException.Kind.ERROR);
        assertThat(TourApiClient.https("http://tong.visitkorea.or.kr/a.jpg")).isEqualTo("https://tong.visitkorea.or.kr/a.jpg");
    }

    private static KakaoLocalClient.Doc act(String id, String name, String category, int distance) {
        return new KakaoLocalClient.Doc(id, name, category, null, null, "강원 강릉시", null, 37.75, 128.9,
                "http://place.map.kakao.com/" + id, distance);
    }

    @Test
    void 액티비티는_여러_낱말로_찾아_레저_체험만_가까운_순으로() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(37.75, 128.9, "강릉");
        when(kakao.locate("강릉")).thenReturn(center);
        when(kakao.search(anyString(), isNull(), eq(center), eq(true), eq(1)))
                .thenReturn(new KakaoLocalClient.Page(List.of(), true, 0));
        when(kakao.search(eq("체험"), isNull(), eq(center), eq(true), eq(1))).thenReturn(new KakaoLocalClient.Page(List.of(
                act("1", "바다배낚시체험", "스포츠,레저 > 낚시", 900),
                act("2", "진로체험센터", "교육,학문 > 학원", 100)), true, 2));
        when(kakao.search(eq("서핑"), isNull(), eq(center), eq(true), eq(1))).thenReturn(new KakaoLocalClient.Page(List.of(
                act("3", "서핑스쿨", "스포츠,레저 > 수영,수상 > 서핑", 300),
                act("1", "바다배낚시체험", "스포츠,레저 > 낚시", 900)), true, 2));

        PlaceDtos.Search s = service.search(1, 1, "SIGHT", PlaceService.ACTIVITY, null, null, "distance", 1);

        assertThat(s.state()).isEqualTo("READY");
        assertThat(s.places()).extracting(PlaceDtos.Place::name).containsExactly("서핑스쿨", "바다배낚시체험");
        assertThat(s.places()).allMatch(p -> p.kind().equals("SIGHT"));
        assertThat(s.end()).isTrue();
    }

    @Test
    void 액티비티에_사격장이_나오고_활터는_빼며_한_분류가_목록을_다_차지하지_않는다() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(35.18, 129.07, "부산");
        when(kakao.locate("강릉")).thenReturn(center);
        when(kakao.search(anyString(), isNull(), eq(center), eq(true), eq(1)))
                .thenReturn(new KakaoLocalClient.Page(List.of(), true, 0));
        String range = "스포츠,레저 > 스포츠시설 > 사격,궁도";
        when(kakao.search(eq("사격"), isNull(), eq(center), eq(true), eq(1))).thenReturn(new KakaoLocalClient.Page(List.of(
                act("1", "사직정", range, 100), act("2", "부산실탄사격장", range, 900)), true, 2));
        when(kakao.search(eq("클라이밍"), isNull(), eq(center), eq(true), eq(1))).thenReturn(new KakaoLocalClient.Page(
                java.util.stream.IntStream.range(10, 25)
                        .mapToObj(i -> act("" + i, "클라이밍" + i, "스포츠,레저 > 클라이밍", i)).toList(), true, 15));

        PlaceDtos.Search s = service.search(1, 1, "SIGHT", PlaceService.ACTIVITY, null, null, "distance", 1);

        assertThat(s.places()).extracting(PlaceDtos.Place::name).contains("부산실탄사격장", "클라이밍10")
                .doesNotContain("사직정", "클라이밍24");
        assertThat(s.places()).hasSize(9);
    }

    @Test
    void 이름_일부만_적어도_글자를_줄여_찾고_적은_말이_든_곳만_남긴다() {
        List<String> asked = new java.util.ArrayList<>();
        java.util.function.Function<String, List<KakaoLocalClient.Doc>> kakaoLike = q -> {
            asked.add(q);
            return q.equals("88실") ? List.of(act("1", "88실탄사격장", "스포츠,레저", 700), act("2", "88실외연습장", "교통", 900))
                    : List.of();
        };

        assertThat(PlaceService.partial("88 실탄", q -> kakaoLike.apply(q.replace(" ", ""))))
                .extracting(KakaoLocalClient.Doc::name).containsExactly("88실탄사격장");
        assertThat(PlaceService.partial("88실탄", kakaoLike)).hasSize(1);
        asked.clear();
        assertThat(PlaceService.partial("없는이름", kakaoLike)).isEmpty();
        assertThat(asked).containsExactly("없는이", "없는");
        assertThat(PlaceService.partial("실탄", kakaoLike)).isEmpty(); // 한 글자로는 찾지 않아요
        assertThat(PlaceService.partial(null, kakaoLike)).isEmpty();
    }

    @Test
    void 줄여도_못_찾으면_근처_액티비티_이름에서_찾는다() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(33.5, 126.53, "제주시청");
        when(kakao.locate("강릉")).thenReturn(center);
        when(kakao.search(anyString(), isNull(), eq(center), eq(true), eq(1)))
                .thenReturn(new KakaoLocalClient.Page(List.of(), true, 0));
        when(kakao.search(eq("사격"), isNull(), eq(center), eq(true), eq(1))).thenReturn(new KakaoLocalClient.Page(List.of(
                act("1", "88실탄사격장", "스포츠,레저 > 스포츠시설 > 사격,궁도", 700),
                act("2", "하이드아웃", "스포츠,레저 > 스포츠시설 > 사격,궁도", 900)), true, 2));

        for (int i = 0; i < 2; i++) {
            assertThat(service.search(1, 1, "SIGHT", PlaceService.ACTIVITY, null, "실탄", "distance", 1).places())
                    .extracting(PlaceDtos.Place::name).containsExactly("88실탄사격장");
        }
        verify(kakao, org.mockito.Mockito.times(1)).search(eq("사격"), isNull(), eq(center), eq(true), eq(1)); // 기억해 둔 것을 써요
    }

    @Test
    void 한_글자만_적으면_근처_장소_이름에서도_찾아_보탠다() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(33.5, 126.53, "제주시청");
        when(kakao.locate("강릉")).thenReturn(center);
        when(kakao.search("돼", "FD6", center, true, 1)).thenReturn(new KakaoLocalClient.Page(
                List.of(doc("1", "먼돼지집", 900)), true, 1));
        when(kakao.search(null, "FD6", center, true, 1)).thenReturn(new KakaoLocalClient.Page(List.of(
                doc("1", "먼돼지집", 900), doc("2", "88돼지", 300), doc("3", "국수집", 100)), true, 3));

        PlaceDtos.Search s = service.search(1, 1, "FOOD", null, null, "돼", "distance", 1);

        assertThat(s.places()).extracting(PlaceDtos.Place::name).containsExactly("88돼지", "먼돼지집");
    }

    @Test
    void 액티비티_낱말_일부만_실패하면_찾은_것을_보여_주고_모두_실패하면_첫_오류() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(37.75, 128.9, "강릉");
        when(kakao.locate("강릉")).thenReturn(center);
        PlaceApiException limit = new PlaceApiException(PlaceApiException.Kind.LIMIT, "HTTP 429");
        when(kakao.search(anyString(), isNull(), eq(center), eq(true), eq(1))).thenThrow(limit);

        assertThat(service.search(1, 1, "SIGHT", PlaceService.ACTIVITY, null, null, "distance", 1).state())
                .isEqualTo("LIMIT");

        org.mockito.Mockito.doReturn(new KakaoLocalClient.Page(
                        List.of(act("3", "서핑스쿨", "스포츠,레저 > 수영,수상 > 서핑", 300)), true, 1))
                .when(kakao).search(eq("서핑"), isNull(), eq(center), eq(true), eq(1));
        PlaceDtos.Search s = service.search(1, 1, "SIGHT", PlaceService.ACTIVITY, null, null, "distance", 1);

        assertThat(s.state()).isEqualTo("READY");
        assertThat(s.places()).extracting(PlaceDtos.Place::name).containsExactly("서핑스쿨");
    }

    @Test
    void 교통은_검색어가_있으면_전국에서_찾고_타고_내리는_곳만_남긴다() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(37.75, 128.9, "강릉");
        when(kakao.locate("강릉")).thenReturn(center);
        when(kakao.searchEverywhere("서울역", center)).thenReturn(List.of(
                act("1", "서울역 1호선", "교통,수송 > 지하철,전철 > 수도권1호선", 171000),
                act("2", "서울역 주차장", "교통,수송 > 교통시설 > 주차장", 171000),
                act("3", "서울역", "교통,수송 > 기차,철도 > 기차역 > KTX정차역", 171335)));

        PlaceDtos.Search s = service.search(1, 1, "TRANSPORT", null, null, "서울역", "distance", 1);

        assertThat(s.state()).isEqualTo("READY");
        assertThat(s.places()).extracting(PlaceDtos.Place::name).containsExactly("서울역");
        assertThat(s.places().get(0).kind()).isEqualTo("TRANSPORT");
        assertThat(s.center()).isNull(); // 20km 안내가 나오지 않게
        verify(kakao, never()).search(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void 교통은_검색어가_없으면_기준점_근처에서_가까운_순으로() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(37.75, 128.9, "강릉");
        when(kakao.locate("강릉")).thenReturn(center);
        when(kakao.search(anyString(), isNull(), eq(center), eq(false), eq(1)))
                .thenReturn(new KakaoLocalClient.Page(List.of(), true, 0));
        when(kakao.search(eq("기차역"), isNull(), eq(center), eq(false), eq(1))).thenReturn(new KakaoLocalClient.Page(List.of(
                act("1", "정동진역", "교통,수송 > 기차,철도 > 기차역 > KTX정차역", 13791),
                act("2", "강릉역", "교통,수송 > 기차,철도 > 기차역 > KTX정차역", 1435),
                act("3", "남강릉신호장", "교통,수송 > 기차,철도 > 기차역", 4144),
                act("4", "옛역 (폐역)", "교통,수송 > 기차,철도 > 기차역 > 폐역", 10)), true, 4));

        PlaceDtos.Search s = service.search(1, 1, "TRANSPORT", null, null, null, "distance", 1);

        assertThat(s.places()).extracting(PlaceDtos.Place::name).containsExactly("강릉역", "정동진역");
        assertThat(s.center()).isNotNull();
    }

    @Test
    void 공항이라고만_적으면_근처_공항도_함께_찾는다() {
        when(kakao.configured()).thenReturn(true);
        KakaoLocalClient.Point center = new KakaoLocalClient.Point(35.18, 129.07, "강릉");
        when(kakao.locate("강릉")).thenReturn(center);
        when(kakao.search("공항", null, center, false, 1)).thenReturn(new KakaoLocalClient.Page(List.of(
                act("1", "김해국제공항 국내선청사", "교통,수송 > 교통시설 > 공항", 11597),
                act("2", "대한항공라운지", "교통,수송 > 교통시설 > 공항 > 공항라운지", 11664)), true, 2));
        when(kakao.searchEverywhere("공항", center)).thenReturn(List.of(
                act("3", "울산공항", "교통,수송 > 교통시설 > 공항", 52500)));

        PlaceDtos.Search s = service.search(1, 1, "TRANSPORT", null, null, "공항", "distance", 1);

        assertThat(s.places()).extracting(PlaceDtos.Place::name).containsExactly("김해국제공항 국내선청사", "울산공항");
    }

    @Test
    void KTX_로_적으면_역_이름으로_바꿔_찾는다() {
        assertThat(PlaceService.transportWord("KTX")).isEqualTo("기차역");
        assertThat(PlaceService.transportWord("부산 ktx")).isEqualTo("부산역");
        assertThat(PlaceService.transportWord("KTX 부산역")).isEqualTo("부산역");
        assertThat(PlaceService.transportWord("강릉 ktx역")).isEqualTo("강릉역");
        assertThat(PlaceService.transportWord("김포공항")).isEqualTo("김포공항");
    }

    @Test
    void 키_때문에_요청을_못_만들면_키를_남기지_않고_KEY_REJECTED() {
        assertRejected(() -> new KakaoLocalClient("secret\nkey", "https://dapi.kakao.com").locate("강릉"));
        assertRejected(() -> new TourApiClient("secret%zz key", "https://example.test").searchKeyword("경포대"));
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(PlaceApiException.class, e -> {
            assertThat(e.kind()).isEqualTo(PlaceApiException.Kind.KEY_REJECTED);
            assertThat(e.getMessage()).doesNotContain("secret");
            assertThat(e.getCause()).isNull();
        });
    }

    @Test
    void 지도에서_지우면_그_장소로_넣은_일정도_지운다() {
        when(repo.find(1, 5)).thenReturn(java.util.Optional.of(5L));

        service.delete(1, 1, 5, true, null);
        verify(repo).deleteSchedulesOf(1, 5);
        verify(repo).delete(1, 5);
        verify(repo, never()).unfavorite(anyLong(), anyLong());
    }

    @Test
    void 즐겨찾기에서_빼면_일정은_남는다() {
        when(repo.find(1, 5)).thenReturn(java.util.Optional.of(5L));

        service.delete(1, 1, 5);
        verify(repo, never()).deleteSchedulesOf(anyLong(), anyLong());
        verify(repo, never()).delete(anyLong(), anyLong());
        verify(repo).unfavorite(1, 5);
    }

    @Test
    void 지도_장소는_여행_팀인지_확인하고_일정_장소까지_보여_준다() {
        var spot = new PlaceDtos.Saved(1, "KAKAO", "a", "FOOD", "초당순두부", null, null, null, null, 37.79, 128.91, null,
                null, "서연", 1, false);
        when(repo.listOnMap(1)).thenReturn(List.of(spot));

        assertThat(service.onMap(1, 1)).containsExactly(spot);
        verify(trip).requireTravel(1, 1);
    }

    // ── 기준점 ───────────────────────────────────

    @Test
    void 시군청_찾는_검색어() {
        assertThat(KakaoLocalClient.hallQueries("강원특별자치도 강릉시")).containsExactly("강원특별자치도 강릉시청");
        assertThat(KakaoLocalClient.hallQueries("제주특별자치도")).containsExactly("제주특별자치도청");
        assertThat(KakaoLocalClient.hallQueries("부산")).containsExactly("부산시청", "부산군청");
    }

    @Test
    void 행정기관이고_청으로_끝나야_시군청() {
        KakaoLocalClient.Doc hall = new KakaoLocalClient.Doc("1", "강릉시청", "사회,공공기관 > 행정기관 > 시청", "PO3", null,
                "강원 강릉시 홍제동", "강원 강릉시 강릉대로 33", 37.75, 128.87, null, null);
        KakaoLocalClient.Doc annex = new KakaoLocalClient.Doc("2", "강릉시청 별관", "사회,공공기관 > 행정기관 > 시청", "PO3", null,
                null, null, 37.75, 128.87, null, null);
        KakaoLocalClient.Doc cafe = new KakaoLocalClient.Doc("3", "시청", "음식점 > 카페", "CE7", null, null, null, 37.7, 128.8,
                null, null);
        assertThat(KakaoLocalClient.isHall(hall)).isTrue();
        assertThat(KakaoLocalClient.isHall(annex)).isFalse();
        assertThat(KakaoLocalClient.isHall(cafe)).isFalse();
    }

    @Test
    void 직접_고른_기준점이_있으면_그_점에서_찾고_결과에_기준점을_담는다() {
        when(kakao.configured()).thenReturn(true);
        when(kakao.search(isNull(), eq("FD6"), any(), eq(true), eq(1))).thenReturn(new KakaoLocalClient.Page(
                List.of(doc("1", "가람순두부", 300)), true, 1));
        when(repo.savedIds(1)).thenReturn(Map.of());

        PlaceDtos.Search s = service.search(1, 1, "FOOD", null, null, null, "distance", 1, 37.79, 128.91, "경포해변");

        assertThat(s.state()).isEqualTo("READY");
        assertThat(s.center().name()).isEqualTo("경포해변");
        assertThat(s.center().type()).isEqualTo("PICKED");
        assertThat(s.center().lat()).isEqualTo(37.79);
        verify(kakao, never()).locate(anyString());
    }

    @Test
    void 한국_밖_좌표는_무시하고_지역의_기준점을_쓴다() {
        when(kakao.configured()).thenReturn(true);
        when(kakao.locate("강릉")).thenReturn(new KakaoLocalClient.Point(37.75, 128.87, "강릉시청", "강원 강릉시 강릉대로 33", "HALL"));
        when(kakao.search(isNull(), eq("FD6"), any(), eq(true), eq(1))).thenReturn(new KakaoLocalClient.Page(List.of(), true, 0));
        when(repo.savedIds(1)).thenReturn(Map.of());

        PlaceDtos.Search s = service.search(1, 1, "FOOD", null, null, null, "distance", 1, 10.0, 10.0, "먼 곳");

        assertThat(s.center().name()).isEqualTo("강릉시청");
        assertThat(s.center().type()).isEqualTo("HALL");
        assertThat(PlaceService.picked(37.5, null, "x")).isNull();
    }

    @Test
    void 기준점_후보는_기본_기준점_검색한_곳_저장한_숙소_순서이고_같은_곳은_한_번만() {
        when(kakao.configured()).thenReturn(true);
        when(kakao.locate("강릉")).thenReturn(new KakaoLocalClient.Point(37.75, 128.87, "강릉시청", "강원 강릉시 강릉대로 33", "HALL"));
        when(kakao.keyword("강릉", 6)).thenReturn(List.of(
                new KakaoLocalClient.Doc("9", "강릉시청", "행정기관", null, null, null, null, 37.75, 128.87, null, null),
                new KakaoLocalClient.Doc("8", "강릉역", "교통", null, null, "강원 강릉시 교동", null, 37.76, 128.90, null, null)));
        when(repo.listOnMap(1)).thenReturn(List.of(
                new PlaceDtos.Saved(1, "KAKAO", "a", "FOOD", "초당순두부", null, null, "강원 강릉시", null, 37.79, 128.91, null, null, "서연", 0),
                new PlaceDtos.Saved(2, "KAKAO", "b", "STAY", "경포호텔", null, null, "강원 강릉시", null, 37.80, 128.90, null, null, "서연", 0)));

        PlaceDtos.Centers c = service.centers(1, 1, null);

        assertThat(c.state()).isEqualTo("READY");
        assertThat(c.area()).isEqualTo("강릉");
        assertThat(c.centers()).extracting(PlaceDtos.Center::name).containsExactly("강릉시청", "강릉역", "경포호텔", "초당순두부");
        assertThat(c.centers()).extracting(PlaceDtos.Center::type).containsExactly("HALL", "PLACE", "SAVED", "SAVED");
    }

    @Test
    void 키가_없어도_저장한_장소는_기준점_후보로_보여_준다() {
        when(kakao.configured()).thenReturn(false);
        when(repo.listOnMap(1)).thenReturn(List.of(
                new PlaceDtos.Saved(2, "KAKAO", "b", "STAY", "경포호텔", null, null, "강원 강릉시", null, 37.80, 128.90, null, null, "서연", 0)));

        PlaceDtos.Centers c = service.centers(1, 1, "강릉");

        assertThat(c.state()).isEqualTo("NO_KEY");
        assertThat(c.centers()).extracting(PlaceDtos.Center::name).containsExactly("경포호텔");
        verify(kakao, never()).locate(anyString());
    }

    @Test
    void 여행지를_안_정했어도_고른_기준점이_있으면_그_둘레에서_찾는다() {
        when(trip.info(1, 1)).thenReturn(new TripDtos.Info(1, null, null, null, null, null, 0, null, true));
        when(kakao.configured()).thenReturn(true);
        when(kakao.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new KakaoLocalClient.Page(List.of(doc("1", "초당순두부", 100)), true, 1));

        var found = service.search(1, 1, "FOOD", null, null, "초당순두부", "distance", 1, 37.7, 128.9, "초당");
        assertThat(found.state()).isEqualTo("READY");
        assertThat(found.places()).hasSize(1);

        assertThat(service.search(1, 1, "FOOD", null, null, "초당순두부", "distance", 1).state()).isEqualTo("NO_AREA");
    }

    @Test
    void 확인한_뒤에_팀원이_넣은_일정이_있으면_지우지_않고_알린다() {
        when(repo.find(1, 5)).thenReturn(java.util.Optional.of(5L));
        when(repo.lockSchedulesOf(1, 5)).thenReturn(List.of(10L, 11L));

        assertThatThrownBy(() -> service.delete(1, 1, 5, true, List.of(10L)))
                .isInstanceOf(com.orbit.common.ApiException.class).hasMessage(PlaceService.SCHEDULE_CHANGED);
        verify(repo, never()).deleteSchedulesOf(anyLong(), anyLong());

        service.delete(1, 1, 5, true, List.of(11L, 10L));
        verify(repo).delete(1, 5);
    }

    @Test
    void 한_사람이_장소를_너무_많이_찾으면_잠깐_막는다() {
        PlaceLimiter limiter = new PlaceLimiter(() -> 0L);
        for (int i = 0; i < PlaceLimiter.DETAIL_PER_MINUTE; i++) {
            limiter.detail(1);
        }
        assertThatThrownBy(() -> limiter.detail(1)).isInstanceOf(com.orbit.common.error.BusinessException.class);
        limiter.detail(2); // 다른 사람은 그대로
        limiter.search(1); // 찾기는 따로 세요
    }
}

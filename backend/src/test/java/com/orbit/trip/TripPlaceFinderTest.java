package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 여행 도우미의 장소 찾기 (카카오는 Mockito) */
class TripPlaceFinderTest {

    private static final KakaoLocalClient.Point GANGNEUNG = point(37.752, 128.876, "강릉시청",
            "강원특별자치도 강릉시 강릉대로 33", "HALL");
    private static final KakaoLocalClient.Point SOKCHO = point(38.207, 128.592, "속초시청",
            "강원특별자치도 속초시 중앙로 183", "HALL");

    private KakaoLocalClient kakao;
    private TripPlaceFinder finder;

    @BeforeEach
    void setUp() {
        kakao = mock(KakaoLocalClient.class);
        finder = new TripPlaceFinder(kakao);
        when(kakao.search(any(), any(), any(), anyBoolean(), anyInt())).thenReturn(page());
        when(kakao.locate("강릉")).thenReturn(GANGNEUNG);
        when(kakao.locate("속초")).thenReturn(SOKCHO);
    }

    private static KakaoLocalClient.Point point(double lat, double lng, String name, String address, String type) {
        return new KakaoLocalClient.Point(lat, lng, name, address, type);
    }

    private static KakaoLocalClient.Doc doc(String id, String name, String code, String address, Double lat,
                                            Double lng) {
        return new KakaoLocalClient.Doc(id, name, "음식점 > 한식", code, null, address, null, lat, lng, null, null);
    }

    private static KakaoLocalClient.Doc doc(String id, String name) {
        return doc(id, name, "FD6", "강원특별자치도 강릉시 초당동", 37.79, 128.91);
    }

    private static KakaoLocalClient.Page page(KakaoLocalClient.Doc... docs) {
        return new KakaoLocalClient.Page(List.of(docs), true, docs.length);
    }

    private static TripPlaceFinder.Search food(String area, String query) {
        return new TripPlaceFinder.Search(area, query, "FOOD");
    }

    private static PlaceDtos.Saved saved(String name, double lat, double lng) {
        return new PlaceDtos.Saved(1, "KAKAO", "1", "SIGHT", name, null, null, "강릉시", null, lat, lng, null, null,
                null, 0);
    }

    private TripPlaceFinder.Session gangneung() {
        return finder.open("강릉·속초", List.of());
    }

    // ── 기준점 ───────────────────────────────────

    @Test
    void 곳을_안_정하면_여행지_첫_곳에서_정확도_순으로_찾는다() {
        when(kakao.search("순두부", "FD6", GANGNEUNG, false, 1)).thenReturn(page(doc("1", "순두부집")));

        var out = gangneung().candidates(List.of(food("", "순두부")));

        assertThat(out).extracting(c -> c.doc().name()).containsExactly("순두부집");
        assertThat(out.get(0).from()).isEmpty();
        verify(kakao, never()).locate("속초"); // 필요할 때만 찾아요
    }

    @Test
    void 저장한_장소_이름이면_그_좌표에서_가까운_순으로_찾는다() {
        finder.open("강릉", List.of(saved("안목 해변", 37.77, 128.95)))
                .candidates(List.of(food("안목해변", "카페")));

        verify(kakao).search(eq("카페"), eq("FD6"),
                eq(point(37.77, 128.95, "안목 해변", "강릉시", "SAVED")), eq(true), eq(1));
        verify(kakao, never()).locate("안목해변");
    }

    @Test
    void 시_이름이면_시청에서_정확도_순() {
        gangneung().candidates(List.of(food("속초", "해산물")));

        verify(kakao).search("해산물", "FD6", SOKCHO, false, 1);
    }

    @Test
    void 여러_곳에_있는_동네_이름은_여행지를_붙여_찾는다() {
        KakaoLocalClient.Point chuncheon = point(37.881, 127.730, "춘천시청", "강원특별자치도 춘천시", "HALL");
        KakaoLocalClient.Point suwon = point(37.27, 127.01, "교동", "경기 수원시 팔달구 교동", "AREA");
        KakaoLocalClient.Point here = point(37.88, 127.72, "춘천 교동", "강원특별자치도 춘천시 교동", "AREA");
        when(kakao.locate("춘천")).thenReturn(chuncheon);
        when(kakao.locate("교동")).thenReturn(suwon);
        when(kakao.locate("춘천 교동")).thenReturn(here);

        finder.open("춘천", List.of()).candidates(List.of(food("교동", "맛집")));

        verify(kakao).search("맛집", "FD6", here, false, 1);
    }

    @Test
    void 장소로_찾은_곳은_가까운_순이고_여행지_이름이_이미_있으면_그대로_찾는다() {
        KakaoLocalClient.Point beach = point(37.77, 128.95, "안목해변", "강원특별자치도 강릉시", "PLACE");
        when(kakao.locate("강릉 안목")).thenReturn(beach);

        finder.open("강릉", List.of()).candidates(List.of(food("강릉 안목", "카페")));

        verify(kakao).search("카페", "FD6", beach, true, 1);
        verify(kakao, never()).locate("강릉 강릉 안목");
    }

    @Test
    void 여행지를_붙여서_못_찾으면_그_이름만으로_찾은_가까운_곳() {
        KakaoLocalClient.Point market = point(37.75, 128.89, "중앙시장", "강원특별자치도 강릉시", "PLACE");
        when(kakao.locate("중앙시장")).thenReturn(market);

        finder.open("강릉", List.of()).candidates(List.of(food("중앙시장", "닭강정")));

        verify(kakao).search("닭강정", "FD6", market, true, 1);
    }

    @Test
    void 다른_지역만_나오면_여행지에서_찾는다() {
        when(kakao.locate("성산")).thenReturn(point(37.56, 126.91, "성산동", "서울 마포구 성산동", "AREA"));

        finder.open("강릉", List.of()).candidates(List.of(food("성산", "맛집")));

        verify(kakao).search("맛집", "FD6", GANGNEUNG, false, 1);
    }

    @Test
    void 여행지가_미정이면_곳을_정한_검색만_한다() {
        KakaoLocalClient.Point seoul = point(37.566, 126.978, "서울시청", "서울 중구", "HALL");
        KakaoLocalClient.Point dong = point(37.55, 126.92, "연남동", "서울 마포구", "AREA");
        when(kakao.locate("서울")).thenReturn(seoul);
        when(kakao.locate("연남동")).thenReturn(dong);

        finder.open("", List.of()).candidates(List.of(food("", "순두부"), food("서울", "냉면"), food("연남동", "카페")));

        verify(kakao, never()).search(eq("순두부"), any(), any(), anyBoolean(), anyInt());
        verify(kakao).search("냉면", "FD6", seoul, false, 1);
        verify(kakao).search("카페", "FD6", dong, false, 1);
    }

    @Test
    void 기준점을_정하다_실패하면_그_검색만_건너뛴다() {
        when(kakao.locate("어딘가")).thenThrow(new PlaceApiException(PlaceApiException.Kind.ERROR, "실패"));
        when(kakao.search("순두부", "FD6", GANGNEUNG, false, 1)).thenReturn(page(doc("1", "순두부집")));

        var out = gangneung().candidates(List.of(food("어딘가", "카페"), food("", "순두부")));

        assertThat(out).hasSize(1);
    }

    @Test
    void 같은_지역은_한_번만_찾는다() {
        var session = gangneung();

        session.candidates(List.of(food("", "순두부"), food("", "해산물")));
        session.candidates(List.of(food("", "카페")));

        verify(kakao, times(1)).locate("강릉");
    }

    @Test
    void 곳_이름에_두_번째_여행지가_있으면_첫_여행지를_붙이지_않는다() {
        KakaoLocalClient.Point market = point(38.204, 128.590, "속초 중앙시장", "강원특별자치도 속초시", "PLACE");
        when(kakao.locate("속초 중앙시장")).thenReturn(market);
        when(kakao.locate("강릉 속초 중앙시장"))
                .thenReturn(point(37.75, 128.89, "강릉기름집", "강원특별자치도 강릉시", "PLACE"));

        gangneung().candidates(List.of(food("속초 중앙시장", "닭강정")));

        verify(kakao).search("닭강정", "FD6", market, true, 1);
        verify(kakao, never()).locate("강릉 속초 중앙시장");
        verify(kakao, never()).locate("속초 속초 중앙시장");
    }

    @Test
    void 여행지_이름이_있는_곳을_못_찾으면_붙여_찾지_않고_여행지에서_찾는다() {
        gangneung().candidates(List.of(food("속초 어딘가", "맛집")));

        verify(kakao, never()).locate("강릉 속초 어딘가");
        verify(kakao).search("맛집", "FD6", GANGNEUNG, false, 1);
    }

    // ── 어디서 찾았는지 ───────────────────────────────

    @Test
    void 가까운_순으로_찾았으면_거기서_직선거리를_알려_준다() {
        when(kakao.search(eq("카페"), any(), any(), eq(true), eq(1))).thenReturn(page(doc("1", "바다카페")));

        var out = finder.open("강릉", List.of(saved("안목해변", 37.7873, 128.91)))
                .candidates(List.of(food("안목해변", "카페")));

        assertThat(out.get(0).from()).isEqualTo("안목해변에서 직선 300m");
    }

    @Test
    void 정확도_순으로_찾았으면_그쪽이라고_알려_주고_이름은_20자까지() {
        String area = "아주아주아주아주아주아주아주아주아주아주 긴 동네";
        when(kakao.locate("강릉 교동")).thenReturn(point(37.76, 128.88, "교동", "강원특별자치도 강릉시 교동", "AREA"));
        when(kakao.locate("강릉 " + area))
                .thenReturn(point(37.76, 128.88, "긴 동네", "강원특별자치도 강릉시", "AREA"));
        when(kakao.search(eq("카페"), any(), any(), eq(false), eq(1))).thenReturn(page(doc("1", "교동카페")));
        when(kakao.search(eq("빵"), any(), any(), eq(false), eq(1))).thenReturn(page(doc("2", "빵집")));

        var out = finder.open("강릉", List.of()).candidates(List.of(food("교동", "카페"), food(area, "빵")));

        assertThat(out).extracting(TripPlaceFinder.Candidate::from)
                .containsExactly("교동 쪽", area.substring(0, 20) + " 쪽");
    }

    @Test
    void 곳을_못_찾아_여행지로_되돌아가면_빈_글() {
        when(kakao.search("카페", "FD6", GANGNEUNG, false, 1)).thenReturn(page(doc("1", "바다카페")));

        var out = finder.open("강릉", List.of()).candidates(List.of(food("없는 동네", "카페")));

        assertThat(out.get(0).from()).isEmpty();
    }

    // ── 검색어 ───────────────────────────────────

    @Test
    void 검색어가_비면_기본_낱말이고_ANY_는_건너뛴다() {
        gangneung().candidates(List.of(
                new TripPlaceFinder.Search("", "", "CULTURE"), new TripPlaceFinder.Search("", " ", "ACTIVITY"),
                new TripPlaceFinder.Search("", null, "ANY"), new TripPlaceFinder.Search("", "", "모름"),
                new TripPlaceFinder.Search("", "시장", null)));

        verify(kakao).search("박물관", "CT1", GANGNEUNG, false, 1);
        verify(kakao).search("박물관", null, GANGNEUNG, false, 1); // 결과가 없어서 분류 없이 한 번 더
        verify(kakao).search("체험", null, GANGNEUNG, false, 1);
        verify(kakao).search("시장", null, GANGNEUNG, false, 1);
        verify(kakao, times(4)).search(any(), any(), any(), anyBoolean(), anyInt());
    }

    @Test
    void 결과가_없으면_마지막_낱말로_그다음_분류_없이_다시_찾는다() {
        when(kakao.search("순두부", null, GANGNEUNG, false, 1)).thenReturn(page(doc("1", "순두부집")));

        var out = gangneung().candidates(List.of(food("", "저녁 순두부")));

        assertThat(out).hasSize(1);
        verify(kakao).search("저녁 순두부", "FD6", GANGNEUNG, false, 1);
        verify(kakao).search("순두부", "FD6", GANGNEUNG, false, 1);
        verify(kakao).search("순두부", null, GANGNEUNG, false, 1);
    }

    @Test
    void 주차장_주유소_좌표_없는_곳은_빼고_검색_하나에서_8곳까지() {
        List<KakaoLocalClient.Doc> docs = new ArrayList<>(List.of(
                doc("p", "순두부 주차장", "PK6", "강릉시", 37.7, 128.9),
                doc("o", "순두부 주유소", "OL7", "강릉시", 37.7, 128.9),
                doc("n", "좌표 없는 곳", "FD6", "강릉시", null, null),
                doc(null, "id 없는 곳")));
        IntStream.range(0, 10).forEach(i -> docs.add(doc("d" + i, "집" + i)));
        when(kakao.search("순두부", "FD6", GANGNEUNG, false, 1))
                .thenReturn(new KakaoLocalClient.Page(docs, true, docs.size()));

        var out = gangneung().candidates(List.of(food("", "순두부")));

        assertThat(out).extracting(c -> c.doc().id())
                .containsExactly("d0", "d1", "d2", "d3", "d4", "d5", "d6", "d7");
    }

    @Test
    void 겹치는_곳은_한_번만_넣고_32곳까지() {
        List<TripPlaceFinder.Search> searches = new ArrayList<>();
        for (int s = 0; s < 6; s++) {
            int base = s * 7; // 앞 검색과 한 곳씩 겹쳐요
            KakaoLocalClient.Doc[] docs = IntStream.range(0, 8)
                    .mapToObj(i -> doc("d" + (base + i), "집" + (base + i))).toArray(KakaoLocalClient.Doc[]::new);
            when(kakao.search("w" + s, "FD6", GANGNEUNG, false, 1)).thenReturn(page(docs));
            searches.add(food("", "w" + s));
        }

        var out = gangneung().candidates(searches);

        assertThat(out).hasSize(TripPlaceFinder.MAX_CANDIDATES);
        assertThat(out).extracting(c -> c.doc().id()).doesNotHaveDuplicates().startsWith("d0", "d1");
    }

    @Test
    void 검색_하나가_실패해도_나머지는_쓰고_모두_실패하면_빈_목록() {
        when(kakao.search("실패", "FD6", GANGNEUNG, false, 1))
                .thenThrow(new PlaceApiException(PlaceApiException.Kind.LIMIT, "한도"));
        when(kakao.search("순두부", "FD6", GANGNEUNG, false, 1)).thenReturn(page(doc("1", "순두부집")));

        assertThat(gangneung().candidates(List.of(food("", "실패"), food("", "순두부")))).hasSize(1);
        assertThat(gangneung().candidates(List.of(food("", "실패")))).isEmpty();
    }

    // ── 이름 확인 ───────────────────────────────────

    @Test
    void 이름이_다른_첫_결과는_받지_않고_똑같은_이름이_먼저() {
        when(kakao.findAll("초당순두부", GANGNEUNG, 5)).thenReturn(List.of(
                doc("1", "경포해물탕"), doc("2", "초당순두부 본점"), doc("3", "초당 순두부")));

        assertThat(gangneung().verify("", "초당순두부").id()).isEqualTo("3");
    }

    @Test
    void 주변에_없으면_전국에서_찾되_먼_곳의_같은_이름은_거른다() {
        when(kakao.findAll("강릉 순두부집", GANGNEUNG, 5)).thenReturn(List.of(doc("1", "다른 가게")));
        when(kakao.findAll("강릉 순두부집", null, 5))
                .thenReturn(List.of(doc("2", "순두부집", "FD6", "서울 중구", 37.566, 126.978)));

        assertThat(finder.open("강릉", List.of()).verify("강릉", "순두부집")).isNull();
    }

    @Test
    void 같은_시도면_100km_밖이어도_받는다() {
        when(kakao.findAll("순두부집", null, 5))
                .thenReturn(List.of(doc("2", "순두부집", "FD6", "강원특별자치도 화천군", 38.38, 127.5)));

        assertThat(finder.open("강릉", List.of()).verify("", "순두부집").id()).isEqualTo("2");
    }

    @Test
    void 두_번째_여행지의_100km_안이면_받는다() {
        when(kakao.locate("서울")).thenReturn(point(37.566, 126.978, "서울시청", "서울 중구", "HALL"));
        when(kakao.findAll("순두부집", null, 5))
                .thenReturn(List.of(doc("2", "순두부집", "FD6", "경기 고양시", 37.66, 126.83)));

        assertThat(finder.open("강릉, 서울", List.of()).verify(null, "순두부집").id()).isEqualTo("2");
    }

    @Test
    void 전국에서_같은_이름이_여럿이면_여행지에서_가까운_곳() {
        when(kakao.findAll("순두부집", null, 5)).thenReturn(List.of(
                doc("far", "순두부집", "FD6", "강원특별자치도 원주시", 37.34, 127.92),
                doc("close", "순두부집", "FD6", "강원특별자치도 강릉시", 37.75, 128.88)));

        assertThat(finder.open("강릉", List.of()).verify("", "순두부집").id()).isEqualTo("close");
    }

    @Test
    void 여행지가_미정이면_전국에서_이름이_같은_곳() {
        when(kakao.findAll("순두부집", null, 5))
                .thenReturn(List.of(doc("2", "순두부집", "FD6", "서울 중구", 37.566, 126.978)));

        assertThat(finder.open(null, List.of()).verify("", "순두부집").id()).isEqualTo("2");
        verify(kakao, never()).locate(anyString());
    }

    @Test
    void 확인할_때도_주차장과_좌표_없는_곳은_뺀다() {
        when(kakao.findAll(eq("경포대"), any(), eq(5))).thenReturn(List.of(
                doc("p", "경포대 주차장", "PK6", "강릉시", 37.7, 128.9),
                doc("n", "경포대", "AT4", "강릉시", null, null)));
        when(kakao.findAll(eq("경포대"), isNull(), eq(5))).thenReturn(List.of());

        assertThat(gangneung().verify("", "경포대")).isNull();
    }

    // ── 작은 규칙 ───────────────────────────────────

    @Test
    void 비슷한_이름() {
        assertThat(TripPlaceFinder.similar("초당 순두부!", "초당순두부")).isTrue();
        assertThat(TripPlaceFinder.similar("초당순두부", "원조초당순두부 본점")).isTrue();
        assertThat(TripPlaceFinder.similar("Cafe ABC", "cafeabc")).isTrue();
        assertThat(TripPlaceFinder.similar("집", "순두부집")).isFalse();
        assertThat(TripPlaceFinder.similar("집", "집")).isTrue();
        assertThat(TripPlaceFinder.similar("경포대", "오죽헌")).isFalse();
        assertThat(TripPlaceFinder.similar("!!", "??")).isFalse();
        assertThat(TripPlaceFinder.similar(null, "경포대")).isFalse();
    }

    @Test
    void 거리_글() {
        assertThat(TripPlaceFinder.distance(0)).isEqualTo("0m");
        assertThat(TripPlaceFinder.distance(804)).isEqualTo("800m");
        assertThat(TripPlaceFinder.distance(994.9)).isEqualTo("990m");
        assertThat(TripPlaceFinder.distance(995)).isEqualTo("1.0km");
        assertThat(TripPlaceFinder.distance(3240)).isEqualTo("3.2km");
    }

    @Test
    void 여행지_나누기() {
        assertThat(TripPlaceFinder.areas("강릉·속초")).containsExactly("강릉", "속초");
        assertThat(TripPlaceFinder.areas("·")).isEmpty();
        assertThat(TripPlaceFinder.areas(null)).isEmpty();
        assertThat(TripPlaceFinder.areas("가, 나/다·라")).containsExactly("가", "나", "다");
    }
}

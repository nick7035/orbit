package com.orbit.trip;

import java.text.Collator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.ApiException;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

import tools.jackson.databind.JsonNode;

/**
 * 장소 찾기(카카오 로컬) · 상세 보강(한국관광공사) · 즐겨찾기.
 * <ul>
 *   <li>외부 API 는 서버에서만 불러요. 키가 없거나 막히면 state 와 안내 문구로 알려요 (오류로 화면을 깨지 않아요)</li>
 *   <li>별점·리뷰·가격은 다루지 않아요. 정렬은 거리순·이름순</li>
 *   <li>즐겨찾기에는 카카오가 준 값만 저장해요 (주소 형식·좌표 범위·링크 주소를 확인해요)</li>
 * </ul>
 */
@Service
public class PlaceService {

    static final String KAKAO_NO_KEY = "설정이 필요해요. 서버 .env 에 카카오 REST 키(KAKAO_REST_KEY)를 넣어 주세요.";
    static final String KAKAO_REJECTED = "카카오가 키를 받지 않아요. REST API 키가 맞는지, 카카오 디벨로퍼스 앱에서 카카오맵(로컬) 사용을 켰는지 확인해 주세요.";
    static final String TOUR_NO_KEY = "설정이 필요해요. 서버 .env 에 TourAPI 키(TOUR_API_KEY)를 넣으면 사진·소개를 보여 줘요.";
    static final String TOUR_REJECTED = "관광공사가 키를 받지 않아요. data.go.kr 에서 '한국관광공사_국문 관광정보 서비스_GW' 활용 신청을 했는지 확인해 주세요 (승인 직후엔 1~2시간 걸릴 수 있어요).";
    static final String LIMIT = "오늘 호출 한도를 넘었어요. 내일 다시 해 보세요.";
    static final String ERROR = "불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.";
    static final String SCHEDULE_CHANGED = "그 사이에 이 장소로 넣은 일정이 바뀌었어요. 새로 불러온 내용을 확인하고 다시 지워 주세요.";
    static final String NOT_FOUND = "한국관광공사 정보에 없는 곳이에요.";
    /** 관광공사 장소를 같은 곳으로 볼 거리 (m) */
    static final double MATCH_METERS = 500;
    private static final int MAX_PAGE = 3;
    private static final Duration DETAIL_TTL = Duration.ofHours(6);
    private static final int CACHE_LIMIT = 500;

    /** 종류별로 고를 수 있는 카카오 카테고리 (앞이 기본) */
    static final Map<String, List<PlaceDtos.Category>> CATEGORIES = Map.of(
            "FOOD", List.of(new PlaceDtos.Category("FD6", "음식점"), new PlaceDtos.Category("CE7", "카페")),
            "SIGHT", List.of(new PlaceDtos.Category("AT4", "관광명소"), new PlaceDtos.Category("CT1", "문화시설"),
                    new PlaceDtos.Category("ACT", "액티비티")),
            "STAY", List.of(new PlaceDtos.Category("AD5", "숙박")),
            "TRANSPORT", List.of(new PlaceDtos.Category("TRN", "공항·역·터미널")));

    private static final Logger log = LoggerFactory.getLogger(PlaceService.class);

    /** 액티비티: 카카오에 따로 분류가 없어서 이 낱말들로 찾고, 카테고리 이름으로 걸러요 */
    static final String ACTIVITY = "ACT";
    static final List<String> ACTIVITY_WORDS = List.of("체험", "레저", "서핑", "레일바이크", "테마파크", "카트",
            "사격", "요트", "승마", "패러글라이딩", "스쿠버다이빙", "클라이밍", "방탈출", "워터파크", "루지", "짚라인");
    /** 검색어 없이 볼 때 같은 분류가 목록을 다 차지하지 않게 가까운 곳부터 이만큼만 */
    private static final int ACTIVITY_PER_CATEGORY = 8;
    private static final List<String> ACTIVITY_HINTS = List.of("스포츠,레저", "테마파크", "체험", "레저", "놀이", "방탈출");
    private static final List<String> ACTIVITY_NOT = List.of("용품", "부동산", "학원", "보험", "기숙사", "골프",
            "태권도", "무술", "헬스", "필라테스", "요가");

    /** 교통: 카카오에 따로 분류 코드가 없어서 이 낱말들로 찾고, 카테고리 이름의 끝으로 걸러요 (주차장·입출구·라운지·지하철역은 빼요) */
    static final String TRANSPORT = "TRANSPORT";
    static final List<String> TRANSPORT_WORDS = List.of("공항", "기차역", "버스터미널", "여객선터미널");
    private static final List<String> TRANSPORT_ENDS = List.of("> 공항", "> 기차역", "정차역", "> 고속,시외버스터미널", "> 여객선터미널");
    private static final List<String> TRANSPORT_NOT = List.of("신호장", "화물역", "예정)");
    /** 어디라고 적지 않은 말. 전국 결과에는 가까운 곳이 빠질 수 있어서 근처도 함께 찾아요 */
    private static final List<String> TRANSPORT_ANY = List.of("공항", "국제공항", "기차", "기차역", "터미널", "버스터미널",
            "시외버스터미널", "고속버스터미널", "여객터미널", "여객선터미널");
    private static final String STATION = "기차역";

    /** 이름 일부로 다시 찾을 때 뒤에서 줄여 보는 글자 수 */
    private static final int PARTIAL_TRIES = 2;
    private static final Duration NEARBY_TTL = Duration.ofMinutes(10);

    private record CachedNearby(List<KakaoLocalClient.Doc> docs, Instant at) {
    }

    private record CachedDetail(PlaceDtos.Detail detail, Instant at) {
    }

    private final TripService trip;
    private final PlaceRepository places;
    private final KakaoLocalClient kakao;
    private final TourApiClient tour;
    private final Clock clock;
    private final PlaceLimiter limiter;
    private final Map<String, KakaoLocalClient.Point> areaCache = new ConcurrentHashMap<>();
    private final Map<String, CachedDetail> detailCache = new ConcurrentHashMap<>();
    private final Map<String, CachedNearby> nearbyCache = new ConcurrentHashMap<>();

    public PlaceService(TripService trip, PlaceRepository places, KakaoLocalClient kakao, TourApiClient tour,
                        Clock clock, PlaceLimiter limiter) {
        this.trip = trip;
        this.places = places;
        this.kakao = kakao;
        this.tour = tour;
        this.clock = clock;
        this.limiter = limiter;
    }

    public Map<String, List<PlaceDtos.Category>> categories() {
        return CATEGORIES;
    }

    // ── 장소 찾기 ───────────────────────────────────

    /**
     * @param kind  FOOD, SIGHT, STAY, TRANSPORT
     * @param code  세부 분류 (비면 종류의 기본)
     * @param area  지역 (비면 여행지)
     * @param query 검색어 (비면 지역 주변)
     * @param sort  distance(거리순) 또는 name(이름순: 받은 결과 안에서)
     */
    public PlaceDtos.Search search(long teamId, long userId, String kind, String code, String area, String query,
                                   String sort, int page) {
        return search(teamId, userId, kind, code, area, query, sort, page, null, null, null);
    }

    /**
     * @param lat        직접 고른 기준점 (lng 와 함께. 비면 지역의 기준점)
     * @param centerName 고른 기준점 이름 (화면에 보여 줄 이름)
     */
    public PlaceDtos.Search search(long teamId, long userId, String kind, String code, String area, String query,
                                   String sort, int page, Double lat, Double lng, String centerName) {
        trip.requireTravel(teamId, userId);
        List<PlaceDtos.Category> codes = CATEGORIES.get(kind);
        if (codes == null) {
            throw bad("모르는 종류예요: " + kind);
        }
        String category = code == null || code.isBlank() ? codes.get(0).code() : code;
        if (codes.stream().noneMatch(c -> c.code().equals(category))) {
            throw bad("모르는 분류예요: " + code);
        }
        String where = area == null || area.isBlank() ? primaryArea(trip.info(teamId, userId).destination()) : area.strip();
        int p = Math.max(1, Math.min(MAX_PAGE, page));
        // 직접 고른 기준점이 있으면 여행지를 안 정했어도 그 둘레에서 찾아요
        KakaoLocalClient.Point picked = picked(lat, lng, centerName);
        if (picked != null && (where == null || where.isBlank())) {
            where = picked.name();
        }
        if (where == null || where.isBlank()) {
            return new PlaceDtos.Search("NO_AREA", "찾을 지역을 입력하거나 여행 정보에서 여행지를 정해 주세요.", null,
                    List.of(), p, true, 0);
        }
        if (!kakao.configured()) {
            return new PlaceDtos.Search("NO_KEY", KAKAO_NO_KEY, where, List.of(), p, true, 0);
        }
        limiter.search(userId);
        try {
            KakaoLocalClient.Point center = picked;
            if (center == null) {
                center = center(where);
            }
            if (center == null) {
                return new PlaceDtos.Search("NO_AREA", "'" + where + "' 지역을 찾지 못했어요. 시·군 이름으로 다시 적어 주세요.",
                        where, List.of(), p, true, 0);
            }
            boolean byName = "name".equals(sort);
            Map<String, Long> saved = places.savedIds(teamId);
            if (ACTIVITY.equals(category)) {
                return activity(kind, where, query, center, byName, p, saved);
            }
            if (TRANSPORT.equals(kind)) {
                return transport(where, query, center, byName, p, saved);
            }
            KakaoLocalClient.Point from = center;
            KakaoLocalClient.Page result = kakao.search(query, category, center, !byName, p);
            if (p == 1 && result.docs().isEmpty()) {
                List<KakaoLocalClient.Doc> partial = partial(query, q -> kakao.search(q, category, from, !byName, 1).docs());
                result = new KakaoLocalClient.Page(partial, true, partial.size());
            }
            if (p == 1 && oneLetter(query)) {
                result = withNearbyNames(result, query, category, center);
            }
            List<PlaceDtos.Place> list = new ArrayList<>(result.docs().stream()
                    .filter(d -> d.id() != null && d.name() != null)
                    .map(d -> toPlace(d, kind, saved.get("KAKAO:" + d.id())))
                    .toList());
            if (byName) {
                Collator ko = Collator.getInstance(Locale.KOREAN);
                list.sort(Comparator.comparing(PlaceDtos.Place::name, ko));
            }
            return new PlaceDtos.Search("READY", null, where, list, p, result.end() || p >= MAX_PAGE, result.total(),
                    toCenter(center));
        } catch (PlaceApiException e) {
            log.warn("카카오 장소 찾기 실패 ({}): {}", e.kind(), e.getMessage());
            return new PlaceDtos.Search(e.kind().name(), kakaoMessage(e.kind()), where, List.of(), p, true, 0);
        }
    }

    /**
     * 액티비티 찾기: 낱말 여러 개(검색어가 있으면 그것만)로 찾아 합치고, 레저·체험·테마파크 같은 곳만 남겨요.
     * 한 번에 다 보여 줘요 (더 보기 없음).
     */
    private PlaceDtos.Search activity(String kind, String where, String query, KakaoLocalClient.Point center,
                                      boolean byName, int page, Map<String, Long> saved) {
        if (page > 1) {
            return new PlaceDtos.Search("READY", null, where, List.of(), page, true, 0);
        }
        boolean browse = query == null || query.isBlank();
        Map<String, KakaoLocalClient.Doc> found = new java.util.LinkedHashMap<>();
        List<KakaoLocalClient.Doc> docs = browse ? nearbyActivities(center) : searchAll(List.of(query.strip()), center, true);
        if (docs.isEmpty() && !browse) {
            docs = partial(query, q -> kakao.search(q, null, center, true, 1).docs());
        }
        if (!browse && !"PICKED".equals(center.type())
                && (oneLetter(query) || docs.stream().noneMatch(d -> hasName(d, query) && isActivity(d.categoryName())))) {
            docs = new ArrayList<>(docs);
            docs.addAll(nearbyActivities(center).stream().filter(d -> hasName(d, query)).toList());
        }
        for (KakaoLocalClient.Doc d : docs) {
            if (d.id() != null && d.name() != null && isActivity(d.categoryName())
                    && !(browse && isArcheryClub(d))) {
                found.putIfAbsent(d.id(), d);
            }
        }
        List<PlaceDtos.Place> list = new ArrayList<>(found.values().stream()
                .map(d -> toPlace(d, kind, saved.get("KAKAO:" + d.id())))
                .toList());
        list.sort(Comparator.comparing(PlaceDtos.Place::distance, Comparator.nullsLast(Comparator.naturalOrder())));
        if (browse) {
            Map<String, Integer> shown = new java.util.HashMap<>();
            list.removeIf(p -> shown.merge(p.category(), 1, Integer::sum) > ACTIVITY_PER_CATEGORY);
        }
        if (byName) {
            list.sort(Comparator.comparing(PlaceDtos.Place::name, Collator.getInstance(Locale.KOREAN)));
        }
        return new PlaceDtos.Search("READY", null, where, list, 1, true, list.size(), toCenter(center));
    }

    /**
     * 공항·기차역·터미널 찾기. 검색어가 있으면 전국에서(출발지는 여행지에서 멀어요), 없으면 기준점 20km 안에서.
     * 전국에서 찾은 결과에는 기준점을 담지 않아요 (20km 안내가 나오지 않게).
     */
    private PlaceDtos.Search transport(String where, String query, KakaoLocalClient.Point center, boolean byName,
                                       int page, Map<String, Long> saved) {
        if (page > 1) {
            return new PlaceDtos.Search("READY", null, where, List.of(), page, true, 0);
        }
        boolean near = query == null || query.isBlank();
        String word = near ? null : transportWord(query);
        List<KakaoLocalClient.Doc> docs = new ArrayList<>();
        if (near) {
            docs.addAll(searchAll(TRANSPORT_WORDS, center, false));
        } else {
            if (TRANSPORT_ANY.contains(word)) {
                docs.addAll(kakao.search(word, null, center, false, 1).docs());
            }
            docs.addAll(kakao.searchEverywhere(word, center));
        }
        // "KTX" 만 적었으면 KTX 가 서는 역만
        boolean fastOnly = !near && STATION.equals(word) && !query.contains(STATION);
        Map<String, KakaoLocalClient.Doc> found = new java.util.LinkedHashMap<>();
        for (KakaoLocalClient.Doc d : docs) {
            if (d.id() != null && isTransport(d) && (!fastOnly || d.categoryName().endsWith("정차역"))) {
                found.putIfAbsent(d.id(), d);
            }
        }
        List<PlaceDtos.Place> list = new ArrayList<>(found.values().stream()
                .map(d -> toPlace(d, TRANSPORT, saved.get("KAKAO:" + d.id())))
                .toList());
        list.sort(byName ? Comparator.comparing(PlaceDtos.Place::name, Collator.getInstance(Locale.KOREAN))
                : Comparator.comparing(PlaceDtos.Place::distance, Comparator.nullsLast(Comparator.naturalOrder())));
        return new PlaceDtos.Search("READY", null, where, list, 1, true, list.size(), near ? toCenter(center) : null);
    }

    /** "KTX" → "기차역", "부산 ktx" → "부산역", "KTX 부산역" → "부산역". 카카오는 KTX 로 찾으면 렌터카·주차장을 먼저 줘요 */
    static String transportWord(String query) {
        String q = query.strip();
        String rest = q.replaceAll("(?i)(ktx|srt)\\s*역?", " ").strip();
        if (rest.equals(q)) {
            return q;
        }
        return rest.isEmpty() ? STATION : rest.endsWith("역") ? rest : rest + "역";
    }

    /** 공항·기차역·버스터미널·여객선터미널 (사람이 타고 내리는 곳만) */
    static boolean isTransport(KakaoLocalClient.Doc d) {
        return d.name() != null && d.categoryName() != null && d.categoryName().startsWith("교통,수송")
                && TRANSPORT_ENDS.stream().anyMatch(d.categoryName()::endsWith)
                && TRANSPORT_NOT.stream().noneMatch(d.name()::endsWith);
    }

    /** 근처 액티비티 모두. 이름 일부로 찾을 때마다 여러 번 부르지 않게 잠깐 기억해 둬요 */
    private List<KakaoLocalClient.Doc> nearbyActivities(KakaoLocalClient.Point center) {
        return remembered(ACTIVITY, center, () -> searchAll(ACTIVITY_WORDS, center, true));
    }

    private List<KakaoLocalClient.Doc> remembered(String what, KakaoLocalClient.Point center,
                                                  Supplier<List<KakaoLocalClient.Doc>> find) {
        String key = what + "@" + center.lat() + "," + center.lng();
        CachedNearby hit = nearbyCache.get(key);
        if (hit != null && hit.at().plus(NEARBY_TTL).isAfter(clock.instant())) {
            return hit.docs();
        }
        List<KakaoLocalClient.Doc> docs = find.get();
        if (nearbyCache.size() > CACHE_LIMIT) {
            nearbyCache.clear();
        }
        nearbyCache.put(key, new CachedNearby(docs, clock.instant()));
        return docs;
    }

    private static boolean oneLetter(String query) {
        return query != null && query.strip().length() == 1;
    }

    /** 카카오는 한 글자로는 거의 못 찾아요. 근처 장소(가까운 45곳) 가운데 이름에 그 글자가 든 곳을 보태요 */
    private KakaoLocalClient.Page withNearbyNames(KakaoLocalClient.Page result, String query, String category,
                                                  KakaoLocalClient.Point center) {
        List<KakaoLocalClient.Doc> nearby = remembered(category, center, () -> {
            List<KakaoLocalClient.Doc> docs = new ArrayList<>();
            for (int page = 1; page <= MAX_PAGE; page++) {
                KakaoLocalClient.Page next = kakao.search(null, category, center, true, page);
                docs.addAll(next.docs());
                if (next.end()) {
                    break;
                }
            }
            return docs;
        });
        Map<String, KakaoLocalClient.Doc> all = new java.util.LinkedHashMap<>();
        result.docs().stream().filter(d -> d.id() != null).forEach(d -> all.put(d.id(), d));
        nearby.stream().filter(d -> d.id() != null && hasName(d, query)).forEach(d -> all.putIfAbsent(d.id(), d));
        List<KakaoLocalClient.Doc> docs = new ArrayList<>(all.values());
        docs.sort(Comparator.comparing(KakaoLocalClient.Doc::distance, Comparator.nullsLast(Comparator.naturalOrder())));
        return new KakaoLocalClient.Page(docs, result.end(), Math.max(result.total(), docs.size()));
    }

    /**
     * 이름 일부로 다시 찾기. 카카오는 낱말 단위로 맞춰서 "88실탄사격장"이 "88실탄"으로는 안 나오고 "88실"로는 나와요.
     * 뒤 글자를 줄여 찾은 뒤, 적은 말이 이름에 그대로 들어 있는 곳만 남겨요.
     */
    static List<KakaoLocalClient.Doc> partial(String query, Function<String, List<KakaoLocalClient.Doc>> find) {
        String q = query == null ? "" : query.strip();
        for (int cut = 1; cut <= PARTIAL_TRIES && q.length() - cut >= 2; cut++) {
            String shorter = q.substring(0, q.length() - cut).strip();
            List<KakaoLocalClient.Doc> hits = shorter.length() < 2 ? List.of()
                    : find.apply(shorter).stream().filter(d -> hasName(d, q)).toList();
            if (!hits.isEmpty()) {
                return hits;
            }
        }
        return List.of();
    }

    /** 이름에 적은 말이 들어 있는지 (띄어쓰기·대소문자는 무시) */
    private static boolean hasName(KakaoLocalClient.Doc d, String query) {
        return d.name() != null && squash(d.name()).contains(squash(query));
    }

    private static String squash(String s) {
        return s.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /** 낱말들을 동시에 찾아 낱말 순서대로 이어 붙여요. 일부만 실패하면 찾은 것만, 모두 실패하면 첫 오류 */
    private List<KakaoLocalClient.Doc> searchAll(List<String> words, KakaoLocalClient.Point center,
                                                 boolean byDistance) {
        List<KakaoLocalClient.Doc> docs = new ArrayList<>();
        PlaceApiException first = null;
        int succeeded = 0;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<KakaoLocalClient.Page>> pages = words.stream()
                    .map(w -> executor.submit(() -> kakao.search(w, null, center, byDistance, 1)))
                    .toList();
            for (Future<KakaoLocalClient.Page> page : pages) {
                try {
                    docs.addAll(page.get().docs());
                    succeeded++;
                } catch (ExecutionException e) {
                    if (!(e.getCause() instanceof PlaceApiException failed)) {
                        throw new IllegalStateException("장소를 찾지 못했어요", e.getCause());
                    }
                    log.warn("카카오 낱말 하나를 못 찾았어요 ({}): {}", failed.kind(), failed.getMessage());
                    first = first == null ? failed : first;
                } catch (InterruptedException e) {
                    executor.shutdownNow();
                    Thread.currentThread().interrupt();
                    throw new PlaceApiException(PlaceApiException.Kind.ERROR, "카카오 호출이 중단됐어요");
                }
            }
        }
        if (succeeded == 0 && first != null) {
            throw first;
        }
        return docs;
    }

    /** 회원들이 쓰는 활터(사직정·○○궁도장). 카카오에서는 사격장과 같은 분류예요 */
    static boolean isArcheryClub(KakaoLocalClient.Doc d) {
        return d.categoryName().contains("궁도") && (d.name().endsWith("정") || d.name().endsWith("궁도장"));
    }

    static boolean isActivity(String categoryName) {
        if (categoryName == null) {
            return false;
        }
        return ACTIVITY_HINTS.stream().anyMatch(categoryName::contains)
                && ACTIVITY_NOT.stream().noneMatch(categoryName::contains);
    }

    // ── 기준점 ───────────────────────────────────

    /** 한국 안 좌표인지 (직접 고른 기준점 확인) */
    static boolean inKorea(Double lat, Double lng) {
        return lat != null && lng != null && lat >= 33 && lat <= 39 && lng >= 124 && lng <= 132;
    }

    /** 직접 고른 기준점. 좌표가 없거나 한국 밖이면 null (지역의 기준점을 써요) */
    static KakaoLocalClient.Point picked(Double lat, Double lng, String name) {
        if (!inKorea(lat, lng)) {
            return null;
        }
        String label = name == null || name.isBlank() ? "고른 곳" : name.strip();
        if (label.length() > 60) {
            label = label.substring(0, 60);
        }
        return new KakaoLocalClient.Point(lat, lng, label, null, "PICKED");
    }

    static PlaceDtos.Center toCenter(KakaoLocalClient.Point p) {
        return new PlaceDtos.Center(p.name(), p.address(), p.lat(), p.lng(), p.type());
    }

    /**
     * 기준점 후보: 지역의 기본 기준점(시·군청) → 그 지역 대표 위치·이름으로 찾은 곳 → 팀이 저장한 장소(숙소 먼저).
     * 카카오를 못 부르면 저장한 장소만 보여 줘요.
     */
    public PlaceDtos.Centers centers(long teamId, long userId, String area) {
        trip.requireTravel(teamId, userId);
        String where = area == null || area.isBlank() ? primaryArea(trip.info(teamId, userId).destination()) : area.strip();
        // 카카오 답을 기다리는 동안 팀에서 빠질 수 있어서, 팀이 저장한 장소는 팀원 확인 바로 뒤에 읽어 둬요
        List<PlaceDtos.Saved> saved = places.listOnMap(teamId);
        java.util.LinkedHashMap<String, PlaceDtos.Center> out = new java.util.LinkedHashMap<>();
        String state = "READY";
        String message = null;
        if (where == null || where.isBlank()) {
            state = "NO_AREA";
            message = "지역을 입력하거나 여행 정보에서 여행지를 정해 주세요.";
        } else if (!kakao.configured()) {
            state = "NO_KEY";
            message = KAKAO_NO_KEY;
        } else {
            limiter.search(userId);
            try {
                KakaoLocalClient.Point main = center(where);
                if (main != null) {
                    add(out, toCenter(main));
                }
                for (KakaoLocalClient.Doc d : kakao.keyword(where, 6)) {
                    add(out, new PlaceDtos.Center(d.name(), KakaoLocalClient.addressOf(d), d.lat(), d.lng(), "PLACE"));
                }
            } catch (PlaceApiException e) {
                log.warn("카카오 기준점 후보 실패 ({}): {}", e.kind(), e.getMessage());
                state = e.kind().name();
                message = kakaoMessage(e.kind());
            }
        }
        saved.stream()
                .filter(s -> inKorea(s.lat(), s.lng()))
                .sorted(Comparator.comparing((PlaceDtos.Saved s) -> !"STAY".equals(s.kind())))
                .limit(8)
                .forEach(s -> add(out, new PlaceDtos.Center(s.name(),
                        s.roadAddress() != null ? s.roadAddress() : s.address(), s.lat(), s.lng(), "SAVED")));
        return new PlaceDtos.Centers(state, message, where, List.copyOf(out.values()));
    }

    /** 같은 곳(이름이 같거나 약 50m 안)은 한 번만 */
    private static void add(Map<String, PlaceDtos.Center> out, PlaceDtos.Center c) {
        if (c.name() == null) {
            return;
        }
        boolean near = out.values().stream().anyMatch(o -> o.name().equals(c.name())
                || (Math.abs(o.lat() - c.lat()) < 0.0005 && Math.abs(o.lng() - c.lng()) < 0.0005));
        if (!near) {
            out.put(c.name() + "@" + c.lat() + "," + c.lng(), c);
        }
    }

    /** "강릉·속초" 처럼 여러 곳을 적었으면 첫 곳을 기본 지역으로 */
    static String primaryArea(String destination) {
        if (destination == null) {
            return null;
        }
        // "·" 만 적은 여행지는 나누면 아무것도 안 남아요 (지역을 안 정한 것과 같아요)
        for (String part : destination.split("[·,/]")) {
            if (!part.isBlank()) {
                return part.strip();
            }
        }
        return null;
    }

    private KakaoLocalClient.Point center(String area) {
        KakaoLocalClient.Point hit = areaCache.get(area);
        if (hit != null) {
            return hit;
        }
        KakaoLocalClient.Point found = kakao.locate(area);
        if (found != null) {
            if (areaCache.size() > CACHE_LIMIT) {
                areaCache.clear();
            }
            areaCache.put(area, found);
        }
        return found;
    }

    static PlaceDtos.Place toPlace(KakaoLocalClient.Doc d, String kind, Long savedId) {
        return new PlaceDtos.Place("KAKAO", d.id(), kind, d.name(), d.categoryName(), d.phone(), d.address(),
                d.roadAddress(), d.lat(), d.lng(), d.placeUrl(), d.distance(), savedId);
    }

    private static String kakaoMessage(PlaceApiException.Kind kind) {
        return switch (kind) {
            case NO_KEY -> KAKAO_NO_KEY;
            case KEY_REJECTED -> KAKAO_REJECTED;
            case LIMIT -> LIMIT;
            case ERROR -> ERROR;
        };
    }

    // ── 상세 보강 (한국관광공사) ─────────────────────────

    /** 이름으로 찾고, 좌표가 500m 안인 곳만 같은 곳으로 봐요 (이름만 같은 다른 지역 장소를 붙이지 않게) */
    public PlaceDtos.Detail detail(long teamId, long userId, String name, Double lat, Double lng) {
        trip.requireTravel(teamId, userId);
        if (name == null || name.isBlank()) {
            throw bad("장소 이름이 필요해요");
        }
        if (!tour.configured()) {
            return new PlaceDtos.Detail("NO_KEY", TOUR_NO_KEY, null, null, null, List.of());
        }
        String cacheKey = name.strip() + "@" + (lat == null ? "" : String.format("%.4f,%.4f", lat, lng));
        CachedDetail hit = detailCache.get(cacheKey);
        if (hit != null && hit.at().plus(DETAIL_TTL).isAfter(clock.instant())) {
            return hit.detail();
        }
        limiter.detail(userId);
        PlaceDtos.Detail detail;
        try {
            detail = fetchDetail(name.strip(), lat, lng);
        } catch (PlaceApiException e) {
            log.warn("관광공사 상세 실패 ({}): {}", e.kind(), e.getMessage());
            String msg = switch (e.kind()) {
                case NO_KEY -> TOUR_NO_KEY;
                case KEY_REJECTED -> TOUR_REJECTED;
                case LIMIT -> LIMIT;
                case ERROR -> ERROR;
            };
            return new PlaceDtos.Detail(e.kind().name(), msg, null, null, null, List.of());
        }
        if (detailCache.size() > CACHE_LIMIT) {
            detailCache.clear();
        }
        detailCache.put(cacheKey, new CachedDetail(detail, clock.instant()));
        return detail;
    }

    private PlaceDtos.Detail fetchDetail(String name, Double lat, Double lng) {
        TourApiClient.Item match = pick(tour.searchKeyword(name), name, lat, lng);
        if (match == null) {
            return new PlaceDtos.Detail("NOT_FOUND", NOT_FOUND, null, null, null, List.of());
        }
        JsonNode common = tour.common(match.contentId());
        List<PlaceDtos.Fact> facts = match.contentTypeId() == null ? List.of()
                : facts(match.contentTypeId(), tour.intro(match.contentId(), match.contentTypeId()));
        String image = TourApiClient.https(TourApiClient.text(common, "firstimage"));
        return new PlaceDtos.Detail("READY", null, match.title(), image != null ? image : match.image(),
                clean(TourApiClient.text(common, "overview")), facts);
    }

    static TourApiClient.Item pick(List<TourApiClient.Item> items, String name, Double lat, Double lng) {
        if (lat == null || lng == null) {
            return items.stream().filter(i -> name.equals(i.title())).findFirst().orElse(null);
        }
        return items.stream()
                .filter(i -> i.lat() != null && i.lng() != null)
                .filter(i -> meters(lat, lng, i.lat(), i.lng()) <= MATCH_METERS)
                .min(Comparator.comparingDouble(i -> meters(lat, lng, i.lat(), i.lng())))
                .orElse(null);
    }

    /** 종류(contentTypeId)마다 칸 이름이 달라요. 값이 있는 칸만 */
    static List<PlaceDtos.Fact> facts(String type, JsonNode n) {
        String[][] fields = switch (type) {
            case "12" -> new String[][] {{"usetime", "이용 시간"}, {"restdate", "쉬는 날"}, {"parking", "주차"}, {"infocenter", "문의"}};
            case "14" -> new String[][] {{"usetimeculture", "이용 시간"}, {"restdateculture", "쉬는 날"}, {"usefee", "이용 요금"}, {"parkingculture", "주차"}, {"infocenterculture", "문의"}};
            case "15" -> new String[][] {{"eventstartdate", "시작일"}, {"eventenddate", "종료일"}, {"playtime", "공연 시간"}, {"usetimefestival", "이용 요금"}};
            case "28" -> new String[][] {{"usetimeleports", "이용 시간"}, {"restdateleports", "쉬는 날"}, {"usefeeleports", "이용 요금"}, {"parkingleports", "주차"}};
            case "32" -> new String[][] {{"checkintime", "체크인"}, {"checkouttime", "체크아웃"}, {"parkinglodging", "주차"}, {"infocenterlodging", "문의"}};
            case "38" -> new String[][] {{"opentime", "영업시간"}, {"restdateshopping", "쉬는 날"}, {"parkingshopping", "주차"}};
            case "39" -> new String[][] {{"opentimefood", "영업시간"}, {"restdatefood", "쉬는 날"}, {"firstmenu", "대표 메뉴"}, {"parkingfood", "주차"}};
            default -> new String[0][];
        };
        List<PlaceDtos.Fact> out = new ArrayList<>();
        for (String[] f : fields) {
            String v = clean(TourApiClient.text(n, f[0]));
            if (v != null) {
                out.add(new PlaceDtos.Fact(f[1], v));
            }
        }
        return out;
    }

    /** 관광공사 글에 섞인 HTML(<br> 등)을 글자로 */
    static String clean(String s) {
        if (s == null) {
            return null;
        }
        String t = s.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&amp;", "&")
                .replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").strip();
        return t.isEmpty() ? null : t;
    }

    /** 두 좌표 사이 거리 (m) */
    static double meters(double lat1, double lng1, double lat2, double lng2) {
        double r = 6_371_000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }

    // ── 즐겨찾기 ───────────────────────────────────

    @Transactional(readOnly = true)
    public List<PlaceDtos.Saved> saved(long teamId, long userId) {
        trip.requireTravel(teamId, userId);
        return places.list(teamId);
    }

    /** 지도에 보일 장소: 즐겨찾기 + 일정에 쓴 장소 */
    @Transactional(readOnly = true)
    public List<PlaceDtos.Saved> onMap(long teamId, long userId) {
        trip.requireTravel(teamId, userId);
        return places.listOnMap(teamId);
    }

    @Transactional
    public List<PlaceDtos.Saved> save(long teamId, long userId, PlaceDtos.SaveRequest req) {
        trip.requireTravel(teamId, userId);
        validate(req);
        places.save(teamId, userId, req);
        return places.list(teamId);
    }

    @Transactional
    public List<PlaceDtos.Saved> delete(long teamId, long userId, long id) {
        return delete(teamId, userId, id, false, null);
    }

    /**
     * withSchedule: 장소와 이 장소로 넣은 일정을 모두 지워요 (지도에서 지울 때).
     * 아니면 즐겨찾기에서만 빼요. 일정에 쓰는 장소는 일정과 지도에 남아요. 돌려주는 값은 즐겨찾기 목록이에요
     *
     * @param seen 확인창에서 보여 준 일정 id. 그 사이 팀원이 이 장소로 일정을 넣거나 지웠으면 지우지 않고 알려요 (null 이면 확인하지 않아요)
     */
    @Transactional
    public List<PlaceDtos.Saved> delete(long teamId, long userId, long id, boolean withSchedule,
                                        List<Long> seen) {
        trip.requireTravel(teamId, userId);
        places.find(teamId, id).orElseThrow(() -> ApiException.notFound("저장한 장소"));
        if (withSchedule) {
            // 일정 → 장소 순서로 잠가요 (일정을 고치는 쪽과 같은 순서). 장소를 잠근 뒤에 그 사이 들어온 일정이 있는지 다시 봐요
            places.lockSchedulesOf(teamId, id);
            places.lock(teamId, id);
            List<Long> now = places.lockSchedulesOf(teamId, id);
            if (seen != null && !new HashSet<>(seen).equals(new HashSet<>(now))) {
                throw ApiException.conflict(SCHEDULE_CHANGED);
            }
            places.deleteSchedulesOf(teamId, id);
            places.delete(teamId, id);
        } else {
            places.unfavorite(teamId, id);
        }
        return places.list(teamId);
    }

    /** 장소 찾기 결과만 받아요: 출처·종류·링크 주소 모양을 확인해요 */
    static void validate(PlaceDtos.SaveRequest r) {
        if (!"KAKAO".equals(r.source())) {
            throw bad("카카오에서 찾은 장소만 저장할 수 있어요");
        }
        if (!CATEGORIES.containsKey(r.kind())) {
            throw bad("모르는 종류예요: " + r.kind());
        }
        if (!r.externalId().matches("\\d{1,20}")) {
            throw bad("카카오 장소 id 가 아니에요");
        }
        if (r.placeUrl() != null && !r.placeUrl().isBlank()
                && !r.placeUrl().matches("^https?://place\\.map\\.kakao\\.com/\\d+$")) {
            throw bad("카카오맵 주소가 아니에요");
        }
        if (r.imageUrl() != null && !r.imageUrl().isBlank()
                && !r.imageUrl().startsWith("https://tong.visitkorea.or.kr/")) {
            throw bad("관광공사 사진 주소만 저장할 수 있어요");
        }
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}

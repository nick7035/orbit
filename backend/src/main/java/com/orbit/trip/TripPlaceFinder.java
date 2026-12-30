package com.orbit.trip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 여행 도우미의 장소 찾기 (카카오 로컬).
 * <ul>
 *   <li>candidates: AI 가 정한 검색어로 실제 장소(후보)를 먼저 찾아요. AI 는 이 중에서 골라요</li>
 *   <li>verify: 후보에 없던 이름이 진짜 있는 곳인지 확인해요</li>
 *   <li>다른 지역의 같은 이름 가게가 붙지 않게, 여행지에서 가깝거나 같은 시·도인 곳만 받아요</li>
 * </ul>
 */
@Component
public class TripPlaceFinder {

    private static final Logger log = LoggerFactory.getLogger(TripPlaceFinder.class);

    static final int MAX_AREAS = 3;
    static final int PER_SEARCH = 8;
    static final int MAX_CANDIDATES = 32;
    private static final int VERIFY_SIZE = 5;
    /** 여행지 중심에서 이 안이면 여행지 근처로 봐요 (m) */
    private static final double NEAR_METERS = 100_000;

    private static final Map<String, String> CODES = Map.of(
            "FOOD", "FD6", "CAFE", "CE7", "SIGHT", "AT4", "CULTURE", "CT1", "STAY", "AD5");
    /** 검색어가 비었을 때 쓰는 낱말. 카테고리 검색은 시청 바로 옆만 나와서 쓰지 않아요 */
    private static final Map<String, String> DEFAULT_WORDS = Map.of(
            "FOOD", "맛집", "CAFE", "카페", "SIGHT", "관광지", "CULTURE", "박물관", "STAY", "숙소", "ACTIVITY", "체험");
    /** 이름 검색에 자주 섞이는 주차장·주유소는 빼요 */
    private static final List<String> SKIP_CODES = List.of("PK6", "OL7");

    private final KakaoLocalClient kakao;

    public TripPlaceFinder(KakaoLocalClient kakao) {
        this.kakao = kakao;
    }

    /** AI 서버가 정한 검색 하나 (ai-server/app/travel_schemas.py 의 PlaceSearch) */
    record Search(String area, String query, String category) {
    }

    /** 찾은 후보 하나. from 은 어디서 찾았는지 AI 에게 알려 주는 글이에요 (여행지 전체에서 찾았으면 빈 글) */
    record Candidate(KakaoLocalClient.Doc doc, String from) {
    }

    /** area: 이 기준점을 찾은 "어디서" 글. 여행지 기본 위치면 null */
    private record Base(KakaoLocalClient.Point center, boolean byDistance, String area) {
    }

    private record Job(String query, String code, Base base) {
    }

    private record Attempt(String query, String code) {
    }

    /** 질문 하나에 하나씩 열어요. 같은 지역은 한 번만 찾아요 */
    Session open(String destination, List<PlaceDtos.Saved> saved) {
        return new Session(areas(destination), saved);
    }

    final class Session {

        private final List<String> areas;
        private final List<PlaceDtos.Saved> saved;
        /** 지역 이름 → 위치. 못 찾은 것도 기억해요 */
        private final Map<String, Optional<KakaoLocalClient.Point>> located = new ConcurrentHashMap<>();

        private Session(List<String> areas, List<PlaceDtos.Saved> saved) {
            this.areas = areas;
            this.saved = saved;
        }

        /** 검색마다 후보를 찾아 검색 순서대로 이어 붙여요. 일부(또는 모두)가 실패해도 찾은 것만 돌려줘요 */
        List<Candidate> candidates(List<Search> searches) {
            List<Job> jobs = new ArrayList<>();
            for (Search s : searches) {
                if (Thread.currentThread().isInterrupted()) {
                    return List.of();
                }
                String category = s.category() == null ? "ANY" : s.category();
                String query = s.query() == null || s.query().isBlank() ? DEFAULT_WORDS.get(category)
                        : s.query().strip();
                if (query == null) {
                    continue;
                }
                try {
                    Base base = base(s.area());
                    if (base != null) {
                        jobs.add(new Job(query, CODES.get(category), base));
                    }
                } catch (PlaceApiException e) {
                    log.warn("여행 도우미: 찾을 곳을 정하지 못했어요 ({}): {}", e.kind(), e.getMessage());
                }
            }
            Map<String, Candidate> out = new LinkedHashMap<>();
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<List<Candidate>>> results = jobs.stream()
                        .map(job -> executor.submit(() -> find(job)))
                        .toList();
                for (Future<List<Candidate>> result : results) {
                    try {
                        result.get().forEach(c -> out.putIfAbsent(c.doc().id(), c));
                    } catch (ExecutionException e) {
                        if (!(e.getCause() instanceof PlaceApiException failed)) {
                            throw new IllegalStateException("장소 후보를 찾지 못했어요", e.getCause());
                        }
                        log.warn("여행 도우미: 장소 검색 하나가 실패했어요 ({}): {}", failed.kind(), failed.getMessage());
                    } catch (InterruptedException e) {
                        executor.shutdownNow();
                        Thread.currentThread().interrupt();
                        return List.of();
                    }
                }
            }
            return out.values().stream().limit(MAX_CANDIDATES).toList();
        }

        /**
         * 이름으로 진짜 장소 하나를 찾아요. 여행지 주변을 먼저 보고, 없으면 전국에서 여행지 근처인 곳만 받아요.
         * 이름이 다른 곳은 받지 않아요. 못 찾으면 null
         */
        KakaoLocalClient.Doc verify(String area, String name) {
            String where = area == null ? "" : area.strip();
            // "강릉 안목" + "안목해변 카페거리": 이름에 이미 지역이 있으면 그대로
            String query = where.isEmpty() || name.contains(where) ? name : where + " " + name;
            String wanted = normalize(name);
            Comparator<KakaoLocalClient.Doc> sameNameFirst =
                    Comparator.comparing(d -> !normalize(d.name()).equals(wanted));
            KakaoLocalClient.Point primary = primary();
            if (primary != null) {
                Optional<KakaoLocalClient.Doc> hit = kakao.findAll(query, primary, VERIFY_SIZE).stream()
                        .filter(d -> usable(d) && similar(name, d.name()))
                        .min(sameNameFirst);
                if (hit.isPresent()) {
                    return hit.get();
                }
            }
            return kakao.findAll(query, null, VERIFY_SIZE).stream()
                    .filter(d -> usable(d) && similar(name, d.name()))
                    .filter(d -> near(d.lat(), d.lng(), d.address() != null ? d.address() : d.roadAddress()))
                    .min(sameNameFirst.thenComparingDouble(this::fromDestination))
                    .orElse(null);
        }

        /** "어디서 찾을지" 글 → 기준점. 여행지도 미정이고 그 글로도 못 찾으면 null */
        private Base base(String area) {
            String where = area == null ? "" : area.strip();
            if (where.isEmpty()) {
                return fallback();
            }
            String wanted = normalize(where);
            for (PlaceDtos.Saved s : saved) {
                if (normalize(s.name()).equals(wanted) && PlaceService.inKorea(s.lat(), s.lng())) {
                    return new Base(new KakaoLocalClient.Point(s.lat(), s.lng(), s.name(), s.address(), "SAVED"), true,
                            where);
                }
            }
            // 시·군 이름은 헷갈릴 일이 없어서 바로 써요
            KakaoLocalClient.Point alone = locate(where);
            boolean aloneNear = alone != null && near(alone.lat(), alone.lng(), alone.address());
            if (aloneNear && "HALL".equals(alone.type())) {
                return new Base(alone, false, where);
            }
            // "교동"처럼 여러 곳에 있는 이름은 여행지를 붙여서 찾아요.
            // "속초 중앙시장"처럼 여행지 이름이 이미 있으면 붙이지 않아요 ("강릉 속초 중앙시장"은 엉뚱한 곳이 나와요)
            if (areas.stream().noneMatch(where::contains)) {
                for (String destination : areas) {
                    KakaoLocalClient.Point p = locate(destination + " " + where);
                    if (p != null && near(p.lat(), p.lng(), p.address())) {
                        return new Base(p, "PLACE".equals(p.type()), where);
                    }
                }
            }
            return aloneNear ? new Base(alone, "PLACE".equals(alone.type()), where) : fallback();
        }

        private Base fallback() {
            KakaoLocalClient.Point primary = primary();
            return primary == null ? null : new Base(primary, false, null);
        }

        /** 여행지의 첫 곳. 여행지가 미정이거나 못 찾으면 null */
        private KakaoLocalClient.Point primary() {
            return areas.isEmpty() ? null : locate(areas.get(0));
        }

        private KakaoLocalClient.Point locate(String area) {
            Optional<KakaoLocalClient.Point> hit = located.get(area);
            if (hit == null) {
                hit = Optional.ofNullable(kakao.locate(area));
                located.put(area, hit);
            }
            return hit.orElse(null);
        }

        /** 여행지 어느 곳에서든 100km 안이거나 같은 시·도. 여행지 위치를 하나도 모르면 늘 true */
        private boolean near(double lat, double lng, String address) {
            boolean known = false;
            for (String area : areas) {
                KakaoLocalClient.Point c = locate(area);
                if (c == null) {
                    continue;
                }
                known = true;
                if (PlaceService.meters(lat, lng, c.lat(), c.lng()) <= NEAR_METERS
                        || (province(address) != null && province(address).equals(province(c.address())))) {
                    return true;
                }
            }
            return !known;
        }

        /** 가장 가까운 여행지 중심까지의 거리 (m) */
        private double fromDestination(KakaoLocalClient.Doc d) {
            double best = Double.MAX_VALUE;
            for (String area : areas) {
                KakaoLocalClient.Point c = locate(area);
                if (c != null) {
                    best = Math.min(best, PlaceService.meters(d.lat(), d.lng(), c.lat(), c.lng()));
                }
            }
            return best;
        }
    }

    /** 검색 하나: 결과가 없으면 마지막 낱말로, 그래도 없으면 분류 없이 다시 찾아요 */
    private List<Candidate> find(Job job) {
        String[] words = job.query().split("\\s+");
        String last = words[words.length - 1];
        var attempts = new LinkedHashSet<>(Arrays.asList(new Attempt(job.query(), job.code()),
                new Attempt(last, job.code()), new Attempt(last, null)));
        for (Attempt a : attempts) {
            List<Candidate> found = kakao.search(a.query(), a.code(), job.base().center(), job.base().byDistance(), 1)
                    .docs().stream()
                    .filter(TripPlaceFinder::usable)
                    .limit(PER_SEARCH)
                    .map(d -> new Candidate(d, from(job.base(), d)))
                    .toList();
            if (!found.isEmpty()) {
                return found;
            }
        }
        return List.of();
    }

    /** "안목해변에서 직선 300m"(가까운 순) 또는 "교동 쪽"(정확도 순) */
    private static String from(Base base, KakaoLocalClient.Doc d) {
        if (base.area() == null) {
            return "";
        }
        String area = base.area().length() <= 20 ? base.area() : base.area().substring(0, 20);
        if (!base.byDistance()) {
            return area + " 쪽";
        }
        return area + "에서 직선 "
                + distance(PlaceService.meters(base.center().lat(), base.center().lng(), d.lat(), d.lng()));
    }

    private static boolean usable(KakaoLocalClient.Doc d) {
        return d.id() != null && d.name() != null && d.lat() != null && d.lng() != null
                && (d.categoryCode() == null || !SKIP_CODES.contains(d.categoryCode()));
    }

    /** "강릉·속초" → ["강릉", "속초"] (최대 3곳) */
    static List<String> areas(String destination) {
        if (destination == null) {
            return List.of();
        }
        return Arrays.stream(destination.split("[·,/]"))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .limit(MAX_AREAS)
                .toList();
    }

    /** 이름 비교용: 소문자로 바꾸고 글자·숫자만 남겨요 */
    static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /** 같거나 한쪽이 다른 쪽을 품은 이름. 한 글자짜리는 똑같을 때만 */
    static boolean similar(String a, String b) {
        String x = normalize(a);
        String y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) {
            return false;
        }
        if (x.equals(y)) {
            return true;
        }
        return Math.min(x.length(), y.length()) >= 2 && (x.contains(y) || y.contains(x));
    }

    /** 800m (10m 단위), 3.2km */
    static String distance(double meters) {
        return meters < 995 ? Math.round(meters / 10) * 10 + "m"
                : String.format(Locale.ROOT, "%.1fkm", meters / 1000);
    }

    /** 주소 첫 낱말의 앞 두 글자 ("강원특별자치도 강릉시" → "강원"). 알 수 없으면 null */
    private static String province(String address) {
        if (address == null) {
            return null;
        }
        String first = address.strip().split("\\s+")[0];
        return first.length() < 2 ? null : first.substring(0, 2);
    }
}

package com.orbit.trip;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 카카오 로컬 API (장소 검색·좌표). REST API 키로 서버에서만 불러요 (화면에 키를 보내지 않아요).
 * <ul>
 *   <li>키워드 검색 /v2/local/search/keyword.json (query 필수, 카테고리·중심 좌표·반경으로 좁혀요)</li>
 *   <li>카테고리 검색 /v2/local/search/category.json (검색어 없이 중심 좌표 주변)</li>
 * </ul>
 * 받은 값만 그대로 돌려줘요. 별점·리뷰·가격·영업시간은 카카오 로컬 API 가 주지 않아서 없어요.
 */
@Component
public class KakaoLocalClient {

    /** 한 번에 받는 개수 (카카오 최대 15) */
    static final int PAGE_SIZE = 15;
    /** 중심에서 반경 (카카오 최대 20km) */
    static final int RADIUS = 20000;

    /** 장소 한 곳 (카카오가 준 값 그대로) */
    public record Doc(String id, String name, String categoryName, String categoryCode, String phone, String address,
                      String roadAddress, Double lat, Double lng, String placeUrl, Integer distance) {
    }

    public record Page(List<Doc> docs, boolean end, int total) {
    }

    /**
     * 찾기 기준점.
     *
     * @param type HALL(시·군·도청), AREA(지역 대표 위치), PLACE(장소 이름으로 찾은 곳), PICKED(직접 고른 곳)
     */
    public record Point(double lat, double lng, String name, String address, String type) {
        public Point(double lat, double lng, String name) {
            this(lat, lng, name, null, "AREA");
        }
    }

    private final String key;
    private final String apiUrl;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    public KakaoLocalClient(@Value("${orbit.travel.kakao-rest-key:}") String key,
                            @Value("${orbit.travel.kakao-local-url:https://dapi.kakao.com}") String apiUrl) {
        this.key = key == null ? "" : key.trim();
        this.apiUrl = apiUrl.endsWith("/") ? apiUrl.substring(0, apiUrl.length() - 1) : apiUrl;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public boolean configured() {
        return !key.isEmpty();
    }

    /**
     * 지역 이름(예: "강릉") → 기준점. 사람이 알아볼 수 있는 곳을 기준으로 해요.
     * <ol>
     *   <li>주소 검색(강릉 → 강원특별자치도 강릉시)으로 시·군을 찾고, 그 시·군청(강릉시청)이 있으면 시·군청</li>
     *   <li>시·군청을 못 찾으면 카카오가 주는 그 시·군의 대표 위치</li>
     *   <li>주소로 못 찾으면(예: "경포") 키워드 검색에서 처음 나온 곳</li>
     * </ol>
     * 못 찾으면 null
     */
    public Point locate(String area) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("query", area);
        p.put("size", "1");
        Page byAddress = parse(call("/v2/local/search/address.json", p));
        if (!byAddress.docs().isEmpty() && hasPoint(byAddress.docs().get(0))) {
            Doc d = byAddress.docs().get(0);
            String region = d.address() == null ? area : d.address();
            Point hall = hall(region, new Point(d.lat(), d.lng(), region));
            return hall != null ? hall : new Point(d.lat(), d.lng(), region + " 대표 위치", region, "AREA");
        }
        Page page = parse(call("/v2/local/search/keyword.json", p));
        if (page.docs().isEmpty() || !hasPoint(page.docs().get(0))) {
            return null;
        }
        Doc d = page.docs().get(0);
        return new Point(d.lat(), d.lng(), d.name(), addressOf(d), "PLACE");
    }

    /** 지역(시·군·도)의 청사. 지역 대표 위치에서 20km 안의 행정기관만 받아요. 없으면 null */
    private Point hall(String region, Point near) {
        for (String q : hallQueries(region)) {
            Doc h = findOne(q, near);
            if (h != null && hasPoint(h) && isHall(h)) {
                return new Point(h.lat(), h.lng(), h.name(), addressOf(h), "HALL");
            }
        }
        return null;
    }

    /** "강원특별자치도 강릉시" → ["강원특별자치도 강릉시청"], "부산" → ["부산시청", "부산군청"] */
    static List<String> hallQueries(String region) {
        String r = region.strip();
        if (r.endsWith("시") || r.endsWith("군") || r.endsWith("구") || r.endsWith("도")) {
            return List.of(r + "청");
        }
        return List.of(r + "시청", r + "군청");
    }

    /** 시청·군청·구청·도청 (행정기관이고 이름이 "청"으로 끝나요. "강릉시청 별관" 같은 곳은 빼요) */
    static boolean isHall(Doc d) {
        return d.name() != null && d.name().endsWith("청")
                && d.categoryName() != null && d.categoryName().contains("행정기관");
    }

    /** 이름으로 찾은 곳 몇 개 (전국, 정확도 순). 기준점 고르기 후보에 써요 */
    public List<Doc> keyword(String query, int size) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("query", query.strip());
        p.put("sort", "accuracy");
        p.put("size", String.valueOf(Math.max(1, Math.min(PAGE_SIZE, size))));
        return parse(call("/v2/local/search/keyword.json", p)).docs().stream().filter(KakaoLocalClient::hasPoint).toList();
    }

    static String addressOf(Doc d) {
        return d.roadAddress() != null ? d.roadAddress() : d.address();
    }

    private static boolean hasPoint(Doc d) {
        return d.lat() != null && d.lng() != null;
    }

    /**
     * 장소 찾기. query 가 비면 카테고리 검색, 있으면 키워드 검색 (둘 다 중심에서 20km 안, 카테고리 하나로 좁혀요).
     *
     * @param byDistance true: 가까운 순, false: 카카오 정확도 순
     */
    public Page search(String query, String categoryCode, Point center, boolean byDistance, int page) {
        Map<String, String> p = new LinkedHashMap<>();
        boolean keyword = query != null && !query.isBlank();
        if (keyword) {
            p.put("query", query.strip());
        }
        if (categoryCode != null) {
            p.put("category_group_code", categoryCode);
        }
        p.put("x", String.valueOf(center.lng()));
        p.put("y", String.valueOf(center.lat()));
        p.put("radius", String.valueOf(RADIUS));
        p.put("sort", byDistance || !keyword ? "distance" : "accuracy");
        p.put("page", String.valueOf(page));
        p.put("size", String.valueOf(PAGE_SIZE));
        return parse(call(keyword ? "/v2/local/search/keyword.json" : "/v2/local/search/category.json", p));
    }

    /**
     * 이름으로 한 곳 찾기 (여행 도우미가 추천한 장소가 진짜 있는지 확인). center 가 있으면 그 주변 20km 안에서
     * 정확도 순으로 첫 곳, 없으면 전국에서 첫 곳. 못 찾으면 null
     */
    public Doc findOne(String query, Point center) {
        List<Doc> docs = findAll(query, center, 1);
        return docs.isEmpty() ? null : docs.get(0);
    }

    /** 전국에서 이름으로 찾기 (정확도 순). 거리는 center 에서 잰 값이에요. 공항·역처럼 여행지에서 먼 곳을 찾을 때 */
    public List<Doc> searchEverywhere(String query, Point center) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("query", query.strip());
        p.put("x", String.valueOf(center.lng()));
        p.put("y", String.valueOf(center.lat()));
        p.put("sort", "accuracy");
        p.put("size", String.valueOf(PAGE_SIZE));
        return parse(call("/v2/local/search/keyword.json", p)).docs();
    }

    /** {@link #findOne} 과 같은 방식으로 앞에서부터 size 곳 */
    public List<Doc> findAll(String query, Point center, int size) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("query", query.strip());
        if (center != null) {
            p.put("x", String.valueOf(center.lng()));
            p.put("y", String.valueOf(center.lat()));
            p.put("radius", String.valueOf(RADIUS));
        }
        p.put("sort", "accuracy");
        p.put("size", String.valueOf(size));
        return parse(call("/v2/local/search/keyword.json", p)).docs();
    }

    private Response call(String path, Map<String, String> params) {
        if (!configured()) {
            throw new PlaceApiException(PlaceApiException.Kind.NO_KEY, "카카오 REST 키가 없어요");
        }
        String query = params.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(apiUrl + path + "?" + query))
                    .timeout(Duration.ofSeconds(8))
                    .header("Authorization", "KakaoAK " + key)
                    .GET().build();
        } catch (IllegalArgumentException e) {
            // 예외 내용에는 키가 들어 있어서 담지 않아요
            throw new PlaceApiException(PlaceApiException.Kind.KEY_REJECTED, "카카오 키로 요청을 만들지 못했어요");
        }
        try {
            HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(r.statusCode(), r.body());
        } catch (IOException e) {
            throw new PlaceApiException(PlaceApiException.Kind.ERROR, "카카오 연결 실패: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PlaceApiException(PlaceApiException.Kind.ERROR, "카카오 호출이 중단됐어요");
        }
    }

    record Response(int status, String body) {
    }

    /** 응답 읽기. 오류는 {"errorType":"...","message":"..."} 로 와요 */
    Page parse(Response r) {
        JsonNode root;
        try {
            root = json.readTree(r.body() == null ? "" : r.body());
        } catch (JacksonException e) {
            throw new PlaceApiException(kindOf(r.status()), "카카오 응답을 읽지 못했어요 (HTTP " + r.status() + ")");
        }
        if (r.status() != 200) {
            String msg = root.path("message").asString("");
            throw new PlaceApiException(kindOf(r.status()), "HTTP " + r.status() + " " + msg);
        }
        List<Doc> docs = new ArrayList<>();
        for (JsonNode d : root.path("documents")) {
            docs.add(new Doc(
                    text(d, "id"), text(d, "place_name"), text(d, "category_name"), text(d, "category_group_code"),
                    text(d, "phone"), text(d, "address_name"), text(d, "road_address_name"),
                    number(d, "y"), number(d, "x"), text(d, "place_url"),
                    number(d, "distance") == null ? null : number(d, "distance").intValue()));
        }
        JsonNode meta = root.path("meta");
        return new Page(docs, meta.path("is_end").asBoolean(true), meta.path("pageable_count").asInt(docs.size()));
    }

    static PlaceApiException.Kind kindOf(int status) {
        return switch (status) {
            case 401, 403 -> PlaceApiException.Kind.KEY_REJECTED;
            case 429 -> PlaceApiException.Kind.LIMIT;
            default -> PlaceApiException.Kind.ERROR;
        };
    }

    private static String text(JsonNode n, String field) {
        String v = n.path(field).asString("");
        return v.isBlank() ? null : v.strip();
    }

    private static Double number(JsonNode n, String field) {
        String v = n.path(field).asString("");
        if (v.isBlank()) {
            return null;
        }
        try {
            return Double.valueOf(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

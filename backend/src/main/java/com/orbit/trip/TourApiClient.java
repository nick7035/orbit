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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 한국관광공사 TourAPI (data.go.kr "한국관광공사_국문 관광정보 서비스_GW", KorService2).
 * 카카오로 찾은 장소에 사진·소개·운영시간·요금을 보강할 때만 써요. 받은 값만 그대로 돌려줘요.
 */
@Component
public class TourApiClient {

    /** 검색 결과 한 줄 */
    public record Item(String contentId, String contentTypeId, String title, Double lat, Double lng, String image) {
    }

    private final String serviceKey;
    private final String apiUrl;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    public TourApiClient(@Value("${orbit.travel.tour-api-key:}") String serviceKey,
                         @Value("${orbit.travel.tour-api-url:https://apis.data.go.kr/B551011/KorService2}") String apiUrl) {
        this.serviceKey = encodeKey(serviceKey == null ? "" : serviceKey.trim());
        this.apiUrl = apiUrl.endsWith("/") ? apiUrl.substring(0, apiUrl.length() - 1) : apiUrl;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public boolean configured() {
        return !serviceKey.isEmpty();
    }

    /** 이름으로 찾기 (최대 10개) */
    public List<Item> searchKeyword(String keyword) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("keyword", keyword);
        p.put("numOfRows", "10");
        List<Item> out = new ArrayList<>();
        for (JsonNode n : items(call("/searchKeyword2", p))) {
            out.add(new Item(text(n, "contentid"), text(n, "contenttypeid"), text(n, "title"),
                    number(n, "mapy"), number(n, "mapx"), https(text(n, "firstimage"))));
        }
        return out;
    }

    /** 공통 정보 (소개 overview, 대표 사진 firstimage, homepage). 없으면 빈 노드 */
    public JsonNode common(String contentId) {
        List<JsonNode> list = items(call("/detailCommon2", Map.of("contentId", contentId)));
        return list.isEmpty() ? json.createObjectNode() : list.get(0);
    }

    /** 소개 정보 (종류마다 칸이 달라요: 운영시간·쉬는 날·요금·체크인 등). 없으면 빈 노드 */
    public JsonNode intro(String contentId, String contentTypeId) {
        List<JsonNode> list = items(call("/detailIntro2", Map.of("contentId", contentId, "contentTypeId", contentTypeId)));
        return list.isEmpty() ? json.createObjectNode() : list.get(0);
    }

    private String call(String path, Map<String, String> params) {
        if (!configured()) {
            throw new PlaceApiException(PlaceApiException.Kind.NO_KEY, "TourAPI 키가 없어요");
        }
        String query = params.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request;
        try {
            URI uri = URI.create(apiUrl + path + "?serviceKey=" + serviceKey
                    + "&MobileOS=ETC&MobileApp=Orbit&_type=json&pageNo=1&" + query);
            request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).GET().build();
        } catch (IllegalArgumentException e) {
            // 예외 내용에는 주소(키)가 들어 있어서 담지 않아요
            throw new PlaceApiException(PlaceApiException.Kind.KEY_REJECTED, "TourAPI 키로 요청을 만들지 못했어요");
        }
        try {
            HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (r.statusCode() == 401 || r.statusCode() == 403) {
                throw new PlaceApiException(PlaceApiException.Kind.KEY_REJECTED, "HTTP " + r.statusCode());
            }
            if (r.statusCode() == 429) {
                throw new PlaceApiException(PlaceApiException.Kind.LIMIT, "HTTP 429");
            }
            return r.body();
        } catch (IOException e) {
            throw new PlaceApiException(PlaceApiException.Kind.ERROR, "TourAPI 연결 실패: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PlaceApiException(PlaceApiException.Kind.ERROR, "TourAPI 호출이 중단됐어요");
        }
    }

    /** 응답 → item 목록. 결과가 없으면 items 가 빈 글자("")로 와요. 키 오류는 XML 이나 관문 JSON 으로 와요 */
    List<JsonNode> items(String body) {
        String text = body == null ? "" : body.strip();
        if (text.startsWith("<")) {
            String msg = xmlMessage(text);
            throw new PlaceApiException(kindOfMessage(msg), msg);
        }
        JsonNode root;
        try {
            root = json.readTree(text);
        } catch (JacksonException e) {
            throw new PlaceApiException(kindOfMessage(text), "TourAPI 응답을 읽지 못했어요");
        }
        JsonNode gateway = root.path("OpenAPI_ServiceResponse").path("cmmMsgHeader");
        if (!gateway.isMissingNode()) {
            String msg = gateway.path("returnAuthMsg").asString(gateway.path("errMsg").asString(""));
            throw new PlaceApiException(kindOfMessage(msg), msg);
        }
        JsonNode header = root.path("response").path("header");
        String code = header.path("resultCode").asString("");
        if (code.isEmpty()) {
            // 일시 장애 때 오는 빈 응답을 "정보 없음"으로 읽어 오래 기억하지 않게요
            throw new PlaceApiException(PlaceApiException.Kind.ERROR, "TourAPI 응답에 결과 코드가 없어요");
        }
        if (!"0000".equals(code) && !"00".equals(code)) {
            String msg = header.path("resultMsg").asString("");
            throw new PlaceApiException(kindOfMessage(code + " " + msg), code + " " + msg);
        }
        JsonNode item = root.path("response").path("body").path("items").path("item");
        List<JsonNode> out = new ArrayList<>();
        if (item.isArray()) {
            item.forEach(out::add);
        } else if (item.isObject()) {
            out.add(item);
        }
        return out;
    }

    private static String xmlMessage(String xml) {
        for (String tag : List.of("returnAuthMsg", "resultMsg", "errMsg")) {
            Matcher m = Pattern.compile("<" + tag + ">([^<]*)</" + tag + ">").matcher(xml);
            if (m.find() && !m.group(1).isBlank()) {
                return m.group(1).strip();
            }
        }
        return "XML 응답";
    }

    static PlaceApiException.Kind kindOfMessage(String msg) {
        String m = msg == null ? "" : msg.toUpperCase();
        if (m.contains("LIMITED_NUMBER") || m.contains("LIMIT") || m.startsWith("22")) {
            return PlaceApiException.Kind.LIMIT;
        }
        if (m.contains("KEY") || m.contains("UNREGISTERED") || m.contains("FORBIDDEN") || m.contains("UNAUTHORIZED")
                || m.startsWith("30") || m.startsWith("20") || m.startsWith("31") || m.startsWith("32")) {
            return PlaceApiException.Kind.KEY_REJECTED;
        }
        return PlaceApiException.Kind.ERROR;
    }

    static String encodeKey(String key) {
        if (key.isEmpty() || key.contains("%")) {
            return key;
        }
        return URLEncoder.encode(key, StandardCharsets.UTF_8);
    }

    /** 관광공사 사진 주소는 http 로 와요. 배포 화면(https)에서 막히지 않게 https 로 */
    static String https(String url) {
        return url == null ? null : url.replaceFirst("^http://", "https://");
    }

    static String text(JsonNode n, String field) {
        String v = n.path(field).asString("");
        return v.isBlank() ? null : v.strip();
    }

    private static Double number(JsonNode n, String field) {
        String v = n.path(field).asString("");
        try {
            return v.isBlank() ? null : Double.valueOf(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

package com.orbit.weather;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
 * 기상청 API (공공데이터포털). 키 하나로 단기예보와 중기예보를 둘 다 불러요 (포털에서 두 서비스 모두 활용 신청해야 해요).
 * <ul>
 *   <li>단기예보 VilageFcstInfoService_2.0/getVilageFcst: 오늘~3일 뒤, 1시간 간격</li>
 *   <li>중기예보 MidFcstInfoService/getMidLandFcst (하늘·강수확률), getMidTa (최저·최고기온): 4~10일 뒤</li>
 * </ul>
 * 키는 주소에 들어가서, 로그에는 주소를 남기지 않아요.
 */
@Component
public class KmaClient {

    /** 기상청이 준 오류. kind 로 화면 안내를 골라요 */
    public static class KmaException extends RuntimeException {

        public enum Kind {
            /** 그 발표 시각 자료가 아직 없어요 (발표 직후) */
            NO_DATA,
            /** 키가 없거나 등록되지 않았어요 (발급 직후 1~2시간, 활용 신청 안 한 서비스) */
            KEY_REJECTED,
            /** 하루 호출 한도를 넘었어요 */
            LIMIT,
            /** 그 밖의 문제 (기상청 서버, 네트워크) */
            ERROR
        }

        private final Kind kind;

        public KmaException(Kind kind, String message) {
            super(message);
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmm");
    private static final DateTimeFormatter TM_FC = DateTimeFormatter.ofPattern("yyyyMMddHHmm");

    private final String serviceKey;
    private final String apiUrl;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    public KmaClient(@Value("${orbit.weather.service-key:}") String serviceKey,
                     @Value("${orbit.weather.api-url:https://apis.data.go.kr/1360000}") String apiUrl) {
        this.serviceKey = encodeKey(serviceKey == null ? "" : serviceKey.trim());
        this.apiUrl = apiUrl.endsWith("/") ? apiUrl.substring(0, apiUrl.length() - 1) : apiUrl;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** 키가 있는지 */
    public boolean configured() {
        return !serviceKey.isEmpty();
    }

    /** 단기예보 (base: 02·05·08·11·14·17·20·23시 발표) */
    public List<JsonNode> vilageFcst(LocalDateTime base, int nx, int ny) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("numOfRows", "2000");
        params.put("base_date", base.format(DATE));
        params.put("base_time", base.format(TIME));
        params.put("nx", String.valueOf(nx));
        params.put("ny", String.valueOf(ny));
        return call("/VilageFcstInfoService_2.0/getVilageFcst", params);
    }

    /** 중기 육상예보: wf{n}Am·wf{n}Pm·wf{n}(하늘), rnSt{n}Am·…(강수확률). 한 줄 */
    public JsonNode midLand(String regId, LocalDateTime tmFc) {
        return first(call("/MidFcstInfoService/getMidLandFcst", Map.of("numOfRows", "10", "regId", regId, "tmFc", tmFc.format(TM_FC))));
    }

    /** 중기 기온예보: taMin{n}·taMax{n}. 한 줄 */
    public JsonNode midTa(String regId, LocalDateTime tmFc) {
        return first(call("/MidFcstInfoService/getMidTa", Map.of("numOfRows", "10", "regId", regId, "tmFc", tmFc.format(TM_FC))));
    }

    private static JsonNode first(List<JsonNode> items) {
        if (items.isEmpty()) {
            throw new KmaException(KmaException.Kind.NO_DATA, "중기예보 자료가 비어 있어요");
        }
        return items.get(0);
    }

    private List<JsonNode> call(String path, Map<String, String> params) {
        if (!configured()) {
            throw new KmaException(KmaException.Kind.KEY_REJECTED, "키가 없어요");
        }
        String query = params.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request;
        try {
            URI uri = URI.create(apiUrl + path + "?serviceKey=" + serviceKey + "&pageNo=1&dataType=JSON&" + query);
            request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build();
        } catch (IllegalArgumentException e) {
            // 키에 주소에 못 쓰는 글자가 있어요. 예외 내용에는 주소(키)가 들어 있어서 담지 않아요
            throw new KmaException(KmaException.Kind.KEY_REJECTED, path + " 주소를 만들지 못했어요. 키를 확인해 주세요");
        }
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new KmaException(KmaException.Kind.ERROR, path + " 연결 실패: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KmaException(KmaException.Kind.ERROR, path + " 중단됨");
        }
        return parse(response.statusCode(), response.body(), json);
    }

    /** 응답 읽기. 키 오류는 dataType=JSON 이어도 XML 이나 글자로 와요 */
    static List<JsonNode> parse(int status, String body, JsonMapper json) {
        String text = body == null ? "" : body.strip();
        if (text.startsWith("<")) {
            String msg = xmlMessage(text);
            throw new KmaException(kindOfMessage(msg), msg);
        }
        if (!text.startsWith("{")) {
            if (status == 401 || status == 403) {
                throw new KmaException(KmaException.Kind.KEY_REJECTED, "HTTP " + status);
            }
            if (status == 429) {
                throw new KmaException(KmaException.Kind.LIMIT, "HTTP 429");
            }
            String head = text.length() > 80 ? text.substring(0, 80) : text;
            throw new KmaException(kindOfMessage(head), "HTTP " + status + " " + head);
        }
        JsonNode root;
        try {
            root = json.readTree(text);
        } catch (JacksonException e) {
            if (status == 429) {
                throw new KmaException(KmaException.Kind.LIMIT, "HTTP 429");
            }
            throw new KmaException(status == 401 || status == 403 ? KmaException.Kind.KEY_REJECTED : KmaException.Kind.ERROR,
                    "HTTP " + status + " JSON 을 읽지 못했어요");
        }
        if (status == 429) {
            throw new KmaException(KmaException.Kind.LIMIT, "HTTP 429");
        }
        // 포털 관문 오류: {"OpenAPI_ServiceResponse":{"cmmMsgHeader":{"errMsg":"SERVICE_KEY_IS_NOT_REGISTERED_ERROR","returnReasonCode":"30"}}}
        JsonNode gateway = root.path("OpenAPI_ServiceResponse").path("cmmMsgHeader");
        if (!gateway.isMissingNode()) {
            String reason = gateway.path("returnReasonCode").asString("");
            String err = gateway.path("errMsg").asString("");
            KmaException.Kind kind = switch (reason) {
                case "20", "30", "31", "32", "33" -> KmaException.Kind.KEY_REJECTED;
                case "22" -> KmaException.Kind.LIMIT;
                default -> kindOfMessage(err);
            };
            throw new KmaException(kind, reason + " " + err);
        }
        if (status == 401 || status == 403) {
            throw new KmaException(KmaException.Kind.KEY_REJECTED, "HTTP " + status);
        }
        JsonNode header = root.path("response").path("header");
        String code = header.path("resultCode").asString("");
        String msg = header.path("resultMsg").asString("");
        switch (code) {
            case "00" -> {
                // 정상
            }
            case "03" -> throw new KmaException(KmaException.Kind.NO_DATA, msg);
            case "20", "30", "31", "32", "33" -> throw new KmaException(KmaException.Kind.KEY_REJECTED, code + " " + msg);
            case "22" -> throw new KmaException(KmaException.Kind.LIMIT, msg);
            default -> throw new KmaException(KmaException.Kind.ERROR, "resultCode " + code + " " + msg);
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

    /** XML 오류에서 이유 꺼내기. returnAuthMsg(SERVICE_KEY_IS_NOT_REGISTERED_ERROR 같은 것)가 가장 자세해요 */
    private static String xmlMessage(String xml) {
        for (String tag : List.of("returnAuthMsg", "resultMsg", "errMsg")) {
            Matcher m = Pattern.compile("<" + tag + ">([^<]*)</" + tag + ">").matcher(xml);
            if (m.find() && !m.group(1).isBlank()) {
                return m.group(1).strip();
            }
        }
        return "XML 응답";
    }

    private static KmaException.Kind kindOfMessage(String msg) {
        String m = msg.toUpperCase();
        if (m.contains("LIMITED_NUMBER") || m.contains("LIMIT")) {
            return KmaException.Kind.LIMIT;
        }
        if (m.contains("KEY") || m.contains("UNAUTHORIZED") || m.contains("FORBIDDEN") || m.contains("UNREGISTERED")) {
            return KmaException.Kind.KEY_REJECTED;
        }
        if (m.contains("NO_DATA") || m.contains("NODATA")) {
            return KmaException.Kind.NO_DATA;
        }
        return KmaException.Kind.ERROR;
    }

    /**
     * 포털은 키를 두 가지로 줘요. 인코딩 키(%2B 처럼 이미 바뀐 것)는 그대로, 디코딩 키(+ / = 가 그대로)는 바꿔서 넣어요.
     */
    static String encodeKey(String key) {
        if (key.isEmpty() || key.contains("%")) {
            return key;
        }
        return URLEncoder.encode(key, StandardCharsets.UTF_8);
    }
}

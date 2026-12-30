package com.orbit.weather;

import java.util.Arrays;
import java.util.Optional;

/**
 * 팀이 고를 수 있는 날씨 지역 (시·도). 대표 도시의 위치로 예보를 받아요.
 * <ul>
 *   <li>lat·lon: 대표 도시 (시청·도청 근처) → 단기예보 격자로 바꿔요</li>
 *   <li>landRegId: 중기 육상예보 구역 (하늘·강수)</li>
 *   <li>taRegId: 중기 기온예보 도시</li>
 * </ul>
 * 강원은 영서·영동 날씨가 많이 달라서 둘로 나눴어요.
 */
public enum WeatherRegion {

    SEOUL("서울", "서울", 37.5665, 126.9780, "11B00000", "11B10101"),
    INCHEON("인천", "인천", 37.4563, 126.7052, "11B00000", "11B20201"),
    GYEONGGI("경기", "수원", 37.2636, 127.0286, "11B00000", "11B20601"),
    GANGWON_WEST("강원 영서", "춘천", 37.8813, 127.7298, "11D10000", "11D10301"),
    GANGWON_EAST("강원 영동", "강릉", 37.7519, 128.8761, "11D20000", "11D20501"),
    DAEJEON("대전", "대전", 36.3504, 127.3845, "11C20000", "11C20401"),
    SEJONG("세종", "세종", 36.4800, 127.2890, "11C20000", "11C20404"),
    CHUNGBUK("충북", "청주", 36.6424, 127.4890, "11C10000", "11C10301"),
    CHUNGNAM("충남", "천안", 36.8151, 127.1139, "11C20000", "11C20301"),
    GWANGJU("광주", "광주", 35.1595, 126.8526, "11F20000", "11F20501"),
    JEONBUK("전북", "전주", 35.8242, 127.1480, "11F10000", "11F10201"),
    JEONNAM("전남", "목포", 34.8118, 126.3922, "11F20000", "21F20801"),
    DAEGU("대구", "대구", 35.8714, 128.6014, "11H10000", "11H10701"),
    GYEONGBUK("경북", "안동", 36.5684, 128.7294, "11H10000", "11H10501"),
    BUSAN("부산", "부산", 35.1796, 129.0756, "11H20000", "11H20201"),
    ULSAN("울산", "울산", 35.5384, 129.3114, "11H20000", "11H20101"),
    GYEONGNAM("경남", "창원", 35.2280, 128.6811, "11H20000", "11H20301"),
    JEJU("제주", "제주", 33.4996, 126.5312, "11G00000", "11G00201");

    /** 팀이 지역을 아직 고르지 않았으면 */
    public static final WeatherRegion DEFAULT = SEOUL;

    private final String label;
    private final String city;
    private final double lat;
    private final double lon;
    private final String landRegId;
    private final String taRegId;
    private final KmaGrid.Point grid;

    WeatherRegion(String label, String city, double lat, double lon, String landRegId, String taRegId) {
        this.label = label;
        this.city = city;
        this.lat = lat;
        this.lon = lon;
        this.landRegId = landRegId;
        this.taRegId = taRegId;
        this.grid = KmaGrid.of(lat, lon);
    }

    public static Optional<WeatherRegion> find(String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return Arrays.stream(values()).filter(r -> r.name().equalsIgnoreCase(code.trim())).findFirst();
    }

    public String label() {
        return label;
    }

    public String city() {
        return city;
    }

    public double lat() {
        return lat;
    }

    public double lon() {
        return lon;
    }

    public String landRegId() {
        return landRegId;
    }

    public String taRegId() {
        return taRegId;
    }

    public KmaGrid.Point grid() {
        return grid;
    }
}

package com.orbit.trip;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.orbit.weather.WeatherDtos.DayForecast;
import com.orbit.weather.WeatherDtos.TeamWeather;
import com.orbit.weather.WeatherRegion;
import com.orbit.weather.WeatherService;

/**
 * 여행지 날씨: 여행 정보의 지역(시·도)으로 기존 기상청 날씨(WeatherService)를 그대로 써요.
 * <ul>
 *   <li>예보는 오늘부터 최대 10일 뒤까지예요. 그보다 먼 여행 날짜는 "아직 예보가 없어요"(NOT_YET)</li>
 *   <li>지난 날짜는 PAST (지난 날씨는 보여 주지 않아요)</li>
 *   <li>키가 없으면 NO_KEY, 지역을 안 정했으면 NO_REGION, 기상청에서 못 받으면 ERROR</li>
 * </ul>
 * 기상청을 부르는 동안 DB 트랜잭션을 잡지 않게, 여행 정보는 먼저 읽고 나서 날씨를 받아요.
 */
@Service
public class TripWeatherService {

    static final String NO_KEY = "날씨를 보려면 서버 .env 에 기상청 키(KMA_SERVICE_KEY)가 필요해요.";
    static final String NO_REGION = "여행 정보에서 지역을 고르면 그 지역 날씨를 보여 줘요.";
    static final String ERROR = "기상청에서 날씨를 받지 못했어요. 잠시 뒤 다시 해 보세요.";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int UPCOMING = 3;
    private static final int MAX_DAYS = 60;
    /** 기상청 예보는 오늘부터 10일 뒤까지예요. 10일째는 아침 발표가 나와야 있어요 */
    private static final int FORECAST_DAYS = 10;

    private final TripService trip;
    private final WeatherService weather;
    private final Clock clock;

    public TripWeatherService(TripService trip, WeatherService weather, Clock clock) {
        this.trip = trip;
        this.weather = weather;
        this.clock = clock;
    }

    public TripDtos.TripWeather weather(long teamId, long userId) {
        return weather(teamId, userId, null);
    }

    /**
     * @param preview 저장하지 않고 이 지역으로 미리 보기 (대시보드에서 지역을 고르는 중일 때). null 이면 여행 정보의 지역
     */
    public TripDtos.TripWeather weather(long teamId, long userId, String preview) {
        TripDtos.Info info = trip.info(teamId, userId); // 팀원·여행 팀 확인도 여기서
        String code = preview == null || preview.isBlank() ? info.regionCode() : preview;
        WeatherRegion region = WeatherRegion.find(code).orElse(null);
        if (region == null) {
            return new TripDtos.TripWeather("NO_REGION", NO_REGION, null, null, List.of(), List.of(), null, null);
        }
        if (!weather.configured()) {
            return new TripDtos.TripWeather("NO_KEY", NO_KEY, region.label(), region.city(), List.of(), List.of(),
                    null, null);
        }
        return build(info, weather.regionWeather(region), LocalDate.now(clock.withZone(KST)));
    }

    /** 기상청 일별 예보를 여행 날짜에 맞춰요 */
    static TripDtos.TripWeather build(TripDtos.Info info, TeamWeather w, LocalDate today) {
        String label = w.region().label();
        String city = w.region().city();
        if (w.days().isEmpty()) {
            return new TripDtos.TripWeather("ERROR", w.message() != null ? w.message() : ERROR, label, city,
                    List.of(), List.of(), null, null);
        }
        Map<LocalDate, DayForecast> byDate = w.days().stream()
                .collect(Collectors.toMap(DayForecast::date, Function.identity(), (a, b) -> a));
        LocalDate until = w.days().stream().map(DayForecast::date).max(LocalDate::compareTo).orElse(today);

        List<TripDtos.WeatherDay> days = new ArrayList<>();
        if (info.startDate() != null) {
            LocalDate end = info.endDate() != null ? info.endDate() : info.startDate();
            for (LocalDate d = info.startDate(); !d.isAfter(end) && days.size() < MAX_DAYS; d = d.plusDays(1)) {
                if (d.isBefore(today)) {
                    days.add(new TripDtos.WeatherDay(d, "PAST", null));
                } else if (byDate.containsKey(d)) {
                    days.add(new TripDtos.WeatherDay(d, "FORECAST", byDate.get(d)));
                } else if (!d.isAfter(until) || d.isBefore(today.plusDays(FORECAST_DAYS))) {
                    // 나왔을 날짜인데 없으면 기상청에서 일부를 받지 못한 거예요
                    days.add(new TripDtos.WeatherDay(d, "MISSING", null));
                } else {
                    days.add(new TripDtos.WeatherDay(d, "NOT_YET", null));
                }
            }
        }
        // "지금 날씨" 자리라서, 가까운 날 예보를 못 받았으면 며칠 뒤 예보로 채우지 않아요
        List<DayForecast> upcoming = w.days().stream()
                .filter(d -> !d.date().isBefore(today) && d.date().isBefore(today.plusDays(UPCOMING))).toList();
        OffsetDateTime issued = w.shortIssuedAt() != null ? w.shortIssuedAt() : w.midIssuedAt();
        return new TripDtos.TripWeather("READY", w.message(), label, city, days, upcoming, until, issued);
    }
}

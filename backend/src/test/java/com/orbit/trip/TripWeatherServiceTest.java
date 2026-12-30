package com.orbit.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.orbit.weather.Sky;
import com.orbit.weather.WeatherDtos.DayForecast;
import com.orbit.weather.WeatherDtos.RegionItem;
import com.orbit.weather.WeatherDtos.TeamWeather;
import com.orbit.weather.WeatherService;

/** 여행지 날씨: 기상청 예보를 여행 날짜에 맞추기 */
class TripWeatherServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);

    private static DayForecast day(LocalDate d) {
        return new DayForecast(d, -2, 6, Sky.CLEAR, "맑음", 10, null, null, "SHORT");
    }

    /** 오늘~10일 뒤 (11일) */
    private static TeamWeather elevenDays() {
        List<DayForecast> days = TODAY.datesUntil(TODAY.plusDays(11)).map(TripWeatherServiceTest::day).toList();
        return new TeamWeather(true, null, new RegionItem("GANGWON_EAST", "강원 영동", "강릉"), true, false, days,
                List.of(), null, null);
    }

    private static TripDtos.Info info(String region, LocalDate start, LocalDate end) {
        return new TripDtos.Info(1, "강릉", region, null, start, end, 0, null, true);
    }

    @Test
    void 예보_범위를_넘는_날은_아직_예보가_없다() {
        // 12/11 ~ 12/14: 12/11·12/12 는 예보 있음, 12/13·12/14 는 아직
        TripDtos.TripWeather w = TripWeatherService.build(
                info("GANGWON_EAST", LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 14)), elevenDays(), TODAY);

        assertThat(w.state()).isEqualTo("READY");
        assertThat(w.tripDays()).extracting(TripDtos.WeatherDay::status)
                .containsExactly("FORECAST", "FORECAST", "NOT_YET", "NOT_YET");
        assertThat(w.tripDays().get(2).forecast()).isNull();
        assertThat(w.forecastUntil()).isEqualTo(LocalDate.of(2026, 12, 12));
        assertThat(w.upcoming()).hasSize(3);
    }

    @Test
    void 지난_날은_PAST() {
        TripDtos.TripWeather w = TripWeatherService.build(
                info("GANGWON_EAST", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3)), elevenDays(), TODAY);

        assertThat(w.tripDays()).extracting(TripDtos.WeatherDay::status)
                .containsExactly("PAST", "FORECAST", "FORECAST");
    }

    @Test
    void 날짜를_안_정했으면_여행_날짜는_비고_지금_날씨만() {
        TripDtos.TripWeather w = TripWeatherService.build(info("GANGWON_EAST", null, null), elevenDays(), TODAY);

        assertThat(w.tripDays()).isEmpty();
        assertThat(w.upcoming()).extracting(DayForecast::date).containsExactly(TODAY, TODAY.plusDays(1), TODAY.plusDays(2));
    }

    @Test
    void 기상청에서_못_받으면_ERROR와_안내() {
        TeamWeather empty = new TeamWeather(false, "기상청 오류", new RegionItem("SEOUL", "서울", "서울"), true, false,
                List.of(), List.of(), null, null);

        TripDtos.TripWeather w = TripWeatherService.build(info("SEOUL", TODAY, TODAY), empty, TODAY);

        assertThat(w.state()).isEqualTo("ERROR");
        assertThat(w.message()).isEqualTo("기상청 오류");
    }

    @Test
    void 키가_없거나_지역이_없으면_기상청을_부르지_않는다() {
        TripService trip = mock(TripService.class);
        WeatherService weather = mock(WeatherService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        TripWeatherService service = new TripWeatherService(trip, weather, clock);

        when(trip.info(1, 1)).thenReturn(info(null, TODAY, TODAY));
        assertThat(service.weather(1, 1).state()).isEqualTo("NO_REGION");

        when(trip.info(1, 1)).thenReturn(info("BUSAN", TODAY, TODAY));
        when(weather.configured()).thenReturn(false);
        TripDtos.TripWeather noKey = service.weather(1, 1);
        assertThat(noKey.state()).isEqualTo("NO_KEY");
        assertThat(noKey.regionLabel()).isEqualTo("부산");

        verify(weather, never()).regionWeather(any());
    }

    @Test
    void 지역을_안_정했어도_고른_지역으로_미리_볼_수_있다() {
        TripService trip = mock(TripService.class);
        WeatherService weather = mock(WeatherService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        TripWeatherService service = new TripWeatherService(trip, weather, clock);
        when(trip.info(1, 1)).thenReturn(info(null, TODAY, TODAY));
        when(weather.configured()).thenReturn(false);

        TripDtos.TripWeather preview = service.weather(1, 1, "GANGWON_EAST");

        assertThat(preview.state()).isEqualTo("NO_KEY");
        assertThat(preview.regionLabel()).isEqualTo("강원 영동");
        assertThat(service.weather(1, 1, "").state()).isEqualTo("NO_REGION");
    }

    @Test
    void 가까운_날_예보를_못_받으면_며칠_뒤를_지금_날씨로_보여_주지_않는다() {
        List<DayForecast> later = TODAY.plusDays(4).datesUntil(TODAY.plusDays(11)).map(TripWeatherServiceTest::day).toList();
        TeamWeather w = new TeamWeather(true, "안내", new RegionItem("GANGWON_EAST", "강원 영동", "강릉"), true, false, later,
                List.of(), null, null);

        TripDtos.TripWeather t = TripWeatherService.build(info("GANGWON_EAST", TODAY, TODAY.plusDays(4)), w, TODAY);

        assertThat(t.upcoming()).isEmpty();
        assertThat(t.tripDays()).extracting(TripDtos.WeatherDay::status)
                .containsExactly("MISSING", "MISSING", "MISSING", "MISSING", "FORECAST");
    }
}

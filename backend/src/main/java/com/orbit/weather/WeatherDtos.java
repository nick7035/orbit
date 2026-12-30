package com.orbit.weather;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

public final class WeatherDtos {

    private WeatherDtos() {
    }

    @Schema(description = "날씨 지역 (시·도)")
    public record RegionItem(
            @Schema(description = "지역 코드", example = "SEOUL") String code,
            @Schema(description = "지역 이름", example = "서울") String label,
            @Schema(description = "예보를 받는 대표 도시", example = "서울") String city) {

        static RegionItem of(WeatherRegion r) {
            return new RegionItem(r.name(), r.label(), r.city());
        }
    }

    @Schema(description = "오전 또는 오후 날씨")
    public record HalfDay(
            @Schema(description = "하늘·강수: CLEAR, PARTLY_CLOUDY, CLOUDY, SHOWER, RAIN, RAIN_SNOW, SNOW") Sky sky,
            @Schema(description = "기상청 표현", example = "구름많고 비") String text,
            @Schema(description = "강수확률 (%)", example = "60") Integer pop) {
    }

    @Schema(description = "하루 예보")
    public record DayForecast(
            @Schema(description = "날짜 (한국)", example = "2026-12-02") LocalDate date,
            @Schema(description = "최저기온 (℃). 모르면 null") Integer minTemp,
            @Schema(description = "최고기온 (℃). 모르면 null") Integer maxTemp,
            @Schema(description = "하루 대표 하늘·강수 (오전·오후 중 궂은 쪽). 모르면 null") Sky sky,
            @Schema(description = "하루 대표 기상청 표현", example = "흐리고 비") String text,
            @Schema(description = "하루 중 가장 높은 강수확률 (%)") Integer pop,
            @Schema(description = "오전 (0~12시). 지난 시간이거나 8일 뒤부터는 null") HalfDay am,
            @Schema(description = "오후 (12~24시). 8일 뒤부터는 null") HalfDay pm,
            @Schema(description = "SHORT: 단기예보(시간별을 모은 값), MID: 중기예보") String source) {
    }

    @Schema(description = "한 시각의 예보 (단기예보)")
    public record HourForecast(
            @Schema(description = "날짜 (한국)", example = "2026-12-02") LocalDate date,
            @Schema(description = "시 (0~23, 한국)", example = "15") int hour,
            @Schema(description = "하늘·강수. 모르면 null") Sky sky,
            @Schema(description = "기상청 표현", example = "흐리고 비") String text,
            @Schema(description = "기온 (℃). 모르면 null") Integer temp,
            @Schema(description = "강수확률 (%)") Integer pop,
            @Schema(description = "1시간 강수량. 비가 없으면 null", example = "1.0mm") String rain,
            @Schema(description = "1시간 새로 쌓이는 눈. 눈이 없으면 null", example = "1.0cm") String snow,
            @Schema(description = "습도 (%)") Integer humidity,
            @Schema(description = "풍속 (m/s)", example = "2.3") Double wind) {
    }

    @Schema(description = "팀 날씨 (일별 예보)")
    public record TeamWeather(
            @Schema(description = "예보를 보여 줄 수 있는지 (키가 없거나 기상청 서버 문제면 false)") boolean available,
            @Schema(description = "안내 문구. 일부만 받았거나 못 받았을 때") String message,
            @Schema(description = "예보 지역") RegionItem region,
            @Schema(description = "팀이 지역을 정했는지 (false 면 기본 지역 서울)") boolean regionSaved,
            @Schema(description = "내가 지역을 바꿀 수 있는지 (팀장·관리자)") boolean canEdit,
            @Schema(description = "오늘부터 최대 11일 (오늘~3일 뒤는 단기예보, 그 뒤는 중기예보)") List<DayForecast> days,
            @Schema(description = "시간대별 예보. 지금 시각부터 단기예보가 나온 데까지 (3~4일 뒤)") List<HourForecast> hours,
            @Schema(description = "단기예보 발표 시각") OffsetDateTime shortIssuedAt,
            @Schema(description = "중기예보 발표 시각") OffsetDateTime midIssuedAt) {
    }

    @Schema(description = "팀 날씨 지역 바꾸기")
    public record RegionRequest(
            @Schema(description = "지역 코드 (GET /api/weather/regions)", example = "BUSAN") @NotBlank String region) {
    }
}

package com.orbit.weather;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "날씨", description = "기상청 단기·중기예보로 팀 지역의 일별 날씨 (오늘~10일 뒤)")
@RestController
public class WeatherController {

    private final WeatherService weather;

    public WeatherController(WeatherService weather) {
        this.weather = weather;
    }

    @Operation(summary = "고를 수 있는 지역", description = "시·도 (강원은 영서·영동). 지역마다 대표 도시의 예보를 보여 줘요")
    @GetMapping("/api/weather/regions")
    public ApiResponse<List<WeatherDtos.RegionItem>> regions(@LoginUser long userId) {
        return ApiResponse.ok(weather.regions());
    }

    @Operation(summary = "팀 날씨", description = "팀원만. 팀 지역(안 정했으면 서울)의 오늘~10일 뒤 일별 예보. "
            + "오늘~3일 뒤는 단기예보, 그 뒤는 중기예보. hours 는 지금부터의 시간대별 예보. 키가 없거나 기상청이 안 되면 available=false 와 message")
    @GetMapping("/api/teams/{teamId}/weather")
    public ApiResponse<WeatherDtos.TeamWeather> teamWeather(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(weather.teamWeather(teamId, userId));
    }

    @Operation(summary = "팀 날씨 지역 바꾸기", description = "팀장·관리자만. region 은 /api/weather/regions 의 code")
    @PutMapping("/api/teams/{teamId}/weather/region")
    public ApiResponse<WeatherDtos.RegionItem> setRegion(@PathVariable long teamId,
                                                         @Valid @RequestBody WeatherDtos.RegionRequest req,
                                                         @LoginUser long userId) {
        return ApiResponse.ok(weather.setRegion(teamId, userId, req.region()));
    }
}

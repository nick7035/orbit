package com.orbit.trip;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "여행 장소", description = "장소 찾기(카카오 로컬)·상세 보강(한국관광공사)·즐겨찾기. 키는 서버에만 있어요")
@RestController
public class PlaceController {

    private final PlaceService places;

    public PlaceController(PlaceService places) {
        this.places = places;
    }

    @Operation(summary = "종류별 세부 분류", description = "FOOD(음식점·카페), SIGHT(관광명소·문화시설), STAY(숙박)")
    @GetMapping("/api/trip/place-categories")
    public ApiResponse<Map<String, List<PlaceDtos.Category>>> categories(@LoginUser long userId) {
        return ApiResponse.ok(places.categories());
    }

    @Operation(summary = "장소 찾기", description = "지역(비면 여행지)의 기준점(시·군청, 또는 lat·lng 로 고른 곳)에서 20km 안. sort=distance(거리순)|name(이름순). "
            + "키가 없거나 막히면 state 와 message 로 알려요")
    @GetMapping("/api/teams/{teamId}/trip/places/search")
    public ApiResponse<PlaceDtos.Search> search(@PathVariable long teamId,
                                                @RequestParam String kind,
                                                @RequestParam(required = false) String code,
                                                @RequestParam(required = false) String area,
                                                @RequestParam(required = false) String query,
                                                @RequestParam(defaultValue = "distance") String sort,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(required = false) Double lat,
                                                @RequestParam(required = false) Double lng,
                                                @RequestParam(required = false) String centerName,
                                                @LoginUser long userId) {
        return ApiResponse.ok(places.search(teamId, userId, kind, code, area, query, sort, page, lat, lng, centerName));
    }

    @Operation(summary = "장소 찾기 기준점 후보", description = "지역(비면 여행지)의 기본 기준점(시·군청), 이름으로 찾은 곳, "
            + "팀이 저장한 장소. 고른 곳의 lat·lng 를 장소 찾기에 넘기면 그 점에서 20km 안을 찾아요")
    @GetMapping("/api/teams/{teamId}/trip/places/centers")
    public ApiResponse<PlaceDtos.Centers> centers(@PathVariable long teamId,
                                                  @RequestParam(required = false) String area,
                                                  @LoginUser long userId) {
        return ApiResponse.ok(places.centers(teamId, userId, area));
    }

    @Operation(summary = "장소 상세 (한국관광공사)", description = "이름으로 찾고 좌표가 500m 안이면 같은 곳으로 봐요. "
            + "사진·소개·이용 시간·요금 중 관광공사가 준 칸만")
    @GetMapping("/api/teams/{teamId}/trip/places/detail")
    public ApiResponse<PlaceDtos.Detail> detail(@PathVariable long teamId,
                                                @RequestParam String name,
                                                @RequestParam(required = false) Double lat,
                                                @RequestParam(required = false) Double lng,
                                                @LoginUser long userId) {
        return ApiResponse.ok(places.detail(teamId, userId, name, lat, lng));
    }

    @Operation(summary = "즐겨찾기한 장소", description = "일정에만 쓰는 장소는 빠져요")
    @GetMapping("/api/teams/{teamId}/trip/places")
    public ApiResponse<List<PlaceDtos.Saved>> saved(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(places.saved(teamId, userId));
    }

    @Operation(summary = "지도에 보일 장소 (즐겨찾기 + 일정에 쓴 장소)")
    @GetMapping("/api/teams/{teamId}/trip/places/map")
    public ApiResponse<List<PlaceDtos.Saved>> onMap(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(places.onMap(teamId, userId));
    }

    @Operation(summary = "장소 저장 (즐겨찾기)",
            description = "장소 찾기 결과를 그대로 보내요. 이미 즐겨찾기면 그대로, 일정에만 쓰던 장소면 즐겨찾기에 넣어요")
    @PostMapping("/api/teams/{teamId}/trip/places")
    public ApiResponse<List<PlaceDtos.Saved>> save(@PathVariable long teamId,
                                                   @Valid @RequestBody PlaceDtos.SaveRequest req,
                                                   @LoginUser long userId) {
        return ApiResponse.ok(places.save(teamId, userId, req));
    }

    @DeleteMapping("/api/teams/{teamId}/trip/places/{id}")
    public ApiResponse<List<PlaceDtos.Saved>> delete(@PathVariable long teamId, @PathVariable long id,
                                                     @RequestParam(defaultValue = "false") boolean withSchedule,
                                                     @Parameter(description = "확인창에서 보여 준 일정 id. 그 사이 달라졌으면 지우지 않고 409")
                                                     @RequestParam(required = false) List<Long> schedules,
                                                     @LoginUser long userId) {
        return ApiResponse.ok(places.delete(teamId, userId, id, withSchedule, schedules));
    }
}

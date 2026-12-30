package com.orbit.trip;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.TeamLookup;
import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.weather.KmaClient;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "여행", description = "여행 템플릿 (국내): 여행 정보·일정·경비·준비물·대시보드")
@RestController
public class TripController {

    private final TripService trip;
    private final TripWeatherService tripWeather;
    private final TeamLookup team;
    private final KmaClient kma;
    private final boolean kakaoLocal;
    private final boolean tourApi;

    public TripController(TripService trip, TripWeatherService tripWeather, TeamLookup team, KmaClient kma,
                          @Value("${orbit.travel.kakao-rest-key:}") String kakaoRestKey,
                          @Value("${orbit.travel.tour-api-key:}") String tourApiKey) {
        this.trip = trip;
        this.tripWeather = tripWeather;
        this.team = team;
        this.kma = kma;
        // 키 값은 들고 있지 않고 "있는지"만 기억해요
        this.kakaoLocal = kakaoRestKey != null && !kakaoRestKey.isBlank();
        this.tourApi = tourApiKey != null && !tourApiKey.isBlank();
    }

    @Operation(summary = "외부 API 키 설정 여부", description = "키 값은 보내지 않아요. 없으면 화면이 \"설정이 필요해요\" 안내를 보여요")
    @GetMapping("/api/teams/{teamId}/trip/config")
    public ApiResponse<TripDtos.Config> config(@PathVariable long teamId, @LoginUser long userId) {
        team.requireMember(teamId, userId);
        return ApiResponse.ok(new TripDtos.Config(kma.configured(), kakaoLocal, tourApi));
    }

    @Operation(summary = "여행 대시보드", description = "남은 날짜, 일정·저장 장소 수, 예산·지출, 준비물, 가까운 날 일정")
    @GetMapping("/api/teams/{teamId}/trip/dashboard")
    public ApiResponse<TripDtos.Dashboard> dashboard(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(trip.dashboard(teamId, userId));
    }

    @Operation(summary = "여행지 날씨", description = "여행 정보의 지역으로 기상청 예보(오늘~10일 뒤)를 여행 날짜에 맞춰요. "
            + "더 먼 날짜는 NOT_YET, 키가 없으면 state=NO_KEY")
    @GetMapping("/api/teams/{teamId}/trip/weather")
    public ApiResponse<TripDtos.TripWeather> weather(@PathVariable long teamId,
                                                     @RequestParam(required = false) String region,
                                                     @LoginUser long userId) {
        return ApiResponse.ok(tripWeather.weather(teamId, userId, region));
    }

    // ── 여행 정보 ─────────────────────────────────────

    @GetMapping("/api/teams/{teamId}/trip")
    public ApiResponse<TripDtos.Info> info(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(trip.info(teamId, userId));
    }

    @Operation(summary = "여행 정보 바꾸기", description = "팀장·관리자만. 여행지, 날씨 지역, 출발·도착일, 예산")
    @PutMapping("/api/teams/{teamId}/trip")
    public ApiResponse<TripDtos.Info> updateInfo(@PathVariable long teamId, @Valid @RequestBody TripDtos.InfoRequest req,
                                                 @LoginUser long userId) {
        return ApiResponse.ok(trip.updateInfo(teamId, userId, req));
    }

    @Operation(summary = "날씨 지역만 바꾸기", description = "팀장·관리자만. 날짜·예산은 그대로 두고 지역만 바꿔요. 여행지가 비어 있으면 함께 보낸 이름으로 채워요")
    @PatchMapping("/api/teams/{teamId}/trip/region")
    public ApiResponse<TripDtos.Info> updateRegion(@PathVariable long teamId,
                                                   @Valid @RequestBody TripDtos.RegionRequest req,
                                                   @LoginUser long userId) {
        return ApiResponse.ok(trip.updateRegion(teamId, userId, req));
    }

    @Operation(summary = "대표 사진 올리기", description = "팀장·관리자만. PNG·JPG·WEBP, 5MB 까지")
    @PostMapping(value = "/api/teams/{teamId}/trip/cover", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<TripDtos.CoverResponse> uploadCover(@PathVariable long teamId,
                                                           @RequestPart("file") MultipartFile file,
                                                           @LoginUser long userId) {
        return ApiResponse.ok(trip.uploadCover(teamId, userId, file));
    }

    @DeleteMapping("/api/teams/{teamId}/trip/cover")
    public ApiResponse<Void> deleteCover(@PathVariable long teamId, @LoginUser long userId) {
        trip.deleteCover(teamId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "대표 사진 보기", description = "로그인 없이 (주소가 무작위라 짐작할 수 없어요)")
    @GetMapping("/api/trip/covers/{token}")
    public ResponseEntity<Resource> cover(@PathVariable String token) {
        TripRepository.Cover cover = trip.cover(token);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(cover.mimeType().toLowerCase(Locale.ROOT)))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePrivate())
                .body(trip.load(cover));
    }

    @Operation(summary = "일정 자동 완료 켜기·끄기", description = "팀장·관리자만. 켜면 끝난 일정(시작 + 소요 시간, 시간이 없으면 그날이 지나면)이 완료로 바뀌어요")
    @PutMapping("/api/teams/{teamId}/trip/auto-done")
    public ApiResponse<TripDtos.Info> autoDone(@PathVariable long teamId, @RequestBody TripDtos.AutoDoneRequest req,
                                               @LoginUser long userId) {
        return ApiResponse.ok(trip.setAutoDone(teamId, userId, req.enabled()));
    }

    // ── 일정 ───────────────────────────────────────

    @GetMapping("/api/teams/{teamId}/trip/schedule")
    public ApiResponse<List<TripDtos.ScheduleItem>> schedule(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(trip.schedule(teamId, userId));
    }

    @PostMapping("/api/teams/{teamId}/trip/schedule")
    public ApiResponse<TripDtos.ScheduleItem> addSchedule(@PathVariable long teamId,
                                                          @Valid @RequestBody TripDtos.ScheduleRequest req,
                                                          @LoginUser long userId) {
        return ApiResponse.ok(trip.addSchedule(teamId, userId, req));
    }

    @PutMapping("/api/teams/{teamId}/trip/schedule/{id}")
    public ApiResponse<TripDtos.ScheduleItem> updateSchedule(@PathVariable long teamId, @PathVariable long id,
                                                             @Valid @RequestBody TripDtos.ScheduleRequest req,
                                                             @LoginUser long userId) {
        return ApiResponse.ok(trip.updateSchedule(teamId, userId, id, req));
    }

    @Operation(summary = "숙소 체크인·체크아웃 넣기", description = "두 일정을 한 번에 저장해요. 하나라도 안 되면 둘 다 넣지 않아요")
    @PostMapping("/api/teams/{teamId}/trip/schedule/stay")
    public ApiResponse<List<TripDtos.ScheduleItem>> addStay(@PathVariable long teamId,
                                                            @Valid @RequestBody TripDtos.StayRequest req,
                                                            @LoginUser long userId) {
        return ApiResponse.ok(trip.addStay(teamId, userId, req));
    }

    @Operation(summary = "일정의 바뀐 칸만 고치기", description = "changed 에 적은 칸만 바꿔요. 그 사이 팀원이 바꾼 다른 칸은 그대로 남아요")
    @PatchMapping("/api/teams/{teamId}/trip/schedule/{id}")
    public ApiResponse<TripDtos.ScheduleItem> patchSchedule(@PathVariable long teamId, @PathVariable long id,
                                                            @Valid @RequestBody TripDtos.SchedulePatch req,
                                                            @LoginUser long userId) {
        return ApiResponse.ok(trip.patchSchedule(teamId, userId, id, req));
    }

    @PatchMapping("/api/teams/{teamId}/trip/schedule/{id}/done")
    public ApiResponse<TripDtos.ScheduleItem> scheduleDone(@PathVariable long teamId, @PathVariable long id,
                                                           @RequestBody TripDtos.DoneRequest req,
                                                           @LoginUser long userId) {
        return ApiResponse.ok(trip.setScheduleDone(teamId, userId, id, req.done()));
    }

    @DeleteMapping("/api/teams/{teamId}/trip/schedule/{id}")
    public ApiResponse<Void> deleteSchedule(@PathVariable long teamId, @PathVariable long id, @LoginUser long userId) {
        trip.deleteSchedule(teamId, userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "일정 순서 바꾸기", description = "같은 날짜의 일정 id 를 새 순서대로 전부 보내요")
    @PutMapping("/api/teams/{teamId}/trip/schedule/order")
    public ApiResponse<List<TripDtos.ScheduleItem>> reorder(@PathVariable long teamId,
                                                            @Valid @RequestBody TripDtos.OrderRequest req,
                                                            @LoginUser long userId) {
        return ApiResponse.ok(trip.reorder(teamId, userId, req));
    }

    // ── 경비 ───────────────────────────────────────

    @GetMapping("/api/teams/{teamId}/trip/expenses")
    public ApiResponse<TripDtos.Expenses> expenses(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(trip.expenses(teamId, userId));
    }

    @PostMapping("/api/teams/{teamId}/trip/expenses")
    public ApiResponse<TripDtos.Expenses> addExpense(@PathVariable long teamId,
                                                     @Valid @RequestBody TripDtos.ExpenseRequest req,
                                                     @LoginUser long userId) {
        return ApiResponse.ok(trip.addExpense(teamId, userId, req));
    }

    @PutMapping("/api/teams/{teamId}/trip/expenses/{id}")
    public ApiResponse<TripDtos.Expenses> updateExpense(@PathVariable long teamId, @PathVariable long id,
                                                        @Valid @RequestBody TripDtos.ExpenseRequest req,
                                                        @LoginUser long userId) {
        return ApiResponse.ok(trip.updateExpense(teamId, userId, id, req));
    }

    @DeleteMapping("/api/teams/{teamId}/trip/expenses/{id}")
    public ApiResponse<TripDtos.Expenses> deleteExpense(@PathVariable long teamId, @PathVariable long id,
                                                        @LoginUser long userId) {
        return ApiResponse.ok(trip.deleteExpense(teamId, userId, id));
    }

    // ── 예상 경비 ──────────────────────────────────

    @Operation(summary = "예상 경비", description = "떠나기 전에 항목별로 적어 둔 예상 금액과 예산 비교. V67 전이면 ready=false")
    @GetMapping("/api/teams/{teamId}/trip/estimates")
    public ApiResponse<TripDtos.Estimates> estimates(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(trip.estimates(teamId, userId));
    }

    @PostMapping("/api/teams/{teamId}/trip/estimates")
    public ApiResponse<TripDtos.Estimates> addEstimate(@PathVariable long teamId,
                                                       @Valid @RequestBody TripDtos.EstimateRequest req,
                                                       @LoginUser long userId) {
        return ApiResponse.ok(trip.addEstimate(teamId, userId, req));
    }

    @PutMapping("/api/teams/{teamId}/trip/estimates/{id}")
    public ApiResponse<TripDtos.Estimates> updateEstimate(@PathVariable long teamId, @PathVariable long id,
                                                          @Valid @RequestBody TripDtos.EstimateRequest req,
                                                          @LoginUser long userId) {
        return ApiResponse.ok(trip.updateEstimate(teamId, userId, id, req));
    }

    @DeleteMapping("/api/teams/{teamId}/trip/estimates/{id}")
    public ApiResponse<TripDtos.Estimates> deleteEstimate(@PathVariable long teamId, @PathVariable long id,
                                                          @LoginUser long userId) {
        return ApiResponse.ok(trip.deleteEstimate(teamId, userId, id));
    }

    // ── 준비물 ─────────────────────────────────────

    @Operation(summary = "준비물", description = "처음 열면 기본 준비물을 넣어 줘요")
    @GetMapping("/api/teams/{teamId}/trip/packing")
    public ApiResponse<TripDtos.Packing> packing(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(trip.packing(teamId, userId));
    }

    @PostMapping("/api/teams/{teamId}/trip/packing")
    public ApiResponse<TripDtos.Packing> addPacking(@PathVariable long teamId,
                                                   @Valid @RequestBody TripDtos.PackingRequest req,
                                                   @LoginUser long userId) {
        return ApiResponse.ok(trip.addPacking(teamId, userId, req));
    }

    @Operation(summary = "준비물 완료·담당자", description = "보낸 칸만 바꿔요. clearAssignee=true 면 담당자를 비워요")
    @PatchMapping("/api/teams/{teamId}/trip/packing/{id}")
    public ApiResponse<TripDtos.Packing> patchPacking(@PathVariable long teamId, @PathVariable long id,
                                                     @RequestBody TripDtos.PackingPatch req,
                                                     @LoginUser long userId) {
        return ApiResponse.ok(trip.patchPacking(teamId, userId, id, req));
    }

    @DeleteMapping("/api/teams/{teamId}/trip/packing/{id}")
    public ApiResponse<TripDtos.Packing> deletePacking(@PathVariable long teamId, @PathVariable long id,
                                                      @LoginUser long userId) {
        return ApiResponse.ok(trip.deletePacking(teamId, userId, id));
    }
}

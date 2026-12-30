package com.orbit.trip;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import com.orbit.weather.WeatherDtos.DayForecast;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** 여행 템플릿 API 에서 주고받는 데이터 모양 */
public final class TripDtos {

    private TripDtos() {
    }

    /** 예산·금액 최대 (10억 원). 잘못 누른 큰 숫자를 막아요 */
    public static final long MAX_AMOUNT = 1_000_000_000L;

    // ── 여행 정보 ─────────────────────────────────────

    @Schema(description = "여행 정보 (팀 하나 = 여행 하나)")
    public record Info(
            long teamId,
            @Schema(description = "여행지 이름", example = "강릉·속초") String destination,
            @Schema(description = "날씨 지역 코드 (GET /api/weather/regions)", example = "GANGWON_EAST") String regionCode,
            @Schema(description = "날씨 지역 이름", example = "강원 영동") String regionLabel,
            LocalDate startDate,
            LocalDate endDate,
            @Schema(description = "전체 예산 (원)") long budget,
            @Schema(description = "대표 사진 주소. 없으면 null") String coverUrl,
            @Schema(description = "여행 정보를 바꿀 수 있는지 (팀장·관리자)") boolean canEdit,
            @Schema(description = "일정 시간이 지나면 자동 완료 (팀 전체 설정)") boolean autoDone,
            @Schema(description = "자동 완료를 쓸 수 있는지 (V60 마이그레이션)") boolean autoDoneReady,
            @Schema(description = "즐겨찾기와 일정을 따로 쓸 수 있는지 (V71 마이그레이션)") boolean favoriteReady) {

        public Info(long teamId, String destination, String regionCode, String regionLabel, LocalDate startDate,
                    LocalDate endDate, long budget, String coverUrl, boolean canEdit) {
            this(teamId, destination, regionCode, regionLabel, startDate, endDate, budget, coverUrl, canEdit, false, false,
                    false);
        }
    }

    public record InfoRequest(
            @Size(max = 60, message = "여행지는 60자까지예요") String destination,
            String regionCode,
            LocalDate startDate,
            LocalDate endDate,
            @PositiveOrZero(message = "예산은 0원 이상이에요") @Max(value = MAX_AMOUNT, message = "예산은 10억 원까지예요")
            Long budget) {
    }

    /** 날씨 지역만 바꾸기. destination 은 여행지를 아직 안 정했을 때만 채워요 */
    public record RegionRequest(
            @NotBlank(message = "지역을 골라 주세요") String regionCode,
            @Size(max = 60, message = "여행지는 60자까지예요") String destination) {
    }

    public record CoverResponse(String coverUrl) {
    }

    // ── 일정 ───────────────────────────────────────

    @Schema(description = "일정 한 줄")
    public record ScheduleItem(
            long id,
            LocalDate day,
            int position,
            LocalTime startTime,
            Integer durationMinutes,
            String title,
            String placeName,
            Long placeId,
            @Schema(description = "NORMAL, CHECK_IN, CHECK_OUT") String kind,
            String memo,
            boolean done,
            @Schema(description = "시간이 지나서 자동으로 완료됐는지") boolean autoChecked,
            @Schema(description = "직접 입력한 일정 종류 (없으면 null)") String kindLabel) {

        public ScheduleItem(long id, LocalDate day, int position, LocalTime startTime, Integer durationMinutes,
                            String title, String placeName, Long placeId, String kind, String memo, boolean done) {
            this(id, day, position, startTime, durationMinutes, title, placeName, placeId, kind, memo, done, false, null);
        }
    }

    public record AutoDoneRequest(boolean enabled) {
    }

    public record ScheduleRequest(
            @NotNull(message = "날짜를 골라 주세요") LocalDate day,
            LocalTime startTime,
            @Min(value = 0, message = "소요 시간은 0분 이상이에요") @Max(value = 1440, message = "소요 시간은 24시간까지예요")
            Integer durationMinutes,
            @NotBlank(message = "일정 이름을 입력해 주세요") @Size(max = 100, message = "일정 이름은 100자까지예요") String title,
            @Size(max = 120, message = "장소는 120자까지예요") String placeName,
            Long placeId,
            String kind,
            @Size(max = 500, message = "메모는 500자까지예요") String memo,
            @Schema(description = "직접 입력한 일정 종류 (예: 식사, 관광)", example = "식사")
            @Size(max = 20, message = "종류는 20자까지예요") String kindLabel,
            @Schema(description = "장소 찾기 결과. 보내면 placeId 대신 이 장소를 써요. 즐겨찾기에는 넣지 않아요")
            @Valid PlaceDtos.SaveRequest place) {

        public ScheduleRequest(LocalDate day, LocalTime startTime, Integer durationMinutes, String title,
                               String placeName, Long placeId, String kind, String memo) {
            this(day, startTime, durationMinutes, title, placeName, placeId, kind, memo, null, null);
        }

        public ScheduleRequest(LocalDate day, LocalTime startTime, Integer durationMinutes, String title,
                               String placeName, Long placeId, String kind, String memo, String kindLabel) {
            this(day, startTime, durationMinutes, title, placeName, placeId, kind, memo, kindLabel, null);
        }

        /** 장소를 저장한 뒤 그 id 로 바꾼 요청 */
        public ScheduleRequest withPlaceId(Long id) {
            return new ScheduleRequest(day, startTime, durationMinutes, title, placeName, id, kind, memo, kindLabel,
                    null);
        }
    }

    /**
     * 바뀐 칸만 고치기. changed 에 적은 칸만 value 의 값으로 바꾸고 나머지는 지금 저장된 값을 그대로 둬요
     * (그 사이 팀원이 바꾼 날짜·시간을 되돌리지 않게). 칸: day, startTime, durationMinutes, title, place, kind, memo
     */
    public record SchedulePatch(
            @NotNull(message = "바꿀 칸을 알려 주세요") Set<String> changed,
            @NotNull(message = "바꿀 값을 알려 주세요") @Valid ScheduleRequest value) {
    }

    /** 숙소 체크인·체크아웃을 한 번에 (한쪽만 저장되지 않게) */
    public record StayRequest(
            @NotNull(message = "체크인을 알려 주세요") @Valid ScheduleRequest checkIn,
            @NotNull(message = "체크아웃을 알려 주세요") @Valid ScheduleRequest checkOut) {
    }

    public record DoneRequest(boolean done) {
    }

    /** 같은 날짜 안에서 순서 바꾸기: 그 날짜의 일정 id 를 새 순서대로 전부 */
    public record OrderRequest(@NotNull LocalDate day, @NotNull List<Long> ids) {
    }

    // ── 경비 ───────────────────────────────────────

    public record Expense(
            long id,
            LocalDate spentOn,
            @Schema(description = "TRANSPORT, STAY, FOOD, SIGHT, SHOPPING, ETC") String category,
            String title,
            long amount,
            Long paidBy,
            String paidByName,
            String memo) {
    }

    public record ExpenseRequest(
            @NotNull(message = "날짜를 골라 주세요") LocalDate spentOn,
            @NotBlank(message = "항목을 골라 주세요") String category,
            @NotBlank(message = "내용을 입력해 주세요") @Size(max = 100, message = "내용은 100자까지예요") String title,
            @NotNull(message = "금액을 입력해 주세요") @PositiveOrZero(message = "금액은 0원 이상이에요")
            @Max(value = MAX_AMOUNT, message = "금액은 10억 원까지예요") Long amount,
            Long paidBy,
            @Size(max = 300, message = "메모는 300자까지예요") String memo,
            @Schema(description = "고치기 창을 열었을 때의 값. 보내면 그 사이 다른 사람이 고쳤는지 확인해요") ExpenseBefore before) {

        public ExpenseRequest(LocalDate spentOn, String category, String title, Long amount, Long paidBy, String memo) {
            this(spentOn, category, title, amount, paidBy, memo, null);
        }
    }

    public record ExpenseBefore(LocalDate spentOn, String category, String title, Long amount, Long paidBy, String memo) {
    }

    public record Amount(String key, String label, long amount) {
    }

    public record ExpenseSummary(
            long budget,
            long total,
            @Schema(description = "남은 예산 (예산 - 지출, 넘으면 음수)") long remaining,
            List<Amount> byCategory,
            List<Amount> byDay,
            List<Amount> byPayer) {
    }

    public record Expenses(List<Expense> items, ExpenseSummary summary) {
    }

    // ── 예상 경비 (떠나기 전에 항목별로 얼마 쓸지) ───────────

    public record Estimate(
            long id,
            @Schema(description = "TRANSPORT, STAY, FOOD, SIGHT, SHOPPING, ETC") String category,
            String title,
            long amount,
            String memo) {
    }

    public record EstimateRequest(
            @NotBlank(message = "항목을 골라 주세요") String category,
            @NotBlank(message = "내용을 입력해 주세요") @Size(max = 100, message = "내용은 100자까지예요") String title,
            @NotNull(message = "금액을 입력해 주세요") @PositiveOrZero(message = "금액은 0원 이상이에요")
            @Max(value = MAX_AMOUNT, message = "금액은 10억 원까지예요") Long amount,
            @Size(max = 300, message = "메모는 300자까지예요") String memo,
            @Schema(description = "고치기 창을 열었을 때의 값. 보내면 그 사이 다른 사람이 고쳤는지 확인해요") EstimateBefore before) {

        public EstimateRequest(String category, String title, Long amount, String memo) {
            this(category, title, amount, memo, null);
        }
    }

    public record EstimateBefore(String category, String title, Long amount, String memo) {
    }

    public record Estimates(
            @Schema(description = "예상 경비를 쓸 수 있는지 (V67 마이그레이션)") boolean ready,
            List<Estimate> items,
            long budget,
            long total,
            @Schema(description = "예산 - 예상 합계 (넘으면 음수)") long remaining,
            @Schema(description = "실제로 쓴 돈 (비교용)") long spent,
            List<Amount> byCategory) {
    }

    // ── 준비물 ─────────────────────────────────────

    public record PackingItem(
            long id,
            @Schema(description = "DOCS, CLOTHES, TOILETRY, ELECTRONIC, MEDICINE, ETC") String category,
            String name,
            @Schema(description = "챙겼는지. 각자 챙기기(personal)면 '내가' 챙겼는지") boolean done,
            Long assigneeId,
            String assigneeName,
            @Schema(description = "각자 챙기기: 담당자 없이 사람마다 따로 챙겨요 (신분증·옷·칫솔 등)") boolean personal,
            @Schema(description = "각자 챙기기: 챙긴 팀원 id (지금 팀원만)") List<Long> checkedBy) {

        /** 함께 챙기는 준비물 (각자 챙기기 아님) */
        public PackingItem(long id, String category, String name, boolean done, Long assigneeId, String assigneeName) {
            this(id, category, name, done, assigneeId, assigneeName, false, List.of());
        }
    }

    public record PackingRequest(
            @NotBlank(message = "분류를 골라 주세요") String category,
            @NotBlank(message = "준비물 이름을 입력해 주세요") @Size(max = 60, message = "준비물 이름은 60자까지예요") String name,
            Long assigneeId,
            @Schema(description = "각자 챙기기로 만들지 (담당자 없이)") Boolean personal) {

        public PackingRequest(String category, String name, Long assigneeId) {
            this(category, name, assigneeId, null);
        }
    }

    /** done: 함께 챙기기면 그 준비물, 각자 챙기기면 '내' 챙김. personal: 각자 ↔ 함께 바꾸기 (챙김·담당자는 비워요) */
    public record PackingPatch(Boolean done, Long assigneeId, boolean clearAssignee, Boolean personal) {

        public PackingPatch(Boolean done, Long assigneeId, boolean clearAssignee) {
            this(done, assigneeId, clearAssignee, null);
        }
    }

    @Schema(description = "준비물. doneCount 는 보는 사람 기준 (각자 챙기기는 내가 챙긴 것만 세요)")
    public record Packing(List<PackingItem> items, int doneCount, int total,
                          @Schema(description = "각자 챙기기를 쓸 수 있는지 (V60 마이그레이션)") boolean personalReady) {

        public Packing(List<PackingItem> items, int doneCount, int total) {
            this(items, doneCount, total, false);
        }
    }

    // ── 대시보드 ───────────────────────────────────

    public record Dashboard(
            Info info,
            @Schema(description = "BEFORE(떠나기 전), DURING(여행 중), AFTER(다녀옴), UNSET(날짜 미정)") String phase,
            @Schema(description = "BEFORE: 떠나기까지 남은 날, DURING: 며칠째, 그 밖엔 null") Integer days,
            @Schema(description = "여행 기간 (며칠)") Integer tripDays,
            int scheduleCount,
            int scheduleDone,
            int placeCount,
            long spent,
            int packingDone,
            int packingTotal,
            @Schema(description = "오늘(여행 중) 또는 첫날 일정, 최대 5개") List<ScheduleItem> upcoming,
            LocalDate upcomingDay,
            List<Member> members) {
    }

    public record Member(long id, String name, String avatarUrl) {
    }

    // ── 날씨 (기상청, 기존 weather 재사용) ─────────────

    @Schema(description = "여행 날짜 하루의 날씨")
    public record WeatherDay(
            LocalDate date,
            @Schema(description = "FORECAST(예보 있음), NOT_YET(아직 예보가 나올 때가 아님), MISSING(나왔을 예보를 받지 못함), PAST(지난 날)") String status,
            @Schema(description = "기상청 예보. status 가 FORECAST 일 때만") DayForecast forecast) {
    }

    @Schema(description = "여행지 날씨")
    public record TripWeather(
            @Schema(description = "READY, NO_KEY(키 설정 필요), NO_REGION(여행 지역 미정), ERROR(받지 못함)") String state,
            @Schema(description = "안내 문구") String message,
            String regionLabel,
            @Schema(description = "예보를 받는 대표 도시") String city,
            @Schema(description = "여행 날짜별. 날짜를 안 정했으면 빈 목록") List<WeatherDay> tripDays,
            @Schema(description = "오늘부터 3일 (여행 전에 지금 날씨를 보여 줄 때). 가까운 날 예보를 못 받았으면 비어 있어요") List<DayForecast> upcoming,
            @Schema(description = "예보가 있는 마지막 날 (오늘부터 최대 10일 뒤)") LocalDate forecastUntil,
            OffsetDateTime issuedAt) {
    }

    /** 외부 API 키 설정 여부 (키 값은 절대 담지 않아요) */
    public record Config(
            @Schema(description = "기상청 키 (KMA_SERVICE_KEY)") boolean weather,
            @Schema(description = "카카오 로컬 REST 키 (KAKAO_REST_KEY, 없으면 KAKAO_CLIENT_ID)") boolean kakaoLocal,
            @Schema(description = "한국관광공사 TourAPI 키 (TOUR_API_KEY, 없으면 KMA_SERVICE_KEY)") boolean tourApi) {
    }
}

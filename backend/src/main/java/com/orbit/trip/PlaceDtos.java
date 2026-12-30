package com.orbit.trip;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 장소 찾기·즐겨찾기 API 데이터 모양. 모든 값은 카카오·한국관광공사에서 받은 그대로예요 */
public final class PlaceDtos {

    private PlaceDtos() {
    }

    @Schema(description = "장소 한 곳 (카카오 로컬)")
    public record Place(
            @Schema(description = "KAKAO") String source,
            @Schema(description = "카카오 장소 id") String externalId,
            @Schema(description = "FOOD, SIGHT, STAY, TRANSPORT") String kind,
            String name,
            @Schema(description = "카카오 분류 글자 (예: 음식점 > 한식 > 순두부)") String category,
            String phone,
            String address,
            String roadAddress,
            Double lat,
            Double lng,
            @Schema(description = "카카오맵 상세 주소") String placeUrl,
            @Schema(description = "지역 중심에서 거리 (m). 카카오가 준 값") Integer distance,
            @Schema(description = "이미 저장했으면 즐겨찾기 id") Long savedId) {
    }

    @Schema(description = "장소 찾기 결과")
    public record Search(
            @Schema(description = "READY, NO_KEY, KEY_REJECTED, LIMIT, ERROR, NO_AREA") String state,
            String message,
            @Schema(description = "찾은 지역") String area,
            List<Place> places,
            int page,
            boolean end,
            @Schema(description = "카카오가 알려 준 전체 개수 (최대 45개까지 볼 수 있어요)") int total,
            @Schema(description = "이 점에서 20km 안을 찾았어요 (READY 일 때)") Center center) {
        public Search(String state, String message, String area, List<Place> places, int page, boolean end, int total) {
            this(state, message, area, places, page, end, total, null);
        }
    }

    @Schema(description = "장소 찾기의 기준점 (여기서 20km 안을 찾아요)")
    public record Center(
            @Schema(description = "기준점 이름 (예: 강릉시청)") String name,
            @Schema(description = "주소") String address,
            double lat,
            double lng,
            @Schema(description = "HALL(시·군청), AREA(지역 대표 위치), PLACE(장소), SAVED(저장한 장소), PICKED(직접 고른 곳)")
            String type) {
    }

    @Schema(description = "기준점 후보")
    public record Centers(
            @Schema(description = "READY, NO_KEY, KEY_REJECTED, LIMIT, ERROR, NO_AREA") String state,
            String message,
            String area,
            @Schema(description = "앞이 기본 기준점") List<Center> centers) {
    }

    @Schema(description = "고를 수 있는 세부 분류 (카카오 카테고리 코드)")
    public record Category(String code, String label) {
    }

    @Schema(description = "정보 한 칸 (관광공사가 준 칸만)")
    public record Fact(String label, String value) {
    }

    @Schema(description = "한국관광공사 보강 정보")
    public record Detail(
            @Schema(description = "READY, NO_KEY, NOT_FOUND, KEY_REJECTED, LIMIT, ERROR") String state,
            String message,
            String title,
            @Schema(description = "대표 사진 (관광공사)") String image,
            @Schema(description = "소개 (관광공사)") String overview,
            List<Fact> facts) {
    }

    @Schema(description = "저장한 장소 (즐겨찾기, 또는 일정에 쓴 장소)")
    public record Saved(
            long id,
            String source,
            String externalId,
            String kind,
            String name,
            String category,
            String phone,
            String address,
            String roadAddress,
            Double lat,
            Double lng,
            String placeUrl,
            String imageUrl,
            String savedByName,
            @Schema(description = "이 장소를 쓴 일정 수") int scheduleCount,
            @Schema(description = "즐겨찾기인지. false 면 일정에만 쓰는 장소") boolean favorite) {

        /** 즐겨찾기한 장소 */
        public Saved(long id, String source, String externalId, String kind, String name, String category, String phone,
                     String address, String roadAddress, Double lat, Double lng, String placeUrl, String imageUrl,
                     String savedByName, int scheduleCount) {
            this(id, source, externalId, kind, name, category, phone, address, roadAddress, lat, lng, placeUrl,
                    imageUrl, savedByName, scheduleCount, true);
        }
    }

    @Schema(description = "장소 저장 (장소 찾기 결과를 그대로 보내요)")
    public record SaveRequest(
            @NotBlank String source,
            @NotBlank @Size(max = 60) String externalId,
            @NotBlank String kind,
            @NotBlank @Size(max = 120) String name,
            @Size(max = 120) String category,
            @Size(max = 40) String phone,
            @Size(max = 200) String address,
            @Size(max = 200) String roadAddress,
            @NotNull @DecimalMin("32.5") @DecimalMax("39.0") Double lat,
            @NotNull @DecimalMin("124.0") @DecimalMax("132.5") Double lng,
            @Size(max = 300) String placeUrl,
            @Size(max = 500) String imageUrl) {
    }
}

package com.orbit.weather;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class KmaGridTest {

    @Test
    void 기상청_격자표와_같아요() {
        // 기상청 격자 위경도 목록의 값 (같은 도시라도 기준 지점에 따라 한 칸 다를 수 있어서 시청 위치로 확인한 두 곳만)
        assertThat(KmaGrid.of(37.5665, 126.9780)).isEqualTo(new KmaGrid.Point(60, 127)); // 서울
        assertThat(KmaGrid.of(35.1796, 129.0756)).isEqualTo(new KmaGrid.Point(98, 76));  // 부산
        // 기상청 예시: 위도 37.579871, 경도 126.98935 (종로구) → 60, 127
        assertThat(KmaGrid.of(37.579871, 126.98935)).isEqualTo(new KmaGrid.Point(60, 127));
    }

    @Test
    void 모든_지역이_한반도_격자_안이에요() {
        for (WeatherRegion r : WeatherRegion.values()) {
            assertThat(r.grid().nx()).as(r.name()).isBetween(1, 149);
            assertThat(r.grid().ny()).as(r.name()).isBetween(1, 253);
            assertThat(r.landRegId()).as(r.name()).hasSize(8);
            assertThat(r.taRegId()).as(r.name()).hasSize(8);
        }
    }

    @Test
    void 지역_코드는_대소문자_상관없이_찾아요() {
        assertThat(WeatherRegion.find("busan")).contains(WeatherRegion.BUSAN);
        assertThat(WeatherRegion.find(" JEJU ")).contains(WeatherRegion.JEJU);
        assertThat(WeatherRegion.find("MARS")).isEmpty();
        assertThat(WeatherRegion.find(null)).isEmpty();
    }
}

package com.orbit.weather;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.orbit.weather.WeatherDtos.DayForecast;
import com.orbit.weather.WeatherDtos.HourForecast;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ForecastBuilderTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);

    private static JsonNode item(String category, LocalDate date, int hour, String value) {
        ObjectNode n = JSON.createObjectNode();
        n.put("category", category);
        n.put("fcstDate", date.toString().replace("-", ""));
        n.put("fcstTime", String.format("%02d00", hour));
        n.put("fcstValue", value);
        return n;
    }

    /** 하루 24시간: 오전은 맑음, 오후는 흐리고 15~17시 비 */
    private static List<JsonNode> rainyAfternoon(LocalDate date) {
        List<JsonNode> items = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            items.add(item("TMP", date, h, String.valueOf(h < 12 ? -2 + h * 0.5 : 6 - (h - 12) * 0.3)));
            items.add(item("SKY", date, h, h < 12 ? "1" : "4"));
            items.add(item("PTY", date, h, h >= 15 && h <= 17 ? "1" : "0"));
            items.add(item("POP", date, h, h < 12 ? "0" : h >= 15 && h <= 17 ? "70" : "30"));
            items.add(item("PCP", date, h, "강수없음"));
        }
        items.add(item("TMN", date, 6, "-2.0"));
        items.add(item("TMX", date, 15, "6.4"));
        return items;
    }

    @Test
    void 단기예보를_오전_오후로_모아요() {
        Map<LocalDate, DayForecast> days = ForecastBuilder.fromShort(rainyAfternoon(D1));
        DayForecast d = days.get(D1);
        assertThat(d.minTemp()).isEqualTo(-2);
        assertThat(d.maxTemp()).isEqualTo(6);
        assertThat(d.am().sky()).isEqualTo(Sky.CLEAR);
        assertThat(d.am().text()).isEqualTo("맑음");
        assertThat(d.am().pop()).isZero();
        assertThat(d.pm().sky()).isEqualTo(Sky.RAIN);
        assertThat(d.pm().text()).isEqualTo("흐리고 비");
        assertThat(d.pm().pop()).isEqualTo(70);
        // 하루 대표는 궂은 쪽
        assertThat(d.sky()).isEqualTo(Sky.RAIN);
        assertThat(d.text()).isEqualTo("흐리고 비");
        assertThat(d.pop()).isEqualTo(70);
        assertThat(d.source()).isEqualTo(ForecastBuilder.SHORT);
    }

    @Test
    void 시간대별_예보는_시각마다_한_줄이에요() {
        List<JsonNode> items = new ArrayList<>(rainyAfternoon(D1.plusDays(1)));
        items.addAll(rainyAfternoon(D1));
        items.add(item("REH", D1, 15, "80"));
        items.add(item("WSD", D1, 15, "2.3"));
        items.add(item("PCP", D1, 15, "1mm 미만"));
        items.add(item("SNO", D1, 15, "적설없음"));
        items.add(item("PCP", D1, 16, "2.5"));
        items.add(item("PCP", D1, 17, "0"));

        List<HourForecast> hours = ForecastBuilder.hours(items);
        assertThat(hours).hasSize(48);
        assertThat(hours.get(0)).isEqualTo(
                new HourForecast(D1, 0, Sky.CLEAR, "맑음", -2, 0, null, null, null, null)); // 강수없음 → null
        assertThat(hours.get(15)).isEqualTo(
                new HourForecast(D1, 15, Sky.RAIN, "흐리고 비", 5, 70, "1mm 미만", null, 80, 2.3));
        assertThat(hours.get(16).rain()).isEqualTo("2.5mm");
        assertThat(hours.get(17).rain()).isNull();
        assertThat(hours.get(24).date()).isEqualTo(D1.plusDays(1));
    }

    @Test
    void 기온도_하늘도_없는_시각은_시간대별에서_빼요() {
        assertThat(ForecastBuilder.hours(List.of(item("PCP", D1, 3, "1.0mm"), item("TMN", D1, 6, "-2.0")))).isEmpty();
    }

    @Test
    void 최저_최고가_없으면_시간별_기온에서() {
        // 저녁 발표라 오늘은 20시부터만 있어요 (TMN·TMX 없음, 오전 없음)
        List<JsonNode> items = new ArrayList<>();
        for (int h = 20; h < 24; h++) {
            items.add(item("TMP", D1, h, String.valueOf(5 - h * 0.1)));
            items.add(item("SKY", D1, h, "3"));
            items.add(item("PTY", D1, h, "0"));
            items.add(item("POP", D1, h, "20"));
        }
        DayForecast d = ForecastBuilder.fromShort(items).get(D1);
        assertThat(d.am()).isNull();
        assertThat(d.pm().text()).isEqualTo("구름많음");
        assertThat(d.minTemp()).isEqualTo(3);  // 5 - 2.3 = 2.7
        assertThat(d.maxTemp()).isEqualTo(3);  // 5 - 2.0 = 3.0
    }

    @Test
    void 중기예보_4일부터_7일은_오전_오후_8일부터는_하루() {
        ObjectNode land = JSON.createObjectNode();
        land.put("regId", "11B00000");
        land.put("wf4Am", "맑음");
        land.put("wf4Pm", "구름많고 비");
        land.put("rnSt4Am", 10);
        land.put("rnSt4Pm", 60);
        land.put("wf8", "흐리고 눈");
        land.put("rnSt8", 70);
        ObjectNode ta = JSON.createObjectNode();
        ta.put("taMin4", -5);
        ta.put("taMax4", 3);
        ta.put("taMin8", -9);
        ta.put("taMax8", -1);

        Map<LocalDate, DayForecast> days = ForecastBuilder.fromMid(land, ta, D1);
        DayForecast d4 = days.get(D1.plusDays(4));
        assertThat(d4.minTemp()).isEqualTo(-5);
        assertThat(d4.maxTemp()).isEqualTo(3);
        assertThat(d4.am().sky()).isEqualTo(Sky.CLEAR);
        assertThat(d4.pm().sky()).isEqualTo(Sky.RAIN);
        assertThat(d4.sky()).isEqualTo(Sky.RAIN);
        assertThat(d4.pop()).isEqualTo(60);
        assertThat(d4.source()).isEqualTo(ForecastBuilder.MID);

        DayForecast d8 = days.get(D1.plusDays(8));
        assertThat(d8.am()).isNull();
        assertThat(d8.pm()).isNull();
        assertThat(d8.sky()).isEqualTo(Sky.SNOW);
        assertThat(d8.text()).isEqualTo("흐리고 눈");
        assertThat(d8.pop()).isEqualTo(70);
        assertThat(days).doesNotContainKey(D1.plusDays(5));
    }

    @Test
    void 중기예보_글을_하늘로_바꿔요() {
        assertThat(Sky.fromText("구름많고 비/눈")).isEqualTo(Sky.RAIN_SNOW);
        assertThat(Sky.fromText("흐리고 소나기")).isEqualTo(Sky.SHOWER);
        assertThat(Sky.fromText("흐림")).isEqualTo(Sky.CLOUDY);
        assertThat(Sky.fromText("구름많음")).isEqualTo(Sky.PARTLY_CLOUDY);
        assertThat(Sky.fromText("맑음")).isEqualTo(Sky.CLEAR);
        assertThat(Sky.fromText("흐리고 눈")).isEqualTo(Sky.SNOW);
    }

    @Test
    void 합치기는_오늘과_온전한_날은_단기_나머지는_중기() {
        LocalDate d3 = D1.plusDays(3);
        Map<LocalDate, DayForecast> shortDays = new java.util.TreeMap<>(ForecastBuilder.fromShort(rainyAfternoon(D1)));
        shortDays.putAll(ForecastBuilder.fromShort(rainyAfternoon(D1.plusDays(1))));
        // 3일 뒤는 단기예보가 오전만 있어요 → 중기예보가 있으면 중기예보
        List<JsonNode> partial = new ArrayList<>();
        for (int h = 0; h < 6; h++) {
            partial.add(item("SKY", d3, h, "1"));
            partial.add(item("TMP", d3, h, "0"));
        }
        shortDays.putAll(ForecastBuilder.fromShort(partial));

        ObjectNode land = JSON.createObjectNode();
        land.put("wf3Am", "흐림");
        land.put("wf3Pm", "흐림");
        land.put("wf4Am", "맑음");
        land.put("wf4Pm", "맑음");
        Map<LocalDate, DayForecast> midDays = ForecastBuilder.fromMid(land, null, D1);

        List<DayForecast> merged = ForecastBuilder.merge(shortDays, midDays, D1);
        assertThat(merged).extracting(DayForecast::date)
                .containsExactly(D1, D1.plusDays(1), d3, D1.plusDays(4)); // 2일 뒤는 자료가 없어서 빠져요
        assertThat(merged.get(0).source()).isEqualTo(ForecastBuilder.SHORT);
        assertThat(merged.get(2).source()).isEqualTo(ForecastBuilder.MID);
        assertThat(merged.get(2).text()).isEqualTo("흐림");
        assertThat(merged.get(3).source()).isEqualTo(ForecastBuilder.MID);
    }

    @Test
    void 지난_날짜와_11일_넘는_날은_빼요() {
        Map<LocalDate, DayForecast> shortDays = ForecastBuilder.fromShort(rainyAfternoon(D1.minusDays(1)));
        ObjectNode land = JSON.createObjectNode();
        land.put("wf10", "맑음");
        land.put("wf11", "맑음");
        Map<LocalDate, DayForecast> midDays = ForecastBuilder.fromMid(land, null, D1);
        List<DayForecast> merged = ForecastBuilder.merge(shortDays, midDays, D1);
        assertThat(merged).extracting(DayForecast::date).containsExactly(D1.plusDays(10));
    }
}

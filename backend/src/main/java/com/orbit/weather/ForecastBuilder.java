package com.orbit.weather;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.orbit.weather.WeatherDtos.DayForecast;
import com.orbit.weather.WeatherDtos.HalfDay;
import com.orbit.weather.WeatherDtos.HourForecast;

import tools.jackson.databind.JsonNode;

/**
 * 기상청 응답 → 하루 단위 예보.
 * <ul>
 *   <li>단기예보: 1시간 간격 값을 오전(0~12시)·오후(12~24시)로 모아요. 하늘은 가장 많이 나온 값,
 *       비·눈은 한 번이라도 있으면 그 종류, 강수확률은 가장 높은 값. 최저·최고는 TMN·TMX (없으면 시간별 기온에서)</li>
 *   <li>시간대별: 단기예보의 시각마다 한 줄 (기온이나 하늘이 있는 시각만)</li>
 *   <li>중기예보: 4~7일 뒤는 오전·오후, 8~10일 뒤는 하루 한 값</li>
 *   <li>합치기: 오늘과 오전·오후가 다 있는 날은 단기예보, 나머지는 중기예보</li>
 * </ul>
 */
final class ForecastBuilder {

    static final String SHORT = "SHORT";
    static final String MID = "MID";
    /** 오늘 포함 11일 (오늘 ~ 10일 뒤) */
    static final int MAX_DAYS = 11;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private ForecastBuilder() {
    }

    /** 한 시간 칸에 모인 값 */
    private static final class Hour {
        Integer sky;
        Integer pty;
        Integer pop;
        Double tmp;
        Integer reh;
        Double wsd;
        String pcp;
        String sno;
    }

    private static final class Day {
        final Map<Integer, Hour> hours = new TreeMap<>();
        Double tmn;
        Double tmx;

        Hour hour(int h) {
            return hours.computeIfAbsent(h, k -> new Hour());
        }
    }

    // ── 단기예보 ──

    /** 시각마다 모으기 (날짜·시각 순서) */
    private static Map<LocalDate, Day> collect(List<JsonNode> items) {
        Map<LocalDate, Day> days = new TreeMap<>();
        for (JsonNode item : items) {
            String category = item.path("category").asString("");
            String date = item.path("fcstDate").asString("");
            String time = item.path("fcstTime").asString("");
            String value = item.path("fcstValue").asString("");
            if (date.length() != 8 || time.length() != 4) {
                continue;
            }
            LocalDate on;
            int hour;
            try {
                on = LocalDate.parse(date, DATE);
                hour = Integer.parseInt(time.substring(0, 2));
            } catch (DateTimeException | NumberFormatException e) {
                continue; // 날짜·시각이 이상한 줄은 건너뛰어요
            }
            if (hour < 0 || hour > 23) {
                continue;
            }
            Day day = days.computeIfAbsent(on, k -> new Day());
            // 강수량·적설은 "1mm 미만", "30.0~50.0mm" 같은 글이라 숫자로 바꾸지 않고 그대로 둬요
            if (category.equals("PCP")) {
                day.hour(hour).pcp = amount(value, "mm");
                continue;
            }
            if (category.equals("SNO")) {
                day.hour(hour).sno = amount(value, "cm");
                continue;
            }
            Double number = number(value);
            if (number == null) {
                continue;
            }
            switch (category) {
                case "SKY" -> day.hour(hour).sky = number.intValue();
                case "PTY" -> day.hour(hour).pty = number.intValue();
                case "POP" -> day.hour(hour).pop = number.intValue();
                case "TMP" -> day.hour(hour).tmp = number;
                case "REH" -> day.hour(hour).reh = number.intValue();
                case "WSD" -> day.hour(hour).wsd = number;
                case "TMN" -> day.tmn = number;
                case "TMX" -> day.tmx = number;
                default -> {
                    // 풍향·파고 등은 안 써요
                }
            }
        }
        return days;
    }

    /** 시간대별 예보. 기온도 하늘도 없는 시각은 빼요 */
    static List<HourForecast> hours(List<JsonNode> items) {
        List<HourForecast> out = new ArrayList<>();
        collect(items).forEach((date, day) -> day.hours.forEach((hour, h) -> {
            if (h.tmp == null && h.sky == null) {
                return;
            }
            Sky precip = h.pty == null ? null : Sky.fromPtyCode(h.pty);
            Sky cloud = h.sky == null ? null : Sky.fromSkyCode(h.sky);
            String text = cloud != null ? Sky.text(cloud, precip) : precip != null ? precip.label() : null;
            out.add(new HourForecast(date, hour, precip != null ? precip : cloud, text, round(h.tmp), h.pop,
                    h.pcp, h.sno, h.reh, h.wsd));
        }));
        return out;
    }

    /** 강수량·적설 글. 없으면(강수없음·적설없음·0·-) null, 숫자만 오면 단위를 붙여요 */
    private static String amount(String value, String unit) {
        String v = value.strip();
        if (v.isEmpty() || v.equals("-") || v.endsWith("없음")) {
            return null;
        }
        Double n = number(v);
        if (n == null) {
            return v;
        }
        return n <= 0 ? null : v + unit;
    }

    static Map<LocalDate, DayForecast> fromShort(List<JsonNode> items) {
        Map<LocalDate, DayForecast> out = new TreeMap<>();
        collect(items).forEach((date, day) -> {
            HalfDay am = half(day, 0, 12);
            HalfDay pm = half(day, 12, 24);
            if (am == null && pm == null) {
                return;
            }
            Double min = day.tmn;
            Double max = day.tmx;
            if (min == null || max == null) {
                List<Double> temps = day.hours.values().stream().map(h -> h.tmp).filter(t -> t != null).toList();
                if (!temps.isEmpty()) {
                    if (min == null) {
                        min = temps.stream().min(Double::compare).orElseThrow();
                    }
                    if (max == null) {
                        max = temps.stream().max(Double::compare).orElseThrow();
                    }
                }
            }
            out.put(date, day(date, round(min), round(max), am, pm, SHORT));
        });
        return out;
    }

    private static HalfDay half(Day day, int from, int to) {
        Map<Sky, Integer> clouds = new EnumMap<>(Sky.class);
        Map<Sky, Integer> precips = new EnumMap<>(Sky.class);
        Integer pop = null;
        for (Map.Entry<Integer, Hour> e : day.hours.entrySet()) {
            if (e.getKey() < from || e.getKey() >= to) {
                continue;
            }
            Hour h = e.getValue();
            if (h.sky != null) {
                clouds.merge(Sky.fromSkyCode(h.sky), 1, Integer::sum);
            }
            if (h.pty != null) {
                Sky p = Sky.fromPtyCode(h.pty);
                if (p != null) {
                    precips.merge(p, 1, Integer::sum);
                }
            }
            if (h.pop != null) {
                pop = pop == null ? h.pop : Math.max(pop, h.pop);
            }
        }
        if (clouds.isEmpty()) {
            return null;
        }
        Sky cloud = mostFrequent(clouds);
        Sky precip = precips.isEmpty() ? null : mostFrequent(precips);
        return new HalfDay(precip != null ? precip : cloud, Sky.text(cloud, precip), pop);
    }

    /** 가장 많이 나온 값. 같으면 궂은 쪽 */
    private static Sky mostFrequent(Map<Sky, Integer> counts) {
        return counts.entrySet().stream()
                .max(Comparator.<Map.Entry<Sky, Integer>>comparingInt(Map.Entry::getValue)
                        .thenComparing(Map.Entry::getKey))
                .orElseThrow().getKey();
    }

    // ── 중기예보 ──

    /**
     * @param land  중기 육상예보 한 줄 (없으면 null)
     * @param ta    중기 기온예보 한 줄 (없으면 null)
     * @param tmFcDate 발표 날짜. n일 뒤 = 이 날짜 + n
     */
    static Map<LocalDate, DayForecast> fromMid(JsonNode land, JsonNode ta, LocalDate tmFcDate) {
        Map<LocalDate, DayForecast> out = new TreeMap<>();
        for (int n = 3; n <= 11; n++) {
            HalfDay am = null;
            HalfDay pm = null;
            HalfDay whole = null;
            if (land != null) {
                String wfAm = text(land, "wf" + n + "Am");
                String wfPm = text(land, "wf" + n + "Pm");
                String wf = text(land, "wf" + n);
                if (wfAm != null || wfPm != null) {
                    am = wfAm == null ? null : new HalfDay(Sky.fromText(wfAm), wfAm, integer(land, "rnSt" + n + "Am"));
                    pm = wfPm == null ? null : new HalfDay(Sky.fromText(wfPm), wfPm, integer(land, "rnSt" + n + "Pm"));
                } else if (wf != null) {
                    whole = new HalfDay(Sky.fromText(wf), wf, integer(land, "rnSt" + n));
                }
            }
            Integer min = ta == null ? null : integer(ta, "taMin" + n);
            Integer max = ta == null ? null : integer(ta, "taMax" + n);
            if (am == null && pm == null && whole == null && min == null && max == null) {
                continue;
            }
            LocalDate date = tmFcDate.plusDays(n);
            if (whole != null) {
                out.put(date, new DayForecast(date, min, max, whole.sky(), whole.text(), whole.pop(), null, null, MID));
            } else {
                out.put(date, day(date, min, max, am, pm, MID));
            }
        }
        return out;
    }

    // ── 합치기 ──

    /** 오늘부터 차례로. 단기예보는 오늘이거나 오전·오후가 다 있으면 쓰고, 아니면 중기예보 */
    static List<DayForecast> merge(Map<LocalDate, DayForecast> shortDays, Map<LocalDate, DayForecast> midDays, LocalDate today) {
        List<DayForecast> out = new ArrayList<>();
        for (int i = 0; i < MAX_DAYS; i++) {
            LocalDate date = today.plusDays(i);
            DayForecast s = shortDays.get(date);
            DayForecast m = midDays.get(date);
            boolean shortFull = s != null && s.am() != null && s.pm() != null;
            DayForecast pick = s != null && (i == 0 || shortFull || m == null) ? s : m;
            if (pick != null) {
                out.add(pick);
            }
        }
        return out;
    }

    // ── 도움 ──

    /** 오전·오후 → 하루 대표: 궂은 쪽 (같으면 강수확률 높은 쪽) */
    private static DayForecast day(LocalDate date, Integer min, Integer max, HalfDay am, HalfDay pm, String source) {
        HalfDay main = am == null ? pm : pm == null ? am : worse(am, pm);
        Integer pop = am == null || am.pop() == null ? (pm == null ? null : pm.pop())
                : pm == null || pm.pop() == null ? am.pop() : Integer.valueOf(Math.max(am.pop(), pm.pop()));
        return new DayForecast(date, min, max, main == null ? null : main.sky(), main == null ? null : main.text(),
                pop, am, pm, source);
    }

    private static HalfDay worse(HalfDay a, HalfDay b) {
        int sa = a.sky() == null ? -1 : a.sky().ordinal();
        int sb = b.sky() == null ? -1 : b.sky().ordinal();
        if (sa != sb) {
            return sa > sb ? a : b;
        }
        int pa = a.pop() == null ? -1 : a.pop();
        int pb = b.pop() == null ? -1 : b.pop();
        return pb > pa ? b : a;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asString("").strip();
        return s.isEmpty() ? null : s;
    }

    private static Integer integer(JsonNode node, String field) {
        String s = text(node, field);
        Double d = s == null ? null : number(s);
        return round(d);
    }

    private static Double number(String value) {
        try {
            return Double.parseDouble(value.strip());
        } catch (NumberFormatException e) {
            return null; // "강수없음" 같은 글
        }
    }

    private static Integer round(Double value) {
        return value == null ? null : (int) Math.round(value);
    }
}

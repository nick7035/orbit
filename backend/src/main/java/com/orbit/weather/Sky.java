package com.orbit.weather;

/**
 * 하늘·강수 상태. 뒤로 갈수록 "궂은" 날씨예요 (반나절 둘 중 하루 대표를 고를 때 써요).
 */
public enum Sky {
    CLEAR("맑음"),
    PARTLY_CLOUDY("구름많음"),
    CLOUDY("흐림"),
    SHOWER("소나기"),
    RAIN("비"),
    RAIN_SNOW("비/눈"),
    SNOW("눈");

    private final String label;

    Sky(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean precipitation() {
        return ordinal() >= SHOWER.ordinal();
    }

    /** 단기예보 SKY 코드 (1 맑음, 3 구름많음, 4 흐림) */
    static Sky fromSkyCode(int code) {
        return switch (code) {
            case 3 -> PARTLY_CLOUDY;
            case 4 -> CLOUDY;
            default -> CLEAR;
        };
    }

    /** 단기예보 PTY 코드 (0 없음, 1 비, 2 비/눈, 3 눈, 4 소나기). 없으면 null */
    static Sky fromPtyCode(int code) {
        return switch (code) {
            case 1 -> RAIN;
            case 2 -> RAIN_SNOW;
            case 3 -> SNOW;
            case 4 -> SHOWER;
            default -> null;
        };
    }

    /** 중기예보 글 ("맑음", "구름많고 비", "흐리고 비/눈", "흐리고 소나기" …) */
    static Sky fromText(String text) {
        if (text == null) {
            return null;
        }
        String t = text.replace(" ", "");
        if (t.contains("소나기")) {
            return SHOWER;
        }
        if (t.contains("비/눈") || t.contains("눈/비")) {
            return RAIN_SNOW;
        }
        if (t.contains("비")) {
            return RAIN;
        }
        if (t.contains("눈")) {
            return SNOW;
        }
        if (t.contains("흐")) {
            return CLOUDY;
        }
        if (t.contains("구름")) {
            return PARTLY_CLOUDY;
        }
        if (t.contains("맑")) {
            return CLEAR;
        }
        return null;
    }

    /** 단기예보에서 중기예보와 같은 모양의 글 만들기: 구름많고 비, 흐리고 눈, 맑음 … */
    static String text(Sky cloud, Sky precip) {
        if (precip == null) {
            return cloud.label;
        }
        return switch (cloud) {
            case CLOUDY -> "흐리고 " + precip.label;
            case PARTLY_CLOUDY -> "구름많고 " + precip.label;
            default -> precip.label;
        };
    }
}

package com.orbit.community;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 발사로 생기는 마일스톤의 기간: 설계도의 "걸린 시간"(자유 글, 40자)을 날 수로 읽어요.
 * 글에서 가장 먼저 나오는 "숫자 + 단위" 또는 고유어 하나만 봐요. 없고 "주말"만 있으면 2, 못 읽으면 7. 결과는 1~30.
 * 설계: docs/커뮤니티-따라만들기-설계.md 2-3 · 6-7
 */
final class FollowPeriod {

    static final int DEFAULT_DAYS = 7;
    static final int MAX_DAYS = 30;

    /** 숫자(정수 6자리까지 + 소수) + 단위. 숫자가 더 길면 못 읽은 것으로 봐요 */
    private static final Pattern NUMBER = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(시간|분|주일|주|개월|달|일)");
    private static final Pattern WORD = Pattern.compile(
            "일주일|하루|이틀|사흘|나흘|닷새|엿새|이레|열흘|보름|한\\s*달");

    private FollowPeriod() {
    }

    /** 기간: 시작 = 오늘, 끝 = 시작 + (날 수 - 1) */
    record Period(LocalDate from, LocalDate to, int days) {
    }

    static Period of(String note, LocalDate today) {
        int days = days(note);
        return new Period(today, today.plusDays(days - 1L), days);
    }

    static int days(String note) {
        if (note == null || note.isBlank()) {
            return DEFAULT_DAYS;
        }
        Matcher n = NUMBER.matcher(note);
        Matcher w = WORD.matcher(note);
        boolean hasNumber = n.find();
        boolean hasWord = w.find();
        Integer days = null;
        if (hasNumber && (!hasWord || n.start() < w.start())) {
            days = fromNumber(n.group(1), n.group(2));
        } else if (hasWord) {
            days = fromWord(w.group());
        } else if (note.contains("주말")) {
            days = 2;
        }
        if (days == null) {
            return DEFAULT_DAYS;
        }
        return Math.max(1, Math.min(MAX_DAYS, days));
    }

    /** 못 읽으면 null */
    private static Integer fromNumber(String number, String unit) {
        String whole = number.contains(".") ? number.substring(0, number.indexOf('.')) : number;
        if (whole.length() > 6) {
            return null;
        }
        BigDecimal value = new BigDecimal(number);
        BigDecimal perUnit = switch (unit) {
            case "시간", "분" -> BigDecimal.ZERO;
            case "일" -> BigDecimal.ONE;
            case "주", "주일" -> BigDecimal.valueOf(7);
            default -> BigDecimal.valueOf(30); // 개월 · 달
        };
        if (perUnit.signum() == 0) {
            return 1;
        }
        return value.multiply(perUnit).setScale(0, RoundingMode.CEILING).min(BigDecimal.valueOf(MAX_DAYS)).intValue();
    }

    private static int fromWord(String word) {
        return switch (word.replaceAll("\\s", "")) {
            case "하루" -> 1;
            case "이틀" -> 2;
            case "사흘" -> 3;
            case "나흘" -> 4;
            case "닷새" -> 5;
            case "엿새" -> 6;
            case "열흘" -> 10;
            case "보름" -> 15;
            case "한달" -> 30;
            default -> 7; // 일주일 · 이레
        };
    }
}

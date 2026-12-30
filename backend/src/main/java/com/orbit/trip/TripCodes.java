package com.orbit.trip;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 여행 템플릿에서 쓰는 코드와 화면 이름. frontend/src/pages/trip/tripCodes.js 와 맞춰 주세요 */
public final class TripCodes {

    private TripCodes() {
    }

    /** 경비 항목 */
    public static final Map<String, String> EXPENSE = ordered(
            "TRANSPORT", "교통", "STAY", "숙소", "FOOD", "식비", "SIGHT", "관광·입장료", "SHOPPING", "쇼핑", "ETC", "기타");

    /** 준비물 분류 */
    public static final Map<String, String> PACKING = ordered(
            "DOCS", "서류·예약", "CLOTHES", "옷", "TOILETRY", "세면·위생", "ELECTRONIC", "전자기기", "MEDICINE", "상비약",
            "ETC", "기타");

    /** 일정 종류: 보통, 숙소 체크인, 숙소 체크아웃 */
    public static final List<String> SCHEDULE_KINDS = List.of("NORMAL", "CHECK_IN", "CHECK_OUT");

    /** 처음 여행 팀을 열 때 넣어 주는 기본 준비물 (분류, 이름) */
    public static final List<String[]> DEFAULT_PACKING = List.of(
            new String[] {"DOCS", "신분증"},
            new String[] {"DOCS", "숙소·교통 예약 확인"},
            new String[] {"CLOTHES", "갈아입을 옷"},
            new String[] {"CLOTHES", "잠옷"},
            new String[] {"CLOTHES", "겉옷"},
            new String[] {"TOILETRY", "칫솔·치약"},
            new String[] {"TOILETRY", "세면도구"},
            new String[] {"TOILETRY", "선크림"},
            new String[] {"ELECTRONIC", "휴대폰 충전기"},
            new String[] {"ELECTRONIC", "보조 배터리"},
            new String[] {"MEDICINE", "상비약 (소화제·진통제)"},
            new String[] {"MEDICINE", "개인 복용 약"},
            new String[] {"ETC", "우산"},
            new String[] {"ETC", "물티슈"});

    static String requireExpense(String code) {
        return require(EXPENSE, code, "경비 항목");
    }

    static String requirePacking(String code) {
        return require(PACKING, code, "준비물 분류");
    }

    static String requireKind(String code) {
        if (code == null || code.isBlank()) {
            return "NORMAL";
        }
        if (!SCHEDULE_KINDS.contains(code)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "모르는 일정 종류예요: " + code);
        }
        return code;
    }

    private static String require(Map<String, String> codes, String code, String what) {
        if (code == null || !codes.containsKey(code)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "모르는 " + what + "이에요: " + code);
        }
        return code;
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return java.util.Collections.unmodifiableMap(map);
    }
}

package com.orbit.team;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 팀 사이드바 메뉴 키와 규칙. "팀 현황"·"팀 설정" 은 항상 보여서 여기에 없어요.
 * 키는 화면 주소(/teams/{id}/{key})와 같아요. frontend/src/teamMenus.js 와 맞춰 주세요.
 */
public final class TeamMenus {

    /** 전체 메뉴 키 (기본 순서) */
    public static final List<String> ALL = List.of(
            "board", "chat", "cloud", "calendar", "code", "meeting", "reports", "contribution");

    /** 끄거나 숨길 수 없는 고정 메뉴. 팀 대화에 올린 파일은 팀 클라우드에서 열려서 함께 고정해요 */
    public static final List<String> FIXED = List.of("board", "chat", "cloud");

    /** 여행 템플릿 코드 (templates.code) */
    public static final String TRAVEL_TEMPLATE = "TRAVEL";

    /**
     * 여행 팀 메뉴 키 (기본 순서). 여행 팀에서만 쓰고, 다른 팀에서는 모르는 키예요.
     * 팀 대화·캘린더는 기존 화면을 그대로 켤 수 있어요. 팀 클라우드 대신 여행 사진첩(photos)을 써요
     * (팀 대화 첨부 파일은 메뉴에 없어도 /teams/{id}/cloud 주소로 그대로 열려요).
     */
    public static final List<String> TRAVEL = List.of(
            "itinerary", "places", "map", "expenses", "packing", "favorites", "photos", "chat", "calendar");

    /**
     * 개인 공간의 메뉴 종류 이름. 템플릿 자리에 넣어 써요 (개인 공간은 템플릿이 DEV 라도 이 메뉴를 써요).
     * 템플릿 코드와 겹치지 않게 templates 표에는 없는 이름이에요
     */
    public static final String PERSONAL_KIND = "PERSONAL";

    /**
     * 개인 공간 메뉴 키 (기본 순서). 문서(docs)는 개인 공간에만 있어요. {@link #ALL} 에 넣으면 모든 팀에 켜져요. 혼자 쓰는 공간이라 팀 대화 · 회의실 · 주간 리포트 · 기여도가 없어요.
     * 예전에 켜 둔 이 키들은 {@link #normalize} 가 모르는 키로 버려서, 저장된 값을 안 고쳐도 빠져요
     */
    public static final List<String> PERSONAL = List.of("board", "docs", "cloud", "calendar", "code");

    /** 메뉴 종류: 개인 공간이면 {@link #PERSONAL_KIND}, 아니면 팀의 템플릿 코드 */
    public static String kindOf(String template, boolean personal) {
        return personal ? PERSONAL_KIND : template;
    }

    /** 메뉴 종류(템플릿 코드 또는 {@link #PERSONAL_KIND})에 맞는 전체 메뉴 키 (여행 · 개인 공간이 아니면 기존 {@link #ALL}) */
    public static List<String> keysFor(String template) {
        if (TRAVEL_TEMPLATE.equals(template)) {
            return TRAVEL;
        }
        return PERSONAL_KIND.equals(template) ? PERSONAL : ALL;
    }

    /** 메뉴 하나: 키와 팀에서 켰는지 */
    public record Menu(String key, boolean on) {
    }

    private TeamMenus() {
    }

    /**
     * 저장된 목록을 지금 메뉴에 맞춰요. 모르는 키와 중복은 버리고, 빠진 키는 기본 순서대로 끝에 켜서 붙여요.
     * 저장한 적이 없으면(null) 전부 켜진 기본 순서예요.
     */
    public static List<Menu> normalize(List<Menu> stored) {
        return normalize(stored, null);
    }

    /** 템플릿에 맞춰 정리해요 (여행 팀이면 여행 메뉴 키 기준) */
    public static List<Menu> normalize(List<Menu> stored, String template) {
        List<String> all = keysFor(template);
        Map<String, Menu> result = new LinkedHashMap<>();
        if (stored != null) {
            for (Menu menu : stored) {
                if (menu != null && isKnown(menu.key(), all)) {
                    result.putIfAbsent(menu.key(), menu);
                }
            }
        }
        for (String key : all) {
            result.putIfAbsent(key, new Menu(key, true));
        }
        // 예전에 꺼 둔 고정 메뉴는 다시 켜요
        result.replaceAll((key, menu) -> FIXED.contains(key) ? new Menu(key, true) : menu);
        return List.copyOf(result.values());
    }

    /** 저장된 숨긴 메뉴에서 모르는 키와 중복을 버려요 */
    public static List<String> normalizeHidden(List<String> stored) {
        return normalizeHidden(stored, null);
    }

    public static List<String> normalizeHidden(List<String> stored, String template) {
        if (stored == null) {
            return List.of();
        }
        List<String> all = keysFor(template);
        return stored.stream().filter(key -> isKnown(key, all) && !FIXED.contains(key)).distinct().toList();
    }

    /** 켜진 키들을 그 순서대로 켜고, 나머지는 기본 순서대로 꺼서 뒤에 붙여요 (고정 메뉴는 항상 켜요) */
    public static List<Menu> fromEnabled(List<String> enabledKeys) {
        return fromEnabled(enabledKeys, null);
    }

    public static List<Menu> fromEnabled(List<String> enabledKeys, String template) {
        List<Menu> result = new ArrayList<>();
        for (String key : enabledKeys) {
            result.add(new Menu(key, true));
        }
        List<String> rest = keysFor(template).stream().filter(key -> !enabledKeys.contains(key)).toList();
        // 고르지 않았어도 고정 메뉴는 켜고, 나머지는 꺼서 뒤에
        rest.stream().filter(FIXED::contains).forEach(key -> result.add(new Menu(key, true)));
        rest.stream().filter(key -> !FIXED.contains(key)).forEach(key -> result.add(new Menu(key, false)));
        return result;
    }

    /** 요청으로 받은 키 목록: 모르는 키나 중복이 있으면 안 돼요 */
    public static void validateKeys(List<String> keys) {
        validateKeys(keys, null);
    }

    public static void validateKeys(List<String> keys, String template) {
        List<String> all = keysFor(template);
        Set<String> seen = new HashSet<>();
        for (String key : keys) {
            if (!isKnown(key, all) || !seen.add(key)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "알 수 없는 메뉴예요: " + key);
            }
        }
    }

    private static boolean isKnown(String key, List<String> all) {
        // List.of 는 contains(null) 에서 예외를 던져요
        return key != null && all.contains(key);
    }
}

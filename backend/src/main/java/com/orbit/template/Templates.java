package com.orbit.template;

import java.util.Map;
import java.util.Set;

/** 템플릿 규칙 */
public final class Templates {

    /**
     * 새 팀 만들기에서 뺀 템플릿. 목록에 안 보이고 이 템플릿으로 새 팀을 만들 수 없어요.
     * templates 행은 남겨요: 이미 만든 팀(teams.template)이 가리키고 있어서 지우면 그 팀이 깨져요.
     * 공모전(CONTEST)은 여행(TRAVEL)으로 바꿨어요.
     * 혼자 쓰기(SOLO)는 개인 공간이 생겨서 뺐어요.
     */
    public static final Set<String> RETIRED = Set.of("CONTEST", "SOLO");

    /**
     * 소개 글이 지금 모습과 달라진 템플릿. DB 의 글(V15)에는 백로그·코드 리뷰 칸, 기본 칸 3개라고 적혀 있는데
     * 보드 칸은 V30 에서 모두 4단계로 통일됐어요. 두 템플릿의 차이(시작 할 일이 있는지)가 보이게 여기서 바꿔 줘요
     */
    private static final Map<String, String> DESCRIPTIONS = Map.of(
            "DEV", "해커톤, 사이드 프로젝트처럼 코드가 중심인 프로젝트예요. 저장소 연결부터 첫 배포까지 시작 할 일이 보드에 들어 있고, 코드·회의·리포트 메뉴가 켜져 있어요.",
            "BLANK", "정해진 틀 없이 시작하는 프로젝트예요. 시작 할 일 없이 빈 보드와 고정 메뉴만 있어서, 필요한 메뉴를 직접 골라 켜요.");

    private Templates() {
    }

    /** 화면에 보여 줄 소개 글 */
    static String description(String code, String stored) {
        return DESCRIPTIONS.getOrDefault(code, stored);
    }

    public static boolean retired(String code) {
        return code != null && RETIRED.contains(code);
    }
}

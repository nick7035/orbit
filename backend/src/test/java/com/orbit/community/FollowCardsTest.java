package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** 카드 한 장과 체크리스트를 확인해요. */
class FollowCardsTest {

    private static final String SOURCE = "Launchpad 설계도 「게임」 /community/blueprint/7";

    @Test
    void 한_줄_화살표로_나눠요() {
        assertThat(FollowCards.steps("화면부터 만들고 → 서버 붙이고 -> 배포 => 홍보 ⇒ 끝"))
                .containsExactly("화면부터 만들고", "서버 붙이고", "배포", "홍보", "끝");
    }

    @Test
    void 띄어_쓴_꺾쇠도_나눠요_비교와_붙여_쓴_것은_그대로() {
        assertThat(FollowCards.steps("전체적인 틀 구성 > 규칙 설정 > 화면구성 > 테스트 > 배포"))
                .containsExactly("전체적인 틀 구성", "규칙 설정", "화면구성", "테스트", "배포");
        assertThat(FollowCards.steps("FPS > 60 확인\nList<String> 정리\n> 인용"))
                .containsExactly("FPS > 60 확인", "List<String> 정리", "> 인용");
    }

    @Test
    void 번호_글머리표_빈_줄을_지워요() {
        String text = """
                1. 화면 만들기
                  2) 서버 붙이기

                (3) 시험
                ① 배포
                - 홍보
                * 정리
                • 회고
                · 쉬기
                1.0 배포는 그대로
                """;
        assertThat(FollowCards.steps(text)).containsExactly("화면 만들기", "서버 붙이기", "시험", "배포", "홍보", "정리",
                "회고", "쉬기", "1.0 배포는 그대로");
    }

    @Test
    void 줄_끝의_CR_도_나눠요() {
        assertThat(FollowCards.steps("가\r\n나\r다")).containsExactly("가", "나", "다");
    }

    @Test
    void 단계가_있으면_순서대로_넣고_긴_글은_설명에도_남겨요() {
        String longStep = "🚀".repeat(201);
        String workflow = "\uFEFF첫 단계 → " + longStep + "\n끝";
        var card = FollowCards.one(longStep, FollowCards.steps(workflow), List.of("빼요"), List.of(), SOURCE);
        assertThat(card.title()).isEqualTo("🚀".repeat(200));
        assertThat(card.items()).containsExactly("첫 단계", "🚀".repeat(199) + "…", "끝");
        assertThat(card.description()).isEqualTo("긴 작업 순서:\n- 2. " + longStep + "\n\n" + SOURCE);
        assertThat(FollowCards.count(workflow, 1, false)).isEqualTo(card.items().size());
    }

    @Test
    void 오십_개를_넘으면_나머지는_설명으로_보내요() {
        List<String> steps = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            steps.add("단계 " + i);
        }
        var full = FollowCards.one("제목", steps, List.of(), List.of(), SOURCE);
        assertThat(full.items()).containsExactlyElementsOf(steps);
        assertThat(full.description()).isEqualTo(SOURCE);
        steps.add("가".repeat(201));
        var setups = List.of(new FollowCards.SetupItem("RULE_FILE", "규칙"));
        var card = FollowCards.one("제목", steps, List.of(), setups, SOURCE);
        assertThat(card.items()).hasSize(51).endsWith("단계 50", "설계도의 설정 확인하기");
        assertThat(card.description()).isEqualTo("나머지 작업 순서:\n- " + steps.get(50)
                + "\n\n쓰는 설정:\n- [규칙 파일] 규칙\n\n" + SOURCE);
        assertThat(FollowCards.count(String.join("\n", steps), 0, true)).isEqualTo(card.items().size());
        steps.add("🚀".repeat(5000));
        var huge = FollowCards.one("제목", steps, List.of(), setups, SOURCE);
        assertThat(FollowCards.length(huge.description())).isLessThanOrEqualTo(5000);
        assertThat(huge.description()).endsWith("…\n\n" + SOURCE);
    }

    @Test
    void 프롬프트는_빈_줄을_건너뛰고_앞말까지_잘라요() {
        List<String> prompts = new ArrayList<>(List.of("\n \uFEFF 시작 \r\n본문", " \n "));
        while (prompts.size() < 50) {
            prompts.add("🚀".repeat(200));
        }
        var card = FollowCards.one("제목", List.of(), prompts, List.of(), SOURCE);
        assertThat(card.items()).hasSize(50).startsWith("프롬프트 1: 시작", "프롬프트 2");
        assertThat(card.items().getLast()).startsWith("프롬프트 50: ").endsWith("🚀…");
        assertThat(FollowCards.length(card.items().getLast())).isEqualTo(200);
        assertThat(card.description()).isEqualTo(SOURCE);
        assertThat(FollowCards.count(null, prompts.size(), false)).isEqualTo(card.items().size());
    }

    @Test
    void 스킬_이름표를_한글로_보여요() {
        var setups = List.of(new FollowCards.SetupItem("SKILL", "이름"));
        var card = FollowCards.one("제목", List.of(), List.of(), setups, SOURCE);
        assertThat(card.description()).contains("\n- [스킬] 이름\n");
    }

    @Test
    void 아무것도_없어도_카드는_남아요() {
        var card = FollowCards.one("제목", List.of(), List.of(), List.of(), SOURCE);
        assertThat(card.items()).isEmpty();
        assertThat(card.description()).isEqualTo(SOURCE);
        assertThat(FollowCards.count("", 0, false)).isZero();
    }

    @Test
    void 숨은_글자만_있는_단계는_빈_항목_대신_안내를_남겨요() {
        var card = FollowCards.one("제목", List.of("\uFEFF"), List.of(), List.of(), SOURCE);
        assertThat(card.items()).containsExactly(FollowSafe.SKIPPED_STEP);
        assertThat(FollowCards.count("\uFEFF", 0, false)).isEqualTo(card.items().size());
    }
}

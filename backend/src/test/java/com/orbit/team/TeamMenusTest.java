package com.orbit.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 사이드바 메뉴 정리·검증 규칙 */
class TeamMenusTest {

    @Test
    void 저장한_적이_없으면_전부_켜진_기본_순서() {
        List<TeamMenus.Menu> menus = TeamMenus.normalize(null);

        assertThat(menus).extracting(TeamMenus.Menu::key).containsExactlyElementsOf(TeamMenus.ALL);
        assertThat(menus).allMatch(TeamMenus.Menu::on);
    }

    @Test
    void 빠진_키는_끝에_켜서_붙이고_모르는_키와_중복은_버린다() {
        List<TeamMenus.Menu> menus = TeamMenus.normalize(Arrays.asList(
                new TeamMenus.Menu("meeting", false),
                new TeamMenus.Menu("wiki", true),
                null,
                new TeamMenus.Menu("board", true),
                new TeamMenus.Menu("meeting", true)));

        assertThat(menus).extracting(TeamMenus.Menu::key).containsExactly(
                "meeting", "board", "chat", "cloud", "calendar", "code", "reports", "contribution");
        assertThat(menus.get(0).on()).isFalse();
        assertThat(menus.subList(2, 8)).allMatch(TeamMenus.Menu::on);
    }

    @Test
    void 켜진_키는_그_순서대로_나머지는_꺼서_뒤에() {
        List<TeamMenus.Menu> menus = TeamMenus.fromEnabled(List.of("chat", "board"));

        assertThat(menus).extracting(TeamMenus.Menu::key).containsExactly(
                "chat", "board", "cloud", "calendar", "code", "meeting", "reports", "contribution");
        assertThat(menus).filteredOn(TeamMenus.Menu::on).extracting(TeamMenus.Menu::key)
                .containsExactly("chat", "board", "cloud");
    }

    @Test
    void 고정_메뉴는_끄거나_숨길_수_없다() {
        List<TeamMenus.Menu> menus = TeamMenus.normalize(List.of(
                new TeamMenus.Menu("cloud", false),
                new TeamMenus.Menu("chat", false),
                new TeamMenus.Menu("board", false)));

        assertThat(menus).filteredOn(m -> TeamMenus.FIXED.contains(m.key())).allMatch(TeamMenus.Menu::on);
        assertThat(TeamMenus.normalizeHidden(List.of("board", "chat", "cloud", "code"))).containsExactly("code");
    }

    @Test
    void 모르는_키나_중복은_거부한다() {
        for (List<String> keys : List.of(List.of("wiki"), List.of("chat", "chat"), Arrays.asList((String) null))) {
            assertThatThrownBy(() -> TeamMenus.validateKeys(keys))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        }
        assertThatCode(() -> TeamMenus.validateKeys(TeamMenus.ALL)).doesNotThrowAnyException();
        assertThatCode(() -> TeamMenus.validateKeys(List.of())).doesNotThrowAnyException();
    }

    @Test
    void 여행_팀은_여행_메뉴_키로_정리한다() {
        List<TeamMenus.Menu> menus = TeamMenus.normalize(Arrays.asList(
                new TeamMenus.Menu("expenses", true),
                new TeamMenus.Menu("board", true),
                new TeamMenus.Menu("places", false)), TeamMenus.TRAVEL_TEMPLATE);

        assertThat(menus).extracting(TeamMenus.Menu::key).containsExactly(
                "expenses", "places", "itinerary", "map", "packing", "favorites", "photos", "chat", "calendar");
        assertThat(menus.get(1).on()).isFalse();
    }

    @Test
    void 여행_메뉴_키는_다른_팀에서_모르는_키다() {
        assertThatThrownBy(() -> TeamMenus.validateKeys(List.of("itinerary")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> TeamMenus.validateKeys(List.of("board"), TeamMenus.TRAVEL_TEMPLATE))
                .isInstanceOf(BusinessException.class);
        assertThatCode(() -> TeamMenus.validateKeys(TeamMenus.TRAVEL, TeamMenus.TRAVEL_TEMPLATE))
                .doesNotThrowAnyException();
        // 기존 팀에 저장된 메뉴에는 여행 키가 끼어들지 않아요
        assertThat(TeamMenus.normalize(null, "DEV")).extracting(TeamMenus.Menu::key)
                .containsExactlyElementsOf(TeamMenus.ALL);
        assertThat(TeamMenus.normalizeHidden(List.of("map", "code"), "STUDY")).containsExactly("code");
    }

    @Test
    void 여행_팀을_만들_때_고르지_않은_메뉴는_꺼서_뒤에() {
        List<TeamMenus.Menu> menus = TeamMenus.fromEnabled(List.of("itinerary", "chat"), TeamMenus.TRAVEL_TEMPLATE);

        assertThat(menus).filteredOn(TeamMenus.Menu::on).extracting(TeamMenus.Menu::key)
                .containsExactly("itinerary", "chat");
        // 여행 팀에는 팀 클라우드 메뉴가 없어요 (사진첩이 대신해요)
        assertThat(TeamMenus.TRAVEL).doesNotContain("cloud").contains("photos");
        assertThat(menus).hasSize(TeamMenus.TRAVEL.size());
    }

    @Test
    void 개인_공간은_팀_대화_회의_리포트_기여도가_없다() {
        assertThat(TeamMenus.kindOf("DEV", true)).isEqualTo(TeamMenus.PERSONAL_KIND);
        assertThat(TeamMenus.kindOf("DEV", false)).isEqualTo("DEV");
        assertThat(TeamMenus.keysFor(TeamMenus.PERSONAL_KIND)).containsExactly("board", "docs", "cloud", "calendar", "code");

        // 예전 개인 공간에 저장된 팀 대화 · 회의 등은 버리고, 남은 순서 · 켜기는 그대로
        List<TeamMenus.Menu> menus = TeamMenus.normalize(List.of(
                new TeamMenus.Menu("chat", true),
                new TeamMenus.Menu("calendar", false),
                new TeamMenus.Menu("board", true),
                new TeamMenus.Menu("meeting", false),
                new TeamMenus.Menu("cloud", true),
                new TeamMenus.Menu("contribution", true)), TeamMenus.PERSONAL_KIND);
        assertThat(menus).extracting(TeamMenus.Menu::key).containsExactly("calendar", "board", "cloud", "docs", "code");
        assertThat(menus.get(0).on()).isFalse();

        assertThat(TeamMenus.normalizeHidden(List.of("chat", "reports", "code"), TeamMenus.PERSONAL_KIND)).containsExactly("code");
        assertThatThrownBy(() -> TeamMenus.validateKeys(List.of("board", "chat"), TeamMenus.PERSONAL_KIND))
                .isInstanceOf(BusinessException.class);
        // 보통 팀은 그대로
        assertThatCode(() -> TeamMenus.validateKeys(List.of("board", "chat", "meeting"), "DEV")).doesNotThrowAnyException();
    }
}

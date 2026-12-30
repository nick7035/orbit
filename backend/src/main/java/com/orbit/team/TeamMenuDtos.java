package com.orbit.team;

import java.util.List;

import jakarta.validation.constraints.NotNull;

/** 팀 사이드바 메뉴 API 에서 주고받는 데이터 모양 */
public final class TeamMenuDtos {

    private TeamMenuDtos() {
    }

    /** 팀의 메뉴(순서·켜기) + 내가 숨긴 메뉴. canEdit 은 팀장만 true */
    public record Menus(
            List<TeamMenus.Menu> menus,
            List<String> hiddenMenus,
            boolean canEdit) {
    }

    /** PUT /api/teams/{teamId}/menus 요청 */
    public record UpdateRequest(
            @NotNull(message = "메뉴 목록을 보내 주세요") List<TeamMenus.Menu> menus) {
    }

    /** PUT /api/teams/{teamId}/menus/hidden 요청 */
    public record HiddenRequest(
            @NotNull(message = "숨길 메뉴 목록을 보내 주세요") List<String> hidden) {
    }
}

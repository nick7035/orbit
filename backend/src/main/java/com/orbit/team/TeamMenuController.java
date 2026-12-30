package com.orbit.team;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/** 팀 사이드바 메뉴 커스텀 */
@Tag(name = "팀 메뉴", description = "사이드바 메뉴 순서·켜기/끄기(팀 전체)와 나에게만 숨기기")
@RestController
@RequestMapping("/api/teams/{teamId}/menus")
public class TeamMenuController {

    private final TeamMenuService menuService;

    public TeamMenuController(TeamMenuService menuService) {
        this.menuService = menuService;
    }

    @Operation(summary = "팀 메뉴 보기", description = "팀원 누구나. 내가 숨긴 메뉴도 함께 줘요. canEdit 은 팀장만 true")
    @GetMapping
    public ApiResponse<TeamMenuDtos.Menus> menus(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(menuService.get(teamId, userId));
    }

    @Operation(summary = "팀 메뉴 바꾸기", description = "팀장만. 보낸 순서·켜기 상태가 팀원 전체 사이드바에 적용돼요")
    @PutMapping
    public ApiResponse<TeamMenuDtos.Menus> update(@PathVariable Long teamId,
                                                  @Valid @RequestBody TeamMenuDtos.UpdateRequest req,
                                                  @LoginUser Long userId) {
        return ApiResponse.ok(menuService.update(teamId, userId, req));
    }

    @Operation(summary = "나에게만 숨기기", description = "팀원 누구나. 보낸 목록으로 내가 숨긴 메뉴를 바꿔요")
    @PutMapping("/hidden")
    public ApiResponse<TeamMenuDtos.Menus> updateHidden(@PathVariable Long teamId,
                                                        @Valid @RequestBody TeamMenuDtos.HiddenRequest req,
                                                        @LoginUser Long userId) {
        return ApiResponse.ok(menuService.updateHidden(teamId, userId, req.hidden()));
    }
}

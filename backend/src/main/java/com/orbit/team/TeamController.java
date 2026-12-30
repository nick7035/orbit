package com.orbit.team;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/** 팀 만들기·내 팀 목록·팀 정보 수정 (B 담당) */
@Tag(name = "팀", description = "템플릿으로 팀 만들기, 내 팀 목록, 팀 정보 수정")
@RestController
@RequestMapping("/api/teams")
public class TeamController {

    private final TeamService teamService;
    private final PersonalSpaces personalSpaces;

    public TeamController(TeamService teamService, PersonalSpaces personalSpaces) {
        this.teamService = teamService;
        this.personalSpaces = personalSpaces;
    }

    @Operation(summary = "팀 만들기",
            description = "만든 사람이 자동으로 리더가 되고, 고른 템플릿의 보드 칸이 task_columns 에 자동으로 만들어져요")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TeamDto.Detail> create(@Valid @RequestBody TeamDto.CreateRequest req, @LoginUser Long userId) {
        return ApiResponse.ok(teamService.createWithStarter(req, userId));
    }

    @Operation(summary = "개인 공간 만들기",
            description = "나만 쓰는 팀(한 사람에 하나). 이미 있으면 새로 만들지 않고 그 팀을 돌려줘요. 초대 · 보관은 할 수 없어요")
    @PostMapping("/personal")
    public ApiResponse<TeamDto.Detail> createPersonal(@LoginUser Long userId) {
        return ApiResponse.ok(personalSpaces.getOrCreateDetail(userId));
    }

    @Operation(summary = "내 팀 목록", description = "템플릿·내 역할·팀원 수·보드 칸 수를 함께 줘요")
    @GetMapping
    public ApiResponse<List<TeamDto.MyTeam>> myTeams(@LoginUser Long userId) {
        return ApiResponse.ok(teamService.list(userId));
    }

    @Operation(summary = "팀 하나 보기", description = "팀원만. teams·team_members·task_columns 에 들어간 값을 그대로 줘요")
    @GetMapping("/{id}")
    public ApiResponse<TeamDto.Detail> detail(@PathVariable Long id, @LoginUser Long userId) {
        return ApiResponse.ok(teamService.detail(id, userId));
    }

    @Operation(summary = "팀 정보 수정", description = "리더만. 팀 이름·프로젝트 이름·한 줄 소개·최종 마감일")
    @PatchMapping("/{id}")
    public ApiResponse<TeamDto.Detail> update(@PathVariable Long id, @Valid @RequestBody TeamDto.UpdateRequest req,
                                              @LoginUser Long userId) {
        return ApiResponse.ok(teamService.update(id, userId, req));
    }

    @Operation(summary = "팀 보관 (리더만)", description = "지우지 않고 팀 목록의 '지난 외주·보관한 팀' 으로 내려요. 외주가 끝나면 자동으로 보관돼요")
    @PostMapping("/{id}/archive")
    public ApiResponse<Void> archive(@PathVariable Long id, @LoginUser Long userId) {
        teamService.setArchived(id, userId, true);
        return ApiResponse.ok();
    }

    @Operation(summary = "팀 다시 꺼내기 (리더만)", description = "보관한 팀을 다시 사용 중으로")
    @PostMapping("/{id}/unarchive")
    public ApiResponse<Void> unarchive(@PathVariable Long id, @LoginUser Long userId) {
        teamService.setArchived(id, userId, false);
        return ApiResponse.ok();
    }

    @Operation(summary = "팀 주소 확인", description = "로그인 필요. 형식 오류·예약어·중복이면 available=false 와 이유")
    @GetMapping("/slug-check")
    public ApiResponse<TeamDto.SlugCheck> checkSlug(@RequestParam String slug, @LoginUser Long userId) {
        return ApiResponse.ok(teamService.checkSlug(slug));
    }

    @Operation(summary = "팀 주소 바꾸기", description = "리더만. 바꾸면 예전 주소(/join/...)는 더 이상 열리지 않아요")
    @PatchMapping("/{id}/slug")
    public ApiResponse<TeamDto.SlugResponse> changeSlug(@PathVariable Long id, @RequestBody TeamDto.SlugRequest req,
                                                        @LoginUser Long userId) {
        return ApiResponse.ok(teamService.changeSlug(id, userId, req.slug()));
    }

    @Operation(summary = "팀 삭제", description = "리더만, 다른 팀원이 없을 때만 (있으면 409, 보관을 써 주세요). 보드 칸·카드도 같이 지워져요")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id, @LoginUser Long userId) {
        teamService.delete(id, userId);
        return ApiResponse.ok();
    }
}

package com.orbit.team;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.team.TeamMemberDtos.ChangeRoleRequest;
import com.orbit.team.TeamMemberDtos.LeaveRequest;
import com.orbit.team.TeamMemberDtos.MemberLogResponse;
import com.orbit.team.TeamMemberDtos.MemberResponse;
import com.orbit.team.TeamMemberDtos.MyTeamResponse;
import com.orbit.team.TeamMemberDtos.RemovedResponse;
import com.orbit.team.TeamMemberDtos.TransferLeaderRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "팀원·권한", description = "내 팀 목록, 팀원 목록, 역할 바꾸기, 팀장 넘기기, 내보내기, 나가기, 변동 기록")
@RestController
@RequestMapping("/api")
public class TeamMemberController {

    private final TeamMemberService service;

    public TeamMemberController(TeamMemberService service) {
        this.service = service;
    }

    @Operation(summary = "내 팀 목록", description = "각 팀에서 내 역할(LEADER, MANAGER, MEMBER)도 함께 줘요")
    @GetMapping("/users/me/teams")
    public ApiResponse<List<MyTeamResponse>> myTeams(@LoginUser Long userId) {
        return ApiResponse.ok(service.myTeams(userId));
    }

    @Operation(summary = "팀원 목록", description = "팀원이면 누구나. 팀장 → 관리자 → 팀원 순")
    @GetMapping("/teams/{teamId}/members")
    public ApiResponse<List<MemberResponse>> members(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.members(teamId, userId));
    }

    @Operation(summary = "역할 바꾸기", description = "팀장만. role: MANAGER(관리자) 또는 MEMBER(팀원)")
    @PatchMapping("/teams/{teamId}/members/{memberUserId}/role")
    public ApiResponse<Void> changeRole(@PathVariable Long teamId, @PathVariable Long memberUserId,
                                        @Valid @RequestBody ChangeRoleRequest request, @LoginUser Long userId) {
        service.changeRole(teamId, userId, memberUserId, request.role());
        return ApiResponse.ok();
    }

    @Operation(summary = "팀장 넘기기", description = """
            팀장만. 넘긴 사람은 관리자가 돼요.
            실수 방지: confirmName 에 넘겨받을 팀원의 이름(화면에 보이는 이름)을 그대로 넣어야 해요""")
    @PostMapping("/teams/{teamId}/leader")
    public ApiResponse<Void> transferLeader(@PathVariable Long teamId,
                                            @Valid @RequestBody TransferLeaderRequest request,
                                            @LoginUser Long userId) {
        service.transferLeader(teamId, userId, request.newLeaderUserId(), request.confirmName());
        return ApiResponse.ok();
    }

    @Operation(summary = "내보내기", description = """
            팀장은 팀장 외 누구나, 관리자는 일반 팀원만 내보낼 수 있어요.
            내보낸 사람의 끝나지 않은 할 일은 담당자가 비워져요 (채팅·파일은 그대로)""")
    @DeleteMapping("/teams/{teamId}/members/{memberUserId}")
    public ApiResponse<RemovedResponse> kick(@PathVariable Long teamId, @PathVariable Long memberUserId,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(service.kick(teamId, userId, memberUserId));
    }

    @Operation(summary = "팀 나가기", description = """
            팀원·관리자는 바로 나가요. 본문 없이 보내도 돼요.
            팀장은 관리자 중 한 명을 newLeaderUserId 로 고르고 confirmName 에 그 사람 이름을 넣어야 해요""")
    @PostMapping("/teams/{teamId}/leave")
    public ApiResponse<RemovedResponse> leave(@PathVariable Long teamId,
                                              @RequestBody(required = false) LeaveRequest request,
                                              @LoginUser Long userId) {
        Long newLeader = request == null ? null : request.newLeaderUserId();
        String confirmName = request == null ? null : request.confirmName();
        return ApiResponse.ok(service.leave(teamId, userId, newLeader, confirmName));
    }

    @Operation(summary = "팀원 변동 기록", description = "팀장·관리자만. 가입·내보내기·나가기·역할 변경·팀장 넘기기 (최근 100개)")
    @GetMapping("/teams/{teamId}/member-logs")
    public ApiResponse<List<MemberLogResponse>> logs(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.logs(teamId, userId));
    }
}

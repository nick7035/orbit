package com.orbit.invite;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.invite.InviteDtos.JoinPreviewResponse;
import com.orbit.invite.InviteDtos.JoinRequestCreatedResponse;
import com.orbit.invite.InviteDtos.JoinRequestResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "팀 가입 신청", description = "가입 주소(/join/{slug}) 미리 보기, 가입 신청·수락·거절")
@RestController
@RequestMapping("/api")
public class InviteController {

    private final JoinRequestService joinRequestService;

    public InviteController(JoinRequestService joinRequestService) {
        this.joinRequestService = joinRequestService;
    }

    // ── 팀 설정 > 가입 신청 (팀장·관리자) ─────────

    @Operation(summary = "대기 중인 가입 신청 목록", description = "팀장·관리자만")
    @GetMapping("/teams/{teamId}/join-requests")
    public ApiResponse<List<JoinRequestResponse>> joinRequests(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(joinRequestService.pending(teamId, userId));
    }

    @Operation(summary = "가입 신청 수락", description = "신청한 사람이 팀원이 돼요")
    @PostMapping("/teams/{teamId}/join-requests/{requestId}/approve")
    public ApiResponse<Void> approve(@PathVariable Long teamId, @PathVariable Long requestId, @LoginUser Long userId) {
        joinRequestService.approve(teamId, requestId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "가입 신청 거절")
    @PostMapping("/teams/{teamId}/join-requests/{requestId}/reject")
    public ApiResponse<Void> reject(@PathVariable Long teamId, @PathVariable Long requestId, @LoginUser Long userId) {
        joinRequestService.reject(teamId, requestId, userId);
        return ApiResponse.ok();
    }

    // ── 가입 주소로 들어온 사람이 쓰는 API ────────────────

    @Operation(summary = "가입 주소 미리 보기", description = """
            로그인 안 해도 돼요. 팀 이름·이미지·소개·인원만 보여 줘요.
            없는 주소 404 TEAM_NOT_FOUND""")
    @GetMapping("/join/{slug}")
    public ApiResponse<JoinPreviewResponse> preview(@PathVariable String slug,
                                                    @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(joinRequestService.preview(slug, userId));
    }

    @Operation(summary = "가입 신청 보내기", description = "로그인 필요. 팀장이나 관리자가 수락하면 팀원이 돼요")
    @PostMapping("/join/{slug}/requests")
    public ApiResponse<JoinRequestCreatedResponse> requestJoin(@PathVariable String slug, @LoginUser Long userId) {
        return ApiResponse.ok(joinRequestService.submit(slug, userId));
    }
}

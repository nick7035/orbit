package com.orbit.invite;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.invite.TeamJoinQrDtos.CreatedResponse;
import com.orbit.invite.TeamJoinQrDtos.JoinResponse;
import com.orbit.invite.TeamJoinQrDtos.JoinedMember;
import com.orbit.invite.TeamJoinQrDtos.PreviewResponse;
import com.orbit.invite.TeamJoinQrDtos.TokenRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "팀 가입 QR", description = "10분짜리 QR 만들기 · 끄기, 찍은 사람의 미리 보기 · 바로 가입")
@RestController
@RequestMapping("/api")
public class TeamJoinQrController {

    private final TeamJoinQrService service;

    public TeamJoinQrController(TeamJoinQrService service) {
        this.service = service;
    }

    @Operation(summary = "새 가입 QR", description = "팀장·관리자만. 내 이전 QR 은 못 쓰게 돼요. 토큰은 이 응답에서 한 번만 나가요")
    @PostMapping("/teams/{teamId}/join-qr")
    public ResponseEntity<ApiResponse<CreatedResponse>> create(@PathVariable Long teamId, @LoginUser Long userId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(service.create(teamId, userId)));
    }

    @Operation(summary = "내 가입 QR 끄기")
    @DeleteMapping("/teams/{teamId}/join-qr")
    public ApiResponse<Void> revoke(@PathVariable Long teamId, @LoginUser Long userId) {
        service.revoke(teamId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "since 뒤에 들어온 사람", description = "최대 20명. since 는 30분 전까지만 봐요. "
            + "made 에 띄워 둔 내 QR 의 createdAt 을 보내면, 그 QR 이 꺼졌거나 새 QR 로 바뀌었을 때 410 JOIN_QR_EXPIRED")
    @GetMapping("/teams/{teamId}/join-qr/joined")
    public ApiResponse<List<JoinedMember>> joined(@PathVariable Long teamId, @RequestParam String since,
                                                  @RequestParam(required = false) String made,
                                                  @LoginUser Long userId) {
        return ApiResponse.ok(service.joined(teamId, userId, since, made));
    }

    @Operation(summary = "QR 미리 보기", description = "로그인 안 해도 돼요")
    @PostMapping("/join/qr/preview")
    public ApiResponse<PreviewResponse> preview(@RequestBody TokenRequest body,
                                                @LoginUser(required = false) Long userId, HttpServletRequest request) {
        return ApiResponse.ok(service.preview(body.token(), userId, request.getRemoteAddr()));
    }

    @Operation(summary = "QR 로 바로 가입", description = "로그인 필요. 수락 없이 팀원이 돼요")
    @PostMapping("/join/qr")
    public ApiResponse<JoinResponse> join(@RequestBody TokenRequest body, @LoginUser Long userId) {
        return ApiResponse.ok(service.join(body.token(), userId));
    }
}

package com.orbit.presence;

import java.security.Principal;
import java.util.Map;

import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "접속 상태", description = "팀원이 지금 접속해 있는지 (온라인 · 자리 비움). 바뀌면 /topic/teams/{teamId}/presence 로 와요")
@RestController
@RequestMapping("/api")
public class PresenceController {

    private final PresenceService presence;

    public PresenceController(PresenceService presence) {
        this.presence = presence;
    }

    public record AwayMessage(boolean away) {
    }

    @Operation(summary = "팀원 접속 상태", description = "접속한 팀원만 줘요: { \"12\": \"online\", \"15\": \"away\" }. 없는 사람은 오프라인")
    @GetMapping("/teams/{teamId}/presence")
    public ApiResponse<Map<Long, String>> team(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(presence.forTeam(teamId, userId));
    }

    /** 웹소켓으로 /app/presence 에 {"away": true|false} 를 보내요 (이 탭이 자리 비움인지) */
    @MessageMapping("/presence")
    public void away(@Payload AwayMessage message, SimpMessageHeaderAccessor headers, Principal user) {
        if (user == null) {
            return;
        }
        try {
            presence.setAway(headers.getSessionId(), Long.parseLong(user.getName()), message.away());
        } catch (NumberFormatException ignored) {
            // 모르는 사용자
        }
    }
}

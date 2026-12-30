package com.orbit.trip;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "여행 도우미", description = "여행 팀 옆 패널의 AI 여행 도우미 (대화는 사람마다 따로)")
@RestController
public class TripChatController {

    private final TripChatService chat;

    public TripChatController(TripChatService chat) {
        this.chat = chat;
    }

    @Operation(summary = "내 대화 기록", description = "최근 60개. ready=false 면 DB 업데이트(V60) 전이에요")
    @GetMapping("/api/teams/{teamId}/trip/chat")
    public ApiResponse<TripChatService.Chat> history(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(chat.history(teamId, userId));
    }

    @Operation(summary = "물어보기", description = "질문과 답(추천 장소 포함)을 돌려줘요. 한 사람이 한 시간에 40번까지")
    @PostMapping("/api/teams/{teamId}/trip/chat")
    public ApiResponse<List<TripChatService.Message>> send(@PathVariable long teamId,
                                                           @RequestBody TripChatService.SendRequest req,
                                                           @LoginUser long userId) {
        return ApiResponse.ok(chat.send(teamId, userId, req.message()));
    }

    @Operation(summary = "새 대화", description = "내 대화 기록만 지워요")
    @DeleteMapping("/api/teams/{teamId}/trip/chat")
    public ApiResponse<Void> clear(@PathVariable long teamId, @LoginUser long userId) {
        chat.clear(teamId, userId);
        return ApiResponse.ok();
    }
}

package com.orbit.ai;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "AI", description = "채팅 요약 (결정 / 논의 중 / 요청)과 할 일 제안. AI 서버(6_AI 서버 실행.bat)가 켜져 있어야 해요")
@RestController
public class AiController {

    private final AiService aiService;

    public AiController(AiService aiService) {
        this.aiService = aiService;
    }

    @Operation(summary = "채팅 AI 요약", description = """
            지난 요약 이후의 새 메시지를 요약하고, 할 일 제안을 만들어요. 처음이면 최근 100개를 요약해요.
            새 메시지가 없으면 400 (AI_NO_NEW_MESSAGES). 5~10초쯤 걸려요""")
    @PostMapping("/api/chat/rooms/{roomId}/ai-summary")
    public ApiResponse<AiDtos.SummaryView> summarize(@PathVariable long roomId, @LoginUser Long userId) {
        return ApiResponse.ok(aiService.summarize(roomId, userId));
    }

    @Operation(summary = "가장 최근 요약 보기", description = "요약한 적이 없으면 data 가 null 이에요")
    @GetMapping("/api/chat/rooms/{roomId}/ai-summary/latest")
    public ApiResponse<AiDtos.SummaryView> latest(@PathVariable long roomId, @LoginUser Long userId) {
        return ApiResponse.ok(aiService.latest(roomId, userId));
    }

    @Operation(summary = "할 일 제안 목록", description = "status 를 비우면 전부, PENDING 이면 아직 결정 안 한 것만 (최근 100개)")
    @GetMapping("/api/teams/{teamId}/ai-suggestions")
    public ApiResponse<List<AiDtos.SuggestionView>> suggestions(@PathVariable long teamId,
                                                               @RequestParam(required = false) String status,
                                                               @LoginUser Long userId) {
        return ApiResponse.ok(aiService.suggestions(teamId, status, userId));
    }

    @Operation(summary = "할 일 제안 수락", description = """
            보드 첫 번째 칸에 카드를 만들어요. 내용을 안 보내면 AI 제안 그대로, 보내면 고친 값으로 만들어요""")
    @PostMapping("/api/teams/{teamId}/ai-suggestions/{suggestionId}/accept")
    public ApiResponse<AiDtos.SuggestionView> accept(@PathVariable long teamId, @PathVariable long suggestionId,
                                                     @Valid @RequestBody(required = false) AiDtos.AcceptRequest request,
                                                     @LoginUser Long userId) {
        return ApiResponse.ok(aiService.accept(teamId, suggestionId, request, userId));
    }

    @Operation(summary = "할 일 제안 거절")
    @PostMapping("/api/teams/{teamId}/ai-suggestions/{suggestionId}/reject")
    public ApiResponse<AiDtos.SuggestionView> reject(@PathVariable long teamId, @PathVariable long suggestionId,
                                                     @LoginUser Long userId) {
        return ApiResponse.ok(aiService.reject(teamId, suggestionId, userId));
    }
}

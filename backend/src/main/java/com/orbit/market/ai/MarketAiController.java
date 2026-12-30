package com.orbit.market.ai;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.response.ApiResponse;
import com.orbit.common.auth.LoginUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "외주 마켓 AI", description = "의뢰 요약 · 받은 의뢰 분석 · 의뢰 올리기 점검 (모두 참고용 초안)")
@RestController
@RequestMapping("/api/market")
public class MarketAiController {

    private final MarketAiService service;

    public MarketAiController(MarketAiService service) {
        this.service = service;
    }

    @Operation(summary = "의뢰 AI 요약 보기", description = "만든 적 없으면 data 가 null. stale=true 면 의뢰가 그 뒤로 바뀌었어요")
    @GetMapping("/requests/{requestId}/ai-summary")
    public ApiResponse<MarketAiService.Saved> summary(@PathVariable long requestId, @LoginUser Long userId) {
        return ApiResponse.ok(service.summary(requestId, userId));
    }

    @Operation(summary = "의뢰 AI 요약 만들기", description = "이미 있고 의뢰가 그대로면 AI 를 부르지 않고 그대로 돌려줘요")
    @PostMapping("/requests/{requestId}/ai-summary")
    public ApiResponse<MarketAiService.Saved> summarize(@PathVariable long requestId, @LoginUser Long userId) {
        return ApiResponse.ok(service.summarize(requestId, userId));
    }

    @Operation(summary = "지원 전 AI 분석 보기", description = "의뢰 × 내 프로필. 만든 적 없으면 data 가 null")
    @GetMapping("/requests/{requestId}/ai-analysis")
    public ApiResponse<MarketAiService.Saved> requestAnalysis(@PathVariable long requestId,
                                                              @org.springframework.web.bind.annotation.RequestParam long profileId,
                                                              @LoginUser Long userId) {
        return ApiResponse.ok(service.requestAnalysis(requestId, profileId, userId));
    }

    @Operation(summary = "지원 전 AI 분석 만들기", description = "요약·기능 설계·기술 스택·할 일·견적 초안. 지원하면 의뢰함에서도 보여요")
    @PostMapping("/requests/{requestId}/ai-analysis")
    public ApiResponse<MarketAiService.Saved> analyzeRequest(@PathVariable long requestId,
                                                             @org.springframework.web.bind.annotation.RequestParam long profileId,
                                                             @LoginUser Long userId) {
        return ApiResponse.ok(service.analyzeRequest(requestId, profileId, userId));
    }

    @Operation(summary = "의뢰 올리기 점검", description = "올리기 전 폼 내용으로 예상 기간·빠진 요구사항. 저장하지 않아요")
    @PostMapping("/requests/ai-check")
    public ApiResponse<Map<String, Object>> check(@RequestBody MarketAiService.RequestText form, @LoginUser Long userId) {
        return ApiResponse.ok(service.check(userId, form));
    }

    @Operation(summary = "의뢰 글 정리", description = "질문에 답한 것(분야·맡길 일·꼭 필요한 것)을 제목·설명으로. 저장하지 않아요")
    @PostMapping("/requests/ai-draft")
    public ApiResponse<Map<String, Object>> draft(@RequestBody MarketAiService.DraftRequest form, @LoginUser Long userId) {
        return ApiResponse.ok(service.draft(userId, form));
    }

    @Operation(summary = "받은 의뢰 분석 보기", description = "만든 적 없으면 data 가 null")
    @GetMapping("/studio/inbox/{itemId}/ai-analysis")
    public ApiResponse<MarketAiService.Saved> analysis(@PathVariable long itemId, @LoginUser Long userId) {
        return ApiResponse.ok(service.analysis(itemId, userId));
    }

    @Operation(summary = "받은 의뢰 분석 만들기", description = "요약·기능 설계·할 일 초안·견적 초안. 다시 누르면 새로 만들어요")
    @PostMapping("/studio/inbox/{itemId}/ai-analysis")
    public ApiResponse<MarketAiService.Saved> analyze(@PathVariable long itemId, @LoginUser Long userId) {
        return ApiResponse.ok(service.analyze(itemId, userId));
    }

    public record ChooseTasks(java.util.List<Integer> off) {
    }

    @Operation(summary = "AI 할 일 초안 고르기", description = "off 에 넣은 순번(0부터)은 계약되어 팀 공간이 생길 때 빠져요")
    @PutMapping("/studio/inbox/{itemId}/ai-analysis/tasks")
    public ApiResponse<MarketAiService.Saved> chooseTasks(@PathVariable long itemId, @RequestBody ChooseTasks body,
                                                          @LoginUser Long userId) {
        return ApiResponse.ok(service.chooseTasks(itemId, userId, body.off()));
    }
}

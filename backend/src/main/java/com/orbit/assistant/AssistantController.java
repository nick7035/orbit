package com.orbit.assistant;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "AI 비서", description = "일정·할 일 질문에 답하고, 캘린더 일정 만들기·지우기와 회의 예약·취소를 제안해요. 직접 하지는 않아요 (화면이 확인 카드로 물어봐요). AI 서버가 켜져 있어야 해요")
@RestController
public class AssistantController {

    private final AssistantService service;

    public AssistantController(AssistantService service) {
        this.service = service;
    }

    @Operation(summary = "AI 비서와 대화", description = """
            최근 대화(최대 12개, 한 줄 1000자, 합 6000자, 마지막은 user)를 보내면 답(reply)과 제안(actions)을 돌려줘요.
            대화는 저장하지 않아요. 팀원만 쓸 수 있고, 사람마다 분당 10번·시간당 60번·한 번에 하나만 (넘으면 429)""")
    @PostMapping("/api/teams/{teamId}/assistant/chat")
    public ApiResponse<AssistantDtos.ChatResponse> chat(@PathVariable long teamId, @RequestBody AssistantDtos.ChatRequest request,
                                                        @LoginUser Long userId) {
        return ApiResponse.ok(service.chat(teamId, userId, request));
    }
}

package com.orbit.code;

import java.util.List;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "실시간 코딩 AI", description = "커밋 메시지 초안, PR 제목·설명 초안, PR 리뷰. AI 서버(6_AI 서버 실행.bat)가 켜져 있어야 해요")
@RestController
@RequestMapping("/api/teams/{teamId}/repos/{repoId}")
public class CodeAiController {

    public record CommitMessageRequest(String branch, List<Long> docIds) {
    }

    public record PrDraftRequest(String head, String base) {
    }

    private final CodeAiService ai;

    public CodeAiController(CodeAiService ai) {
        this.ai = ai;
    }

    @Operation(summary = "커밋 메시지 초안", description = "고른 파일(비우면 바뀐 파일 전부)의 바뀐 줄을 보고 'feat: ...' 모양으로 써요. 끝난 할 일이 분명하면 '완료 #번호'도 붙여요")
    @PostMapping("/ai/commit-message")
    public ApiResponse<CodeAiService.CommitAiResult> commitMessage(@PathVariable Long teamId, @PathVariable Long repoId,
                                                                   @RequestBody CommitMessageRequest req,
                                                                   @LoginUser Long userId) {
        return ApiResponse.ok(ai.commitMessage(teamId, repoId, req.branch(), req.docIds(), userId));
    }

    @Operation(summary = "PR 제목·설명 초안", description = "head 브랜치에서 base 와 달라진 것(커밋 메시지·바뀐 줄)을 보고 써요")
    @PostMapping("/ai/pr-draft")
    public ApiResponse<CodeAiService.PrAiResult> prDraft(@PathVariable Long teamId, @PathVariable Long repoId,
                                                         @RequestBody PrDraftRequest req, @LoginUser Long userId) {
        return ApiResponse.ok(ai.prDraft(teamId, repoId, req.head(), req.base(), userId));
    }

    @Operation(summary = "PR AI 리뷰", description = "버그·보안 문제를 먼저, 그다음 제안·질문. 위험도(LOW/MEDIUM/HIGH)와 잘한 점도 줘요")
    @PostMapping("/pulls/{number}/ai-review")
    public ApiResponse<CodeAiService.ReviewAiResult> review(@PathVariable Long teamId, @PathVariable Long repoId,
                                                            @PathVariable Integer number, @LoginUser Long userId) {
        return ApiResponse.ok(ai.review(teamId, repoId, number, userId));
    }
}

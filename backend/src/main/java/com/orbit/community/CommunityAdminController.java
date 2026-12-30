package com.orbit.community;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.community.CommunityDtos.ReportPage;
import com.orbit.community.CommunityDtos.SetupReviewForm;
import com.orbit.community.CommunityDtos.SetupReviewPage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 운영자", description = "신고 보기와 글 숨기기, MCP · skill · 플러그인 · 규칙 파일 · 서브에이전트 설정 확인. 설정의 운영자 이메일만 쓸 수 있어요")
@RestController
@RequestMapping("/api/community/admin")
public class CommunityAdminController {

    private final CommunityReportService service;

    private final CommunitySetupReviewService setupReviews;

    public CommunityAdminController(CommunityReportService service, CommunitySetupReviewService setupReviews) {
        this.service = service;
        this.setupReviews = setupReviews;
    }

    @Operation(summary = "설정 확인 목록", description = "MCP · skill · 플러그인 · 규칙 파일 · 서브에이전트 칸을 24개씩. status: pending(기본) | approved | rejected")
    @GetMapping("/setups")
    public ApiResponse<SetupReviewPage> setups(@RequestParam(required = false) String status,
                                               @RequestParam(defaultValue = "0") int page, @LoginUser Long userId) {
        return ApiResponse.ok(setupReviews.list(userId, status, page));
    }

    @Operation(summary = "설정 확인하기", description = "status: APPROVED | REJECTED. 거절은 reason(한 줄) 필수. "
            + "새로 거절하면 그 파일을 받은 팀에 알리고, 알린 팀 수를 돌려줘요. "
            + "expected(화면이 본 상태)가 지금과 다르면 409")
    @PutMapping("/recipes/{id}/setups/{reviewKey}/review")
    public ApiResponse<SetupRejectionNotice.Sent> reviewSetup(@PathVariable long id, @PathVariable String reviewKey,
                                                              @RequestBody SetupReviewForm form,
                                                              @LoginUser Long userId) {
        return ApiResponse.ok(setupReviews.review(userId, id, reviewKey, form));
    }

    @Operation(summary = "설정 AI 의견 보기", description = "지문과 position으로 설정 칸을 골라 위험한 곳을 살펴봐요. 승인·거절은 운영자가 정해요")
    @PostMapping("/recipes/{id}/setups/{reviewKey}/ai-opinion")
    public ApiResponse<CommunityAiCheckService.Opinion> opinion(@PathVariable long id, @PathVariable String reviewKey,
                                                               @RequestParam int position, @LoginUser Long userId) {
        return ApiResponse.ok(setupReviews.opinion(userId, id, reviewKey, position));
    }

    @Operation(summary = "신고 목록", description = "대상별로 묶어서 24개씩. status: open(기본) | closed")
    @GetMapping("/reports")
    public ApiResponse<ReportPage> reports(@RequestParam(required = false) String status,
                                           @RequestParam(defaultValue = "0") int page, @LoginUser Long userId) {
        return ApiResponse.ok(service.list(userId, status, page));
    }

    @Operation(summary = "레시피 숨기기", description = "그 레시피의 신고도 닫아요")
    @PutMapping("/recipes/{id}/hidden")
    public ApiResponse<Void> hideRecipe(@PathVariable long id, @LoginUser Long userId) {
        service.setRecipeHidden(userId, id, true);
        return ApiResponse.ok();
    }

    @Operation(summary = "레시피 숨김 풀기")
    @DeleteMapping("/recipes/{id}/hidden")
    public ApiResponse<Void> showRecipe(@PathVariable long id, @LoginUser Long userId) {
        service.setRecipeHidden(userId, id, false);
        return ApiResponse.ok();
    }

    @Operation(summary = "질문 숨기기", description = "그 질문의 신고도 닫아요")
    @PutMapping("/comments/{id}/hidden")
    public ApiResponse<Void> hideComment(@PathVariable long id, @LoginUser Long userId) {
        service.setCommentHidden(userId, id, true);
        return ApiResponse.ok();
    }

    @Operation(summary = "질문 숨김 풀기")
    @DeleteMapping("/comments/{id}/hidden")
    public ApiResponse<Void> showComment(@PathVariable long id, @LoginUser Long userId) {
        service.setCommentHidden(userId, id, false);
        return ApiResponse.ok();
    }

    @Operation(summary = "결과물 숨기기", description = "그 결과물의 신고도 닫아요")
    @PutMapping("/results/{id}/hidden")
    public ApiResponse<Void> hideResult(@PathVariable long id, @LoginUser Long userId) {
        service.setResultHidden(userId, id, true);
        return ApiResponse.ok();
    }

    @Operation(summary = "결과물 숨김 풀기")
    @DeleteMapping("/results/{id}/hidden")
    public ApiResponse<Void> showResult(@PathVariable long id, @LoginUser Long userId) {
        service.setResultHidden(userId, id, false);
        return ApiResponse.ok();
    }

    @Operation(summary = "결과물 신고 넘기기", description = "숨기지 않고 신고만 닫아요. 지운 결과물도 돼요")
    @PostMapping("/results/{id}/dismiss")
    public ApiResponse<Void> dismissResult(@PathVariable long id, @LoginUser Long userId) {
        service.dismissResult(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "레시피 신고 넘기기", description = "숨기지 않고 신고만 닫아요")
    @PostMapping("/recipes/{id}/dismiss")
    public ApiResponse<Void> dismissRecipe(@PathVariable long id, @LoginUser Long userId) {
        service.dismissRecipe(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "질문 신고 넘기기", description = "지운 질문도 돼요")
    @PostMapping("/comments/{id}/dismiss")
    public ApiResponse<Void> dismissComment(@PathVariable long id, @LoginUser Long userId) {
        service.dismissComment(userId, id);
        return ApiResponse.ok();
    }
}

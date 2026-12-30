package com.orbit.community;

import java.util.List;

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
import com.orbit.community.CommunityDtos.CardPage;
import com.orbit.community.CommunityDtos.Comment;
import com.orbit.community.CommunityDtos.CommentForm;
import com.orbit.community.CommunityDtos.Created;
import com.orbit.community.CommunityDtos.Me;
import com.orbit.community.CommunityDtos.AvatarForm;
import com.orbit.community.CommunityDtos.Profile;
import com.orbit.community.CommunityDtos.ProfileResults;
import com.orbit.community.CommunityDtos.NicknameForm;
import com.orbit.community.CommunityDtos.Recipe;
import com.orbit.community.CommunityDtos.ReportForm;
import com.orbit.community.CommunityDtos.RecipeForm;
import com.orbit.community.CommunityDtos.Toggle;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티", description = "레시피(결과물 + 만든 과정). 읽기는 로그인 없이 돼요")
@RestController
@RequestMapping("/api/community")
public class CommunityController {

    private final RecipeService recipes;
    private final CommentService comments;
    private final ProfileService profiles;
    private final CommunityReportService reports;
    private final CommunityAiCheckService ai;

    public CommunityController(RecipeService recipes, CommentService comments, ProfileService profiles,
                               CommunityReportService reports, CommunityAiCheckService ai) {
        this.ai = ai;
        this.reports = reports;
        this.recipes = recipes;
        this.comments = comments;
        this.profiles = profiles;
    }

    @Operation(summary = "레시피 목록", description = "24개씩, page 는 0부터. sort: new(기본) | popular | weekly(이번 주 인기). multi=true 면 역할이 2줄 이상인 설계도만. category: GAME | WEBSITE | APP | ETC")
    @GetMapping("/recipes")
    public ApiResponse<CardPage> list(@RequestParam(required = false) String q,
                                      @RequestParam(required = false) String tool,
                                      @RequestParam(required = false) String category,
                                      @RequestParam(required = false) String sort,
                                      @RequestParam(defaultValue = "false") boolean multi,
                                      @RequestParam(defaultValue = "0") int page,
                                      @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(recipes.list(userId, q, tool, category, sort, multi, page));
    }

    @Operation(summary = "레시피 상세")
    @GetMapping("/recipes/{id}")
    public ApiResponse<Recipe> get(@PathVariable long id, @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(recipes.get(id, userId));
    }

    @Operation(summary = "레시피 올리기")
    @PostMapping("/recipes")
    public ApiResponse<Created> create(@RequestBody RecipeForm form, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.create(userId, form));
    }

    @Operation(summary = "레시피 고치기", description = "프롬프트·설정·사진 목록을 통째로 바꿔요")
    @PutMapping("/recipes/{id}")
    public ApiResponse<Created> update(@PathVariable long id, @RequestBody RecipeForm form, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.update(userId, id, form));
    }

    @Operation(summary = "레시피 지우기")
    @DeleteMapping("/recipes/{id}")
    public ApiResponse<Void> delete(@PathVariable long id, @LoginUser Long userId) {
        recipes.delete(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "좋아요 켜기")
    @PutMapping("/recipes/{id}/like")
    public ApiResponse<Toggle> like(@PathVariable long id, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.like(userId, id, true));
    }

    @Operation(summary = "좋아요 끄기")
    @DeleteMapping("/recipes/{id}/like")
    public ApiResponse<Toggle> unlike(@PathVariable long id, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.like(userId, id, false));
    }

    @Operation(summary = "저장 켜기")
    @PutMapping("/recipes/{id}/save")
    public ApiResponse<Toggle> save(@PathVariable long id, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.save(userId, id, true));
    }

    @Operation(summary = "저장 끄기")
    @DeleteMapping("/recipes/{id}/save")
    public ApiResponse<Toggle> unsave(@PathVariable long id, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.save(userId, id, false));
    }

    @Operation(summary = "질문과 답글", description = "오래된 순, 답글은 replies")
    @GetMapping("/recipes/{id}/comments")
    public ApiResponse<List<Comment>> comments(@PathVariable long id, @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(comments.list(id, userId));
    }

    @Operation(summary = "질문·답글 달기")
    @PostMapping("/recipes/{id}/comments")
    public ApiResponse<Comment> addComment(@PathVariable long id, @RequestBody CommentForm form,
                                           @LoginUser Long userId) {
        return ApiResponse.ok(comments.add(userId, id, form));
    }

    @Operation(summary = "질문·답글 지우기")
    @DeleteMapping("/comments/{id}")
    public ApiResponse<Void> deleteComment(@PathVariable long id, @LoginUser Long userId) {
        comments.delete(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "레시피 신고", description = "reason: SPAM | SECRET | ABUSE | OTHER, note 는 선택(200자)")
    @PostMapping("/recipes/{id}/report")
    public ApiResponse<Void> reportRecipe(@PathVariable long id, @RequestBody ReportForm form,
                                          @LoginUser Long userId) {
        reports.reportRecipe(userId, id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "질문·답글 신고")
    @PostMapping("/comments/{id}/report")
    public ApiResponse<Void> reportComment(@PathVariable long id, @RequestBody ReportForm form,
                                           @LoginUser Long userId) {
        reports.reportComment(userId, id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "비밀 키 검사", description = "올리기 전에 미리 봐요. 키 값은 돌려주지 않아요")
    @PostMapping("/secret-check")
    public ApiResponse<List<SecretScan.Finding>> secretCheck(@RequestBody RecipeForm form, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.checkSecrets(userId, form));
    }

    @Operation(summary = "올리기 전 AI 검사", description = "설계도에서 개인정보나 위험한 내용을 찾아 알려 줘요. 검사 결과는 저장하지 않아요")
    @PostMapping("/ai-check")
    public ApiResponse<CommunityAiCheckService.Result> aiCheck(@RequestBody RecipeForm form, @LoginUser Long userId) {
        return ApiResponse.ok(ai.check(userId, form));
    }

    @GetMapping("/profiles")
    public ApiResponse<Profile> profile(@RequestParam(required = false) String nickname,
                                        @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(profiles.profile(nickname, userId));
    }

    @GetMapping("/profiles/recipes")
    public ApiResponse<CardPage> profileRecipes(@RequestParam(required = false) String nickname,
                                                @RequestParam(defaultValue = "new") String sort,
                                                @RequestParam(defaultValue = "0") int page,
                                                @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(profiles.recipes(nickname, userId, sort, page));
    }

    @GetMapping("/profiles/results")
    public ApiResponse<ProfileResults> profileResults(@RequestParam(required = false) String nickname,
                                                     @RequestParam(defaultValue = "0") int page) {
        return ApiResponse.ok(profiles.results(nickname, page));
    }

    @PutMapping("/me/avatar")
    public ApiResponse<Me> setAvatar(@RequestBody AvatarForm form, @LoginUser Long userId) {
        return ApiResponse.ok(profiles.setAvatar(userId, form.avatar()));
    }

    @Operation(summary = "내 커뮤니티 닉네임", description = "없으면 null")
    @GetMapping("/me")
    public ApiResponse<Me> me(@LoginUser Long userId) {
        return ApiResponse.ok(profiles.me(userId));
    }

    @Operation(summary = "닉네임 정하기·바꾸기")
    @PutMapping("/me")
    public ApiResponse<Me> setNickname(@RequestBody NicknameForm form, @LoginUser Long userId) {
        return ApiResponse.ok(profiles.setNickname(userId, form.nickname()));
    }

    @Operation(summary = "내 설계도", description = "최근에 올린 순")
    @GetMapping("/me/recipes")
    public ApiResponse<CardPage> mine(@RequestParam(defaultValue = "0") int page, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.mine(userId, page));
    }

    @Operation(summary = "저장한 레시피", description = "최근에 저장한 순")
    @GetMapping("/me/saved")
    public ApiResponse<CardPage> saved(@RequestParam(defaultValue = "0") int page, @LoginUser Long userId) {
        return ApiResponse.ok(recipes.saved(userId, page));
    }
}

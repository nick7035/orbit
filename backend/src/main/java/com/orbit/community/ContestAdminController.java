package com.orbit.community;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.community.CommunityDtos.AdminContest;
import com.orbit.community.CommunityDtos.AdminEntry;
import com.orbit.community.CommunityDtos.AwardForm;
import com.orbit.community.CommunityDtos.ContestForm;
import com.orbit.community.CommunityDtos.Created;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 콘테스트 운영자", description = "열기 · 마감 · 수상작 고르기 · 발표. 설정의 운영자 이메일만 쓸 수 있어요")
@RestController
@RequestMapping("/api/community/admin/contests")
public class ContestAdminController {

    private final ContestService contests;

    public ContestAdminController(ContestService contests) {
        this.contests = contests;
    }

    @Operation(summary = "콘테스트 목록 (운영자)")
    @GetMapping
    public ApiResponse<List<AdminContest>> list(@LoginUser Long userId) {
        return ApiResponse.ok(contests.adminList(userId));
    }

    @Operation(summary = "콘테스트 만들기",
            description = "startsAt · endsAt · voteEndsAt 은 ISO 시각. 투표 끝은 마감보다 뒤여야 해요")
    @PostMapping
    public ApiResponse<Created> create(@RequestBody ContestForm form, @LoginUser Long userId) {
        return ApiResponse.ok(contests.create(userId, form));
    }

    @Operation(summary = "콘테스트 고치기",
            description = "마감 뒤에는 제목 · 설명(과 끝나기 전의 투표 끝 시각)만. 시작한 뒤에는 시작 시각을 못 바꿔요")
    @PutMapping("/{id}")
    public ApiResponse<Void> update(@PathVariable long id, @RequestBody ContestForm form, @LoginUser Long userId) {
        contests.update(userId, id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "콘테스트 지우기", description = "참가작이 없을 때만")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id, @LoginUser Long userId) {
        contests.delete(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "일찍 마감", description = "마감 시각을 지금으로. 진행 중일 때만")
    @PostMapping("/{id}/close")
    public ApiResponse<Void> close(@PathVariable long id, @LoginUser Long userId) {
        contests.close(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "투표 끝내기", description = "투표 끝 시각을 지금으로. 투표 중일 때만")
    @PostMapping("/{id}/close-vote")
    public ApiResponse<Void> closeVote(@PathVariable long id, @LoginUser Long userId) {
        contests.closeVote(userId, id);
        return ApiResponse.ok();
    }

    @Operation(summary = "참가작 (운영자)", description = "숨긴 설계도도 표시와 함께. 표 수, 순위 순")
    @GetMapping("/{id}/entries")
    public ApiResponse<List<AdminEntry>> entries(@PathVariable long id, @LoginUser Long userId) {
        return ApiResponse.ok(contests.adminEntries(userId, id));
    }

    @Operation(summary = "상 붙이기 · 바꾸기", description = "마감 뒤 · 발표 전에만. award 20자, order 1~100")
    @PutMapping("/{id}/entries/{recipeId}/award")
    public ApiResponse<Void> setAward(@PathVariable long id, @PathVariable long recipeId,
                                      @RequestBody AwardForm form, @LoginUser Long userId) {
        contests.setAward(userId, id, recipeId, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "상 빼기")
    @DeleteMapping("/{id}/entries/{recipeId}/award")
    public ApiResponse<Void> removeAward(@PathVariable long id, @PathVariable long recipeId,
                                         @LoginUser Long userId) {
        contests.removeAward(userId, id, recipeId);
        return ApiResponse.ok();
    }

    @Operation(summary = "결과 발표", description = "마감 뒤, 수상작이 1개 이상일 때")
    @PostMapping("/{id}/announce")
    public ApiResponse<Void> announce(@PathVariable long id, @LoginUser Long userId) {
        contests.announce(userId, id, true);
        return ApiResponse.ok();
    }

    @Operation(summary = "발표 취소")
    @DeleteMapping("/{id}/announce")
    public ApiResponse<Void> unannounce(@PathVariable long id, @LoginUser Long userId) {
        contests.announce(userId, id, false);
        return ApiResponse.ok();
    }
}

package com.orbit.community;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.community.CommunityDtos.FollowingPage;
import com.orbit.community.CommunityDtos.MemberFollow;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 팔로우", description = "사람 팔로우. 팔로우한 사람이 새 설계도를 올리면 종으로 알려요. 설계도 발사(/recipes/{id}/follow)와는 달라요")
@RestController
@RequestMapping("/api/community")
public class MemberFollowController {

    private final MemberFollowService service;

    public MemberFollowController(MemberFollowService service) {
        this.service = service;
    }

    @Operation(summary = "팔로우", description = "count 는 그 사람의 팔로워 수")
    @PutMapping("/profiles/follow")
    public ApiResponse<MemberFollow> follow(@RequestParam(required = false) String nickname, @LoginUser Long userId) {
        return ApiResponse.ok(service.follow(userId, nickname));
    }

    @Operation(summary = "팔로우 취소", description = "followId 를 주면 그 번호의 팔로우를 취소해요 (닉네임이 바뀌어도 안전해요)")
    @DeleteMapping("/profiles/follow")
    public ApiResponse<MemberFollow> unfollow(@RequestParam(required = false) String nickname,
                                              @RequestParam(required = false) Long followId, @LoginUser Long userId) {
        return ApiResponse.ok(service.unfollow(userId, nickname, followId));
    }

    @Operation(summary = "내 팔로잉", description = "최근에 팔로우한 순, 24개씩. before 보다 작은 번호부터. 본인만 봐요")
    @GetMapping("/me/following")
    public ApiResponse<FollowingPage> following(@RequestParam(required = false) Long before, @LoginUser Long userId) {
        return ApiResponse.ok(service.following(userId, before));
    }
}

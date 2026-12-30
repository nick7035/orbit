package com.orbit.community;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.community.CommunityDtos.CardPage;
import com.orbit.community.CommunityDtos.ContestDetail;
import com.orbit.community.CommunityDtos.ContestSummary;
import com.orbit.community.CommunityDtos.EnterForm;
import com.orbit.community.CommunityDtos.VoteForm;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 콘테스트", description = "보기는 로그인 없이, 내 설계도 내기 · 빼기 · 투표는 로그인 필요")
@RestController
@RequestMapping("/api/community")
public class ContestController {

    private final ContestService contests;

    public ContestController(ContestService contests) {
        this.contests = contests;
    }

    @Operation(summary = "콘테스트 목록", description = "최근에 시작한 순. status: UPCOMING | OPEN | VOTING | JUDGING | ANNOUNCED")
    @GetMapping("/contests")
    public ApiResponse<List<ContestSummary>> list() {
        return ApiResponse.ok(contests.list());
    }

    @Operation(summary = "콘테스트 상세",
            description = "발표 뒤에는 winners. 로그인했으면 myEntry(내가 낸 설계도 id) · myVote(투표한 설계도 id) · myVoteTitle(숨기면 없어요)")
    @GetMapping("/contests/{id}")
    public ApiResponse<ContestDetail> get(@PathVariable long id, @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(contests.get(id, userId));
    }

    @Operation(summary = "참가작", description = "투표 중에는 사람마다 다른 순서, 그 밖에는 최신 순 24개씩, page 는 0부터. 숨긴 설계도는 빠져요")
    @GetMapping("/contests/{id}/entries")
    public ApiResponse<CardPage> entries(@PathVariable long id, @RequestParam(defaultValue = "0") int page,
                                         @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(contests.entries(id, userId, page));
    }

    @Operation(summary = "참가작 투표", description = "투표 중 한 사람 1표예요. 다른 사람의 작품으로 바꿀 수 있어요")
    @PutMapping("/contests/{id}/vote")
    public ApiResponse<Void> vote(@PathVariable long id, @RequestBody(required = false) VoteForm form, @LoginUser Long userId) {
        contests.vote(userId, id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "내 설계도를 콘테스트에 내기", description = "진행 중일 때만. 한 회차에 한 사람당 1개")
    @PutMapping("/recipes/{id}/contest")
    public ApiResponse<Void> enter(@PathVariable long id, @RequestBody EnterForm form, @LoginUser Long userId) {
        contests.enter(userId, id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "콘테스트에서 빼기", description = "마감 전까지만. contestId 가 없으면 진행 중인 콘테스트에서 빼요")
    @DeleteMapping("/recipes/{id}/contest")
    public ApiResponse<Void> withdraw(@PathVariable long id, @RequestParam(required = false) Long contestId,
                                      @LoginUser Long userId) {
        contests.withdraw(userId, id, contestId);
        return ApiResponse.ok();
    }
}

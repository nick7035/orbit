package com.orbit.contribution;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "기여도", description = "팀원별 기여도 (팀원만)")
@RestController
@RequestMapping("/api/teams/{teamId}")
public class ContributionController {

    private final ContributionService contributionService;
    private final ContributionWriter writer;

    public ContributionController(ContributionService contributionService, ContributionWriter writer) {
        this.contributionService = contributionService;
        this.writer = writer;
    }

    @Operation(summary = "내가 한 일 글로 정리 (AI)",
            description = "로그인한 본인의 활동만 비슷한 일끼리 묶어 제출용·포트폴리오용 글로 써요. 저장하지 않아요. 한 시간에 10번까지")
    @PostMapping("/contribution/write")
    public ApiResponse<ContributionDtos.Written> write(@PathVariable Long teamId,
            @Valid @RequestBody ContributionDtos.WriteRequest request, @LoginUser Long userId) {
        return ApiResponse.ok(writer.write(teamId, request, userId));
    }

    @Operation(summary = "기여도 보기",
            description = "팀원마다 업무 완료·업무 생성·파일 기여·업무 검증 건수와 점수, 팀 안 몫(%)을 줘요. 최근 8주 주별 점수도 함께 줘요")
    @GetMapping("/contribution")
    public ApiResponse<ContributionDtos.Contribution> contribution(
            @PathVariable Long teamId,
            @Parameter(description = "최근 며칠 (7 = 최근 7일, 28 = 최근 4주, 0 = 전체)") @RequestParam(defaultValue = "28") int days,
            @LoginUser Long userId) {
        return ApiResponse.ok(contributionService.contribution(teamId, days, userId));
    }

    @Operation(summary = "팀원 기여 상세", description = "한 팀원의 항목별 건수·점수와 활동 목록 (날짜·종류·내용·점수·관련 카드·파일)")
    @GetMapping("/contribution/members/{memberId}")
    public ApiResponse<ContributionDtos.MemberDetail> member(
            @PathVariable Long teamId, @PathVariable Long memberId,
            @RequestParam(defaultValue = "28") int days, @LoginUser Long userId) {
        return ApiResponse.ok(contributionService.memberDetail(teamId, memberId, days, userId));
    }
}

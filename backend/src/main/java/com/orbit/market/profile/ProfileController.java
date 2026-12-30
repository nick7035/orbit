package com.orbit.market.profile;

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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "마켓 프로필", description = "내 마켓 프로필 · 포트폴리오 · 팀(작업자) 프로필 (A)")
@RestController
@RequestMapping("/api/market")
public class ProfileController {

    private final ProfileService profileService;

    public ProfileController(ProfileService profileService) {
        this.profileService = profileService;
    }

    @Operation(summary = "내 마켓 프로필", description = "개인 프로필과, 내가 속한 팀마다 팀 프로필(없으면 null)을 줘요")
    @GetMapping("/profiles/me")
    public ApiResponse<ProfileDtos.MyProfiles> mine(@LoginUser Long userId) {
        return ApiResponse.ok(profileService.mine(userId));
    }

    @Operation(summary = "개인 프로필 저장", description = "없으면 만들고 있으면 고쳐요 (1인 1개)")
    @PutMapping("/profiles/me")
    public ApiResponse<ProfileDtos.Profile> savePersonal(@RequestBody ProfileDtos.ProfileForm form, @LoginUser Long userId) {
        return ApiResponse.ok(profileService.savePersonal(userId, form));
    }

    @Operation(summary = "팀 프로필 저장", description = "팀장·관리자만. 이미 있는 작업팀 프로필을 고쳐요 (새 작업팀은 POST /crews)")
    @PutMapping("/teams/{teamId}/profile")
    public ApiResponse<ProfileDtos.Profile> saveTeam(@PathVariable Long teamId, @RequestBody ProfileDtos.ProfileForm form,
                                                     @LoginUser Long userId) {
        return ApiResponse.ok(profileService.saveTeam(teamId, userId, form));
    }

    @Operation(summary = "새 크루 만들기", description = "Orbit 팀을 같이 만들고(만든 사람이 크루장) 크루 프로필을 저장해요")
    @PostMapping("/crews")
    public ApiResponse<ProfileDtos.Crew> createCrew(@RequestBody ProfileDtos.CrewForm form, @LoginUser Long userId) {
        return ApiResponse.ok(profileService.createCrew(userId, form));
    }

    @Operation(summary = "팀(작업자) 프로필 화면", description = "소개 + 인증 지표 + 포트폴리오 + 서비스 + 후기")
    @GetMapping("/profiles/{profileId}")
    public ApiResponse<ProfileDtos.ProfilePage> page(@PathVariable Long profileId,
                                                     @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(profileService.page(profileId, userId));
    }

    @Operation(summary = "포트폴리오로 고를 수 있는 프로젝트", description = "개인: 내가 속한 팀 전부 / 팀: 그 팀. 이미 고른 것은 portfolio 가 있어요")
    @GetMapping("/profiles/{profileId}/candidates")
    public ApiResponse<List<ProfileDtos.Candidate>> candidates(@PathVariable Long profileId, @LoginUser Long userId) {
        return ApiResponse.ok(profileService.candidates(profileId, userId));
    }

    @Operation(summary = "포트폴리오 담기·고치기", description = "공개(isPublic)하려면 동의(consent=true)가 있어야 해요")
    @PutMapping("/profiles/{profileId}/portfolios/{teamId}")
    public ApiResponse<ProfileDtos.Portfolio> savePortfolio(@PathVariable Long profileId, @PathVariable Long teamId,
                                                            @RequestBody ProfileDtos.PortfolioForm form,
                                                            @LoginUser Long userId) {
        return ApiResponse.ok(profileService.savePortfolio(profileId, teamId, userId, form));
    }

    @Operation(summary = "포트폴리오 빼기")
    @DeleteMapping("/profiles/{profileId}/portfolios/{portfolioId}")
    public ApiResponse<Void> deletePortfolio(@PathVariable Long profileId, @PathVariable Long portfolioId,
                                             @LoginUser Long userId) {
        profileService.deletePortfolio(profileId, portfolioId, userId);
        return ApiResponse.ok();
    }
}

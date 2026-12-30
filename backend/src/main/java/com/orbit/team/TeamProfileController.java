package com.orbit.team;

import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.team.TeamProfileService.ProfileResponse;
import com.orbit.user.avatar.UserAvatarRepository;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "프로젝트 프로필", description = "프로젝트마다 따로 두는 내 이름·사진")
@RestController
@RequestMapping("/api/teams/{teamId}")
public class TeamProfileController {

    public record NameRequest(String displayName) {
    }

    public record PresetRequest(String preset) {
    }

    private final TeamProfileService service;

    public TeamProfileController(TeamProfileService service) {
        this.service = service;
    }

    @Operation(summary = "이 프로젝트의 내 프로필", description = "안 정한 값은 null 이고, 계정 이름·사진을 같이 줘요")
    @GetMapping("/members/me/profile")
    public ApiResponse<ProfileResponse> profile(@PathVariable long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.get(teamId, userId));
    }

    @Operation(summary = "표시 이름 바꾸기", description = "50자까지. 비우면 계정 이름이 보여요")
    @PatchMapping("/members/me/profile")
    public ApiResponse<ProfileResponse> rename(@PathVariable long teamId, @RequestBody NameRequest request,
                                               @LoginUser Long userId) {
        return ApiResponse.ok(service.rename(teamId, userId, request.displayName()));
    }

    @Operation(summary = "이 프로젝트의 사진 올리기", description = "PNG·JPG·WEBP, 1MB 까지, 가로·세로 4096 이하")
    @PostMapping(value = "/members/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ProfileResponse> upload(@PathVariable long teamId,
                                               @RequestPart(value = "file", required = false) MultipartFile file,
                                               @LoginUser Long userId) {
        return ApiResponse.ok(service.upload(teamId, userId, file));
    }

    @Operation(summary = "기본 이미지로 바꾸기", description = "preset: cat, dog, bear, rabbit, fox, penguin, panda, koala")
    @PutMapping("/members/me/avatar")
    public ApiResponse<ProfileResponse> preset(@PathVariable long teamId, @RequestBody PresetRequest request,
                                               @LoginUser Long userId) {
        return ApiResponse.ok(service.usePreset(teamId, userId, request.preset()));
    }

    @Operation(summary = "이 프로젝트의 사진 지우기", description = "지우면 계정 사진이 보여요")
    @DeleteMapping("/members/me/avatar")
    public ApiResponse<ProfileResponse> remove(@PathVariable long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.removeAvatar(teamId, userId));
    }

    @Operation(summary = "이 프로젝트에서 보일 사진", description = "지금 팀원 + 프로필이 있는 나간 사람 중 사진이 있는 사람. 팀원만")
    @GetMapping("/avatars")
    public ApiResponse<List<UserAvatarRepository.Entry>> avatars(@PathVariable long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.avatars(teamId, userId));
    }
}

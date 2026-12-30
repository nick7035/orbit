package com.orbit.github;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

@Tag(name = "팀 저장소", description = "팀에 GitHub 저장소 연결·해제, 협업자 초대 (팀 하나에 여러 개)")
@RestController
@RequestMapping("/api/teams/{teamId}/repos")
public class RepoController {

    public record ConnectRequest(@NotBlank(message = "저장소를 적어 주세요") String repo) {
    }

    public record ProtectedRequest(List<String> branches) {
    }

    private final RepoService repos;
    private final CollaboratorService collaborators;

    public RepoController(RepoService repos, CollaboratorService collaborators) {
        this.repos = repos;
        this.collaborators = collaborators;
    }

    @Operation(summary = "팀 저장소 목록")
    @GetMapping
    public ApiResponse<List<RepoService.RepoView>> list(@PathVariable Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(repos.list(teamId, userId));
    }

    @Operation(summary = "저장소 연결", description = "팀장·관리자만. 내 GitHub 계정에 그 저장소 push 권한이 있어야 해요. 연결하면 팀원들을 협업자로 초대해요")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RepoService.RepoView> connect(@PathVariable Long teamId, @Valid @RequestBody ConnectRequest request,
                                                     @LoginUser Long userId) {
        return ApiResponse.ok(repos.connect(teamId, userId, request.repo()));
    }

    @Operation(summary = "저장소 연결 끊기", description = "팀장·관리자만. 이 저장소의 실시간 코딩 파일도 지워져요 (GitHub 에는 그대로 있어요)")
    @DeleteMapping("/{repoId}")
    public ApiResponse<Void> disconnect(@PathVariable Long teamId, @PathVariable Long repoId, @LoginUser Long userId) {
        repos.disconnect(teamId, repoId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "보호 브랜치 바꾸기", description = "팀장·관리자만. 보호 브랜치에서는 Orbit 으로 편집·커밋하지 못하고 PR 로만 합쳐요. 빈 목록이면 보호 안 함")
    @org.springframework.web.bind.annotation.PutMapping("/{repoId}/protected")
    public ApiResponse<RepoService.RepoView> updateProtected(@PathVariable Long teamId, @PathVariable Long repoId,
                                                             @RequestBody ProtectedRequest request, @LoginUser Long userId) {
        return ApiResponse.ok(repos.updateProtected(teamId, repoId, request.branches(), userId));
    }

    @Operation(summary = "팀원별 협업자 상태", description = "OK / INVITED / NONE / NOT_CONNECTED / FAILED")
    @GetMapping("/{repoId}/collaborators")
    public ApiResponse<List<CollaboratorService.MemberStatus>> collaborators(@PathVariable Long teamId, @PathVariable Long repoId,
                                                                             @LoginUser Long userId) {
        return ApiResponse.ok(collaborators.list(teamId, repoId, userId));
    }

    @Operation(summary = "협업자 다시 맞추기", description = "userId 를 주면 그 사람만, 없으면 모두 (모두는 팀장·관리자만). 초대하고 바로 수락까지 해요")
    @PostMapping("/{repoId}/collaborators/sync")
    public ApiResponse<List<CollaboratorService.MemberStatus>> sync(@PathVariable Long teamId, @PathVariable Long repoId,
                                                                    @RequestParam(required = false) Long target,
                                                                    @LoginUser Long userId) {
        return ApiResponse.ok(collaborators.sync(teamId, repoId, target, userId));
    }
}

package com.orbit.code;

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
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "GitHub 불러오기·커밋·브랜치·PR", description = "GitHub 최신 내용 받기(합치기), 바뀐 파일 보기, 내 계정으로 커밋, 브랜치 만들기, PR 만들기·합치기")
@RestController
@RequestMapping("/api/teams/{teamId}/repos/{repoId}")
public class CodeGitController {

    private final CodeGitService git;
    private final CodeBranchService branches;
    private final BranchGraphService graphs;

    public CodeGitController(CodeGitService git, CodeBranchService branches, BranchGraphService graphs) {
        this.git = git;
        this.branches = branches;
        this.graphs = graphs;
    }

    // ── 브랜치 ────────────────────────────────────────────────

    @Operation(summary = "브랜치 목록", description = "보호 브랜치·기본 브랜치·불러온 적 있는지·커밋 안 한 변경 수. prBase 는 PR 기본 대상(develop 이 있으면 develop)")
    @GetMapping("/branches")
    public ApiResponse<CodeGitDtos.Branches> branches(@PathVariable Long teamId, @PathVariable Long repoId,
                                                      @LoginUser Long userId) {
        return ApiResponse.ok(branches.branches(teamId, repoId, userId));
    }

    @Operation(summary = "브랜치 지도", description = "브랜치마다 최근 커밋과 부모를 합친 그림 재료(위→아래 그리는 순서). "
            + "1분 동안 기억하고, refresh=true 면 GitHub 에서 새로 받아요. GitHub 연결이 필요해요")
    @GetMapping("/graph")
    public ApiResponse<CodeGitDtos.BranchGraph> graph(@PathVariable Long teamId, @PathVariable Long repoId,
                                                      @RequestParam(required = false, defaultValue = "false") boolean refresh,
                                                      @LoginUser Long userId) {
        return ApiResponse.ok(graphs.graph(teamId, repoId, userId, refresh));
    }

    @Operation(summary = "새 브랜치", description = "from(비우면 develop, 없으면 기본 브랜치)에서 따서 GitHub 에 만들고 바로 불러와요. 팀원 누구나")
    @PostMapping("/branches")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public ApiResponse<CodeGitDtos.CreateBranchResult> createBranch(@PathVariable Long teamId, @PathVariable Long repoId,
                                                                    @Valid @RequestBody CodeGitDtos.CreateBranchRequest req,
                                                                    @LoginUser Long userId) {
        return ApiResponse.ok(branches.create(teamId, repoId, req, userId));
    }

    // ── PR ───────────────────────────────────────────────────

    @Operation(summary = "PR 목록", description = "state: open(기본) / closed / all")
    @GetMapping("/pulls")
    public ApiResponse<java.util.List<CodeGitDtos.PullItem>> pulls(@PathVariable Long teamId, @PathVariable Long repoId,
                                                                   @RequestParam(required = false) String state,
                                                                   @LoginUser Long userId) {
        return ApiResponse.ok(branches.pulls(teamId, repoId, state, userId));
    }

    @Operation(summary = "PR 만들기", description = "base 를 비우면 develop(없으면 기본 브랜치). head 에 커밋 안 한 변경이 있으면 409")
    @PostMapping("/pulls")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public ApiResponse<CodeGitDtos.PullItem> createPull(@PathVariable Long teamId, @PathVariable Long repoId,
                                                        @Valid @RequestBody CodeGitDtos.CreatePullRequest req,
                                                        @LoginUser Long userId) {
        return ApiResponse.ok(branches.createPull(teamId, repoId, req, userId));
    }

    @Operation(summary = "PR 보기", description = "설명·바뀐 파일(patch)·합칠 수 있는지")
    @GetMapping("/pulls/{number}")
    public ApiResponse<CodeGitDtos.PullDetail> pull(@PathVariable Long teamId, @PathVariable Long repoId,
                                                    @PathVariable Integer number, @LoginUser Long userId) {
        return ApiResponse.ok(branches.pull(teamId, repoId, number, userId));
    }

    @Operation(summary = "PR 합치기", description = "main(기본 브랜치)으로는 팀장만, 나머지는 팀장·관리자. 합친 뒤 브랜치를 지우고 합친 쪽을 최신으로 불러와요")
    @PostMapping("/pulls/{number}/merge")
    public ApiResponse<CodeGitDtos.MergeResult> merge(@PathVariable Long teamId, @PathVariable Long repoId,
                                                      @PathVariable Integer number,
                                                      @RequestBody(required = false) CodeGitDtos.MergeRequest req,
                                                      @LoginUser Long userId) {
        return ApiResponse.ok(branches.merge(teamId, repoId, number, req, userId));
    }

    @Operation(summary = "GitHub 에서 불러오기", description = "브랜치 최신 커밋을 받아 작업 공간에 넣어요. 양쪽에서 고친 파일은 줄 단위로 합치고, 같은 곳이면 충돌 표시를 넣어요")
    @PostMapping("/pull")
    public ApiResponse<CodeGitDtos.PullResult> pull(@PathVariable Long teamId, @PathVariable Long repoId,
                                                    @RequestParam(required = false) String branch,
                                                    @LoginUser Long userId) {
        return ApiResponse.ok(git.pull(teamId, repoId, branch, userId));
    }

    @Operation(summary = "커밋할 변경", description = "바뀐 파일과 고친 사람, GitHub 에 새 커밋이 있는지(behind)")
    @GetMapping("/changes")
    public ApiResponse<CodeGitDtos.Changes> changes(@PathVariable Long teamId, @PathVariable Long repoId,
                                                    @RequestParam(required = false) String branch,
                                                    @LoginUser Long userId) {
        return ApiResponse.ok(git.changes(teamId, repoId, branch, userId));
    }

    @Operation(summary = "커밋", description = "보호 브랜치(main·develop 등)에는 못 해요(403). 내 GitHub 계정으로 올려요. 같이 고친 팀원은 Co-authored-by 로 들어가요. 메시지에 '완료 #3' 이나 'fix #3' 을 쓰면 할 일 #3 을 완료 칸으로 옮겨요")
    @PostMapping("/commit")
    public ApiResponse<CodeGitDtos.CommitResult> commit(@PathVariable Long teamId, @PathVariable Long repoId,
                                                        @Valid @RequestBody CodeGitDtos.CommitRequest req,
                                                        @LoginUser Long userId) {
        return ApiResponse.ok(git.commit(teamId, repoId, req, userId));
    }
}

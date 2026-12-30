package com.orbit.code;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** GitHub 불러오기·커밋 API 의 요청·응답 */
public final class CodeGitDtos {

    private CodeGitDtos() {
    }

    public record Note(String path, String message) {
    }

    @Schema(description = "불러오기 결과")
    public record PullResult(String headSha, boolean upToDate, int added, int updated, int merged, int removed,
                             int skipped, List<Note> conflicts, List<Note> notes) {
    }

    public record Person(long id, String name) {
    }

    @Schema(description = "커밋할 변경. status: A 새 파일 / M 고침 / D 지움")
    public record Change(long id, String path, String status, boolean conflict, boolean editing, List<Person> authors) {
    }

    @Schema(description = "커밋 화면: 변경 목록 + GitHub 최신 커밋과 내가 마지막으로 받은 커밋")
    public record Changes(String branch, String syncedSha, String remoteSha, boolean behind, boolean connected,
                          boolean canPush, List<Change> changes,
                          @Schema(description = "보호 브랜치라 커밋 못 해요") boolean protectedBranch) {
    }

    public record CommitRequest(
            @Schema(description = "브랜치. 비우면 저장소 기본 브랜치") String branch,
            @NotBlank(message = "커밋 메시지를 적어 주세요") @Size(max = 2000, message = "커밋 메시지가 너무 길어요") String message,
            @Schema(description = "올릴 파일 id. 비우면 바뀐 파일 전부") List<Long> docIds,
            @Schema(description = "화면에서 확인한 파일. 그사이 지우거나 이름을 바꿨으면 커밋하지 않고 알려요") List<Picked> picked) {
    }

    /** 고를 때 보인 경로와 상태 (A 새 파일 / M 고침 / D 지움) */
    public record Picked(long id, String path, String status) {
    }

    @Schema(description = "커밋 결과. closedTasks: 메시지의 '완료 #번호' 로 제출(검토 중)한 할 일. 팀장·관리자가 승인하면 완료")
    public record CommitResult(String sha, String url, int files, List<String> coAuthors, List<Integer> closedTasks,
                               List<Integer> linkedTasks) {
    }

    // ── 브랜치 ──────────────────────────────────────────────

    public record BranchItem(String name, boolean isProtected, boolean isDefault, boolean imported, int changes) {
    }

    @Schema(description = "브랜치 목록. finalBranch: 최종 브랜치(main), prBase: PR 기본 대상 (develop 이 있으면 develop)")
    public record Branches(String defaultBranch, String finalBranch, String prBase, List<String> protectedBranches, boolean fromGitHub,
                           List<BranchItem> branches) {
    }

    public record CreateBranchRequest(
            @NotBlank(message = "브랜치 이름을 적어 주세요") @Schema(example = "feature/login") String name,
            @Schema(description = "어디서 딸지. 비우면 PR 기본 대상(develop 또는 기본 브랜치)") String from) {
    }

    public record CreateBranchResult(String name, String from, PullResult pull) {
    }

    // ── PR ──────────────────────────────────────────────────

    @Schema(description = "브랜치 지도의 커밋. message 는 첫 줄, date 는 커밋 시각(ISO), login 은 GitHub 계정이 이어진 경우만")
    public record GraphCommit(String sha, List<String> parents, String message, String author, String login,
                              String avatarUrl, String date) {
    }

    @Schema(description = "브랜치 끝(head). changes: Orbit 에서 고치고 아직 커밋 안 한 파일 수, pull: 이 브랜치에서 연 PR(없으면 null)")
    public record GraphHead(String branch, String sha, boolean isProtected, boolean isDefault, int changes, PullItem pull) {
    }

    @Schema(description = "브랜치 지도. commits 는 위→아래로 그리는 순서(자식이 부모보다 먼저, 최근 것이 위). "
            + "truncated: 브랜치가 많아 일부만 그렸어요")
    public record BranchGraph(String fullName, String finalBranch, String prBase, List<GraphHead> heads,
                              List<GraphCommit> commits, boolean truncated, String fetchedAt) {
    }

    public record PullItem(int number, String title, String state, boolean merged, boolean draft, String head,
                           String base, String author, String url, String createdAt) {
    }

    public record PullFileItem(String filename, String status, int additions, int deletions, String patch) {
    }

    public record PullDetail(PullItem pull, String body, Boolean mergeable, String mergeableState, int commits,
                             int changedFiles, int additions, int deletions, List<PullFileItem> files,
                             @Schema(description = "내가 합칠 수 있는지 (main 은 팀장, 나머지는 팀장·관리자)") boolean canMerge,
                             @Schema(description = "합칠 때 쓸 방식: main 이면 merge, 아니면 squash") String mergeMethod,
                             @Schema(description = "지금 보는 마지막 커밋. 합칠 때 그대로 보내요") String headSha) {
    }

    public record CreatePullRequest(
            @NotBlank(message = "어느 브랜치를 합칠지 골라 주세요") String head,
            @Schema(description = "어디로 합칠지. 비우면 develop(없으면 기본 브랜치)") String base,
            @NotBlank(message = "PR 제목을 적어 주세요") @Size(max = 200) String title,
            @Size(max = 10000) String body) {
    }

    public record MergeRequest(
            @Schema(description = "merge / squash / rebase. 비우면 main 은 merge, 나머지는 squash") String method,
            @Schema(description = "합친 뒤 브랜치 지우기 (기본 true. 보호 브랜치는 안 지워요)") Boolean deleteBranch,
            @Schema(description = "확인한 마지막 커밋(headSha). 그사이 새 커밋이 올라왔으면 합치지 않아요") String headSha) {
    }

    public record MergeResult(String sha, String base, boolean branchDeleted, PullResult basePull,
                              @Schema(description = "브랜치를 남긴 까닭. 지웠거나 원래 안 지우는 브랜치면 null") String branchNote) {
    }
}

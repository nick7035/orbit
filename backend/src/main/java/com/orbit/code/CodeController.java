package com.orbit.code;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "실시간 코딩", description = "파일 목록·만들기·지우기, 동시 편집(Yjs) 변경 주고받기, 저장, 팀원 위치")
@RestController
public class CodeController {

    private final CodeService code;
    private final LiveDocService live;

    public CodeController(CodeService code, LiveDocService live) {
        this.code = code;
        this.live = live;
    }

    // ── 파일 ──────────────────────────────────────────────────

    @Operation(summary = "파일 목록", description = "repoId 를 비우면 GitHub 없이 쓰는 팀 코드 공간. branch 를 비우면 저장소 기본 브랜치. 지운 파일(status=D)도 들어 있어요")
    @GetMapping("/api/teams/{teamId}/code/files")
    public ApiResponse<List<CodeDtos.FileItem>> files(@PathVariable Long teamId,
                                                      @RequestParam(required = false) Long repoId,
                                                      @RequestParam(required = false) String branch,
                                                      @LoginUser Long userId) {
        return ApiResponse.ok(code.list(teamId, repoId, branch, userId));
    }

    @Operation(summary = "파일 만들기")
    @PostMapping("/api/teams/{teamId}/code/files")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CodeDtos.FileItem> create(@PathVariable Long teamId, @Valid @RequestBody CodeDtos.CreateFileRequest req,
                                                 @LoginUser Long userId) {
        return ApiResponse.ok(code.create(teamId, req, userId));
    }

    @Operation(summary = "이름(경로) 바꾸기")
    @PatchMapping("/api/code/docs/{docId}")
    public ApiResponse<CodeDtos.FileItem> rename(@PathVariable Long docId, @Valid @RequestBody CodeDtos.RenameRequest req,
                                                 @LoginUser Long userId) {
        return ApiResponse.ok(code.rename(docId, req.path(), userId));
    }

    @Operation(summary = "파일 지우기", description = "GitHub 에 있던 파일은 지운 표시만 하고, 커밋할 때 GitHub 에서도 지워요")
    @DeleteMapping("/api/code/docs/{docId}")
    public ApiResponse<Void> delete(@PathVariable Long docId, @LoginUser Long userId) {
        code.delete(docId, userId);
        return ApiResponse.ok();
    }

    // ── 동시 편집 ─────────────────────────────────────────────

    @Operation(summary = "편집 세션 받기", description = "편집기를 열 때. base 를 넣고 updates 를 순서대로 적용하면 지금 내용이 돼요")
    @GetMapping("/api/code/docs/{docId}/live")
    public ApiResponse<CodeDtos.LiveSnapshot> snapshot(@PathVariable Long docId, @LoginUser Long userId) {
        return ApiResponse.ok(live.snapshot(docId, userId));
    }

    @Operation(summary = "변경 보내기", description = "Yjs update 하나. 순번(seq)을 매겨 돌려주고 /topic/code/{docId} 로 모두에게 보내요. 세션이 바뀌었으면 409 LIVE_STALE")
    @PostMapping("/api/code/docs/{docId}/live")
    public ApiResponse<CodeDtos.AppendResponse> append(@PathVariable Long docId, @Valid @RequestBody CodeDtos.AppendRequest req,
                                                       @LoginUser Long userId) {
        return ApiResponse.ok(live.append(docId, userId, req));
    }

    @Operation(summary = "빠진 변경 받기", description = "after 다음 순번부터")
    @GetMapping("/api/code/docs/{docId}/live/updates")
    public ApiResponse<List<CodeDtos.LiveUpdate>> updates(@PathVariable Long docId, @RequestParam String rev,
                                                          @RequestParam long after, @LoginUser Long userId) {
        return ApiResponse.ok(live.updatesAfter(docId, userId, rev, after));
    }

    @Operation(summary = "쌓인 변경 줄이기", description = "seq 까지의 전체 상태를 보내면 그 앞의 변경을 지워요")
    @PostMapping("/api/code/docs/{docId}/live/compact")
    public ApiResponse<Boolean> compact(@PathVariable Long docId, @Valid @RequestBody CodeDtos.CompactRequest req,
                                        @LoginUser Long userId) {
        return ApiResponse.ok(live.compact(docId, userId, req));
    }

    @Operation(summary = "내용 저장", description = "세션 번호(rev)와 순번(seq)이 맞아야 저장돼요. 세션이 바뀌었으면 409 LIVE_STALE")
    @PutMapping("/api/code/docs/{docId}/content")
    public ApiResponse<CodeDtos.SaveResponse> save(@PathVariable Long docId, @Valid @RequestBody CodeDtos.SaveRequest req,
                                                   @LoginUser Long userId) {
        return ApiResponse.ok(live.save(docId, userId, req));
    }

    @Operation(summary = "내 위치 알리기", description = "지금 보는 파일·줄을 팀원에게 /topic/teams/{teamId}/code 로 보내요 (저장 안 해요)")
    @PostMapping("/api/teams/{teamId}/code/presence")
    public ApiResponse<Void> presence(@PathVariable Long teamId, @RequestBody CodeDtos.PresenceRequest req,
                                      @LoginUser Long userId) {
        live.presence(teamId, userId, req);
        return ApiResponse.ok();
    }
}

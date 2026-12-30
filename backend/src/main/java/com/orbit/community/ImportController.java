package com.orbit.community;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.community.CommunityDtos.ImportResult;
import com.orbit.community.CommunityDtos.ImportTeam;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 가져오기", description = "내 Orbit 팀에서 레시피에 채울 것을 읽어 와요. 저장하지 않아요")
@RestController
@RequestMapping("/api/community/import")
public class ImportController {

    private final ImportService imports;

    public ImportController(ImportService imports) {
        this.imports = imports;
    }

    @Operation(summary = "고를 수 있는 팀", description = "내가 멤버인 팀과 마일스톤 · 저장소. 여행 팀은 빼요")
    @GetMapping("/teams")
    public ApiResponse<List<ImportTeam>> teams(@LoginUser Long userId) {
        return ApiResponse.ok(imports.teams(userId));
    }

    @Operation(summary = "팀에서 읽어 오기", description = "저장소 · 기술 스택 · 설정 파일 · 끝낸 카드 · 기간")
    @GetMapping
    public ApiResponse<ImportResult> read(@RequestParam long teamId,
                                          @RequestParam(required = false) Long milestoneId,
                                          @RequestParam(required = false) Long repoId,
                                          @LoginUser Long userId) {
        return ApiResponse.ok(imports.read(userId, teamId, milestoneId, repoId));
    }
}

package com.orbit.ai;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.cloud.dto.CloudDtos.FileAi;
import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "AI 자료 요약", description = """
        파일을 올리면 AI 가 세 줄 요약과 태그를 만들어요 (PDF·Word·PowerPoint·Excel·한글 hwpx·글 파일).
        결과는 파일 목록·상세의 ai 칸에 있고, 바뀌면 웹소켓 /topic/teams/{teamId}/cloud 로 FILE_AI_UPDATED 가 와요""")
@RestController
public class FileAiController {

    private final FileAiService fileAiService;

    public FileAiController(FileAiService fileAiService) {
        this.fileAiService = fileAiService;
    }

    @Operation(summary = "AI 요약 만들기·다시 요약", description = """
            예전에 올린 파일이나 실패한 파일을 요약 대기열에 넣어요. 몇 초 뒤 웹소켓으로 결과가 와요.
            요약 중이면 409, 방금(1분 안) 요약했으면 429, 팀 설정에서 꺼져 있으면 403""")
    @PostMapping("/api/files/{fileId}/ai-summary")
    public ApiResponse<FileAi> request(@PathVariable long fileId, @LoginUser Long userId) {
        return ApiResponse.ok(fileAiService.request(fileId, userId));
    }

    @Operation(summary = "팀 AI 설정 보기", description = "팀원 누구나. canEdit 은 팀장만 true")
    @GetMapping("/api/teams/{teamId}/ai-settings")
    public ApiResponse<AiDtos.AiSettings> settings(@PathVariable long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(fileAiService.settings(teamId, userId));
    }

    @Operation(summary = "팀 AI 설정 바꾸기", description = "팀장만. 자료 자동 요약을 끄면 아직 시작하지 않은 요약 대기도 없애요")
    @PutMapping("/api/teams/{teamId}/ai-settings")
    public ApiResponse<AiDtos.AiSettings> updateSettings(@PathVariable long teamId,
                                                        @RequestBody AiDtos.AiSettingsRequest request,
                                                        @LoginUser Long userId) {
        return ApiResponse.ok(fileAiService.updateSettings(teamId, userId, request));
    }
}

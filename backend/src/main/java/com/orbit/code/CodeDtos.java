package com.orbit.code;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 실시간 코딩 API 의 요청·응답 */
public final class CodeDtos {

    private CodeDtos() {
    }

    @Schema(description = "파일 (내용 없이). status: A 새 파일 / M 고침 / D 지움 / null 그대로")
    public record FileItem(long id, Long repoId, String branch, String path, String status, boolean conflict,
                           boolean editing, Long updatedBy, String updatedByName, OffsetDateTime updatedAt) {
    }

    public record CreateFileRequest(
            @Schema(description = "저장소 id. 비우면 GitHub 없이 쓰는 팀 코드 공간") Long repoId,
            @Schema(description = "브랜치. 비우면 저장소 기본 브랜치") String branch,
            @NotBlank(message = "파일 경로를 적어 주세요") @Size(max = 400, message = "경로가 너무 길어요") String path,
            String content) {
    }

    public record RenameRequest(@NotBlank(message = "새 경로를 적어 주세요") @Size(max = 400) String path) {
    }

    @Schema(description = "편집기를 열 때: 시작 내용(base) + 그 뒤 변경(updates)을 차례로 적용하면 모두 같은 내용이 돼요")
    public record LiveSnapshot(String rev, String base, long seq, long savedSeq, List<LiveUpdate> updates,
                               FileItem file, @Schema(description = "보호 브랜치라 보기만 할 수 있어요") boolean readOnly) {
    }

    public record LiveUpdate(long seq, String data) {
    }

    public record AppendRequest(
            @NotBlank String rev,
            @NotBlank @Schema(description = "Yjs update (base64)") String data,
            @Schema(description = "보낸 화면 구분 값 (내 변경이 돌아온 것인지 알려고)") String clientId,
            Integer line, Integer column) {
    }

    public record AppendResponse(long seq) {
    }

    public record CompactRequest(@NotBlank String rev, @NotNull Long seq,
                                 @NotBlank @Schema(description = "seq 까지의 전체 상태 (base64)") String data) {
    }

    public record SaveRequest(@NotBlank String rev, @NotNull Long seq, @NotNull String content, String clientId) {
    }

    public record SaveResponse(boolean saved, String status, boolean conflict) {
    }

    @Schema(description = "지금 보고 있는 파일·줄 (팀원 위치 표시). docId 가 null 이면 코드 화면을 떠났어요")
    public record PresenceRequest(Long repoId, String branch, Long docId, String path, Integer line, Integer column) {
    }
}

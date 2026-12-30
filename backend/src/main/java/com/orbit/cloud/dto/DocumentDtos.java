package com.orbit.cloud.dto;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 개인 공간의 문서(.md) API 모양 */
public final class DocumentDtos {

    private DocumentDtos() {
    }

    public record DocumentRow(
            @Schema(description = "파일 id") long id,
            @Schema(example = "회의 메모.md") String name,
            @Schema(description = "폴더 id. 최상위면 null") Long folderId,
            String folderName, boolean fixedName,
            long sizeBytes,
            @Schema(description = "마지막으로 고친 때") OffsetDateTime updatedAt) {
    }

    /** @param next 다음 쪽을 부를 때 before 에 그대로 넣는 값. 마지막 쪽이면 null */
    public record DocumentPage(List<DocumentRow> items, String next) {
    }

    public record CreateDocumentRequest(
            @Schema(description = "폴더 id. 비우면 맨 위의 문서 폴더") Long folderId,
            @Schema(description = "true 면 folderId 와 관계없이 맨 위") boolean toRoot,
            @Schema(description = "제목. 비우면 '제목 없음'. .md 는 서버가 붙여요", example = "회의 메모")
            @Size(max = 250, message = "제목은 250자까지예요.") String name,
            @Schema(description = "첫 버전으로 남길 글 (UTF-8 512KB까지)") String text) {
    }

    /**
     * @param text     너무 커서 열 수 없으면 null
     * @param hash     내용의 SHA-256. 저장할 때 baseHash 로 그대로 보내요. 너무 커서 열 수 없으면 null
     * @param editable false 면 보기만. 까닭은 reason
     */
    public record DocumentText(
            long fileId, String name, Long folderId, boolean fixedName, long versionId, int versionNo,
            String text, String hash, boolean editable,
            @Schema(description = "editable 이 false 인 까닭: TOO_LARGE, NOT_UTF8, TRASHED, OLD_VERSION") String reason,
            @Schema(description = "이 버전을 마지막으로 저장한 때") OffsetDateTime savedAt) {
    }

    public record SaveDocumentRequest(
            @NotNull(message = "내용이 없어요.") String text,
            @Schema(description = "고치기 시작한 글의 hash. 지금 글과 다르면 409 DOC_CHANGED")
            @NotNull(message = "기준이 되는 hash 가 없어요.") String baseHash,
            @Schema(description = "true 면 이어 쓰던 버전을 바꾸지 않고 새 버전으로 남겨요 (되돌리기, 다른 창의 글 위에 저장)")
            boolean newVersion) {
    }

    public record SavedDocument(String hash, long versionId, int versionNo, OffsetDateTime savedAt) {
    }
}

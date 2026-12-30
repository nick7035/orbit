package com.orbit.cloud.dto;

import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.orbit.common.TeamLookup.UserBrief;

/** 팀 클라우드 API 의 요청·응답 모양 */
public final class CloudDtos {

    private CloudDtos() {
    }

    public record FolderDto(long id, Long parentId, String name, OffsetDateTime createdAt) {
    }

    public record CreateFolderRequest(
            @NotBlank(message = "폴더 이름을 입력해 주세요.") @Size(max = 100, message = "폴더 이름은 100자까지예요.") String name,
            Long parentId) {
    }

    /** name, parentId 중 바꿀 것만 보내요. 최상위로 옮길 때는 moveToRoot=true */
    public record UpdateFolderRequest(@Size(max = 100, message = "폴더 이름은 100자까지예요.") String name,
                                      Long parentId, Boolean moveToRoot) {
    }

    /** 폴더 안에 든 것 (자기 자신은 빼고) */
    public record FolderContentsDto(long fileCount, long folderCount, long sizeBytes) {
    }

    /** 휴지통의 맨 위 폴더. 수는 함께 지운 것만 */
    public record TrashFolderDto(long id, Long parentId, String name, OffsetDateTime deletedAt, long fileCount,
                                 long folderCount, long sizeBytes) {
    }

    /**
     * @param kind       화면 아이콘용 분류: IMAGE, VIDEO, AUDIO, PDF, TEXT, DOC, SHEET, SLIDE, ARCHIVE, OTHER
     * @param previewable 미리보기 가능 여부
     */
    public record FileDto(long id, Long folderId, String name, String kind, boolean previewable,
                          long sizeBytes, String mimeType, int versionNo, UserBrief uploadedBy,
                          OffsetDateTime createdAt, OffsetDateTime updatedAt, OffsetDateTime deletedAt,
                          FileAi ai) {
    }

    /**
     * AI 자료 요약 (세 줄 요약·태그). 요약한 적이 없으면 status 가 null 이에요.
     *
     * @param status PENDING·RUNNING(요약 중), DONE(완료), FAILED(실패), SKIPPED(요약하지 않는 형식), null(요청 안 함)
     * @param stale  true 면 예전 버전의 요약이에요 (새 버전을 아직 요약하지 않았어요)
     * @param error  FAILED·SKIPPED 일 때 이유, DONE 일 때 덧붙일 말 (앞부분만 읽었어요)
     * @param summarizable 요약하는 형식(확장자)인지. false 면 화면에서 요약 칸·버튼을 숨겨요
     */
    public record FileAi(String status, List<String> lines, List<String> tags, boolean stale, String error,
                         boolean summarizable) {

        public static final FileAi NONE = none(false);

        /** 요약한 적 없는 파일 */
        public static FileAi none(boolean summarizable) {
            return new FileAi(null, List.of(), List.of(), false, null, summarizable);
        }
    }

    public record VersionDto(long id, int versionNo, long sizeBytes, String mimeType, String kind, UserBrief uploadedBy,
                             OffsetDateTime createdAt) {
    }

    public record FileDetailDto(FileDto file, List<VersionDto> versions) {
    }

    /** name, folderId 중 바꿀 것만 보내요. 최상위로 옮길 때는 moveToRoot=true */
    public record UpdateFileRequest(@Size(max = 255, message = "파일 이름은 255자까지예요.") String name,
                                    Long folderId, boolean moveToRoot) {
    }

    /**
     * 복원할 때 바꿀 것 (모두 비워도 돼요 = 원래 폴더·원래 이름).
     * name: 같은 이름이 있을 때 바꿔서 복원할 이름. folderId / toRoot: 원래 폴더 대신 복원할 곳
     */
    public record RestoreFileRequest(@Size(max = 255, message = "파일 이름은 255자까지예요.") String name,
                                     Long folderId, boolean toRoot) {
        public static final RestoreFileRequest AS_IS = new RestoreFileRequest(null, null, false);
    }

    /** 업로드 결과. newVersion=true 면 같은 이름 파일의 새 버전으로 올라갔어요 */
    public record UploadResult(FileDto file, boolean newVersion) {
    }

    /** previewUrl: 미리보기할 수 없는 파일이면 null. 둘 다 expiresInSeconds 뒤에 만료돼요 */
    /**
     * previewStatus: PPT·워드·엑셀처럼 PDF 로 바꿔서 보여 주는 파일만 있어요.
     * READY(previewUrl 이 PDF), PENDING(바꾸는 중, 잠시 뒤 다시 물어보기), FAILED·UNAVAILABLE(previewError 를 보여 주기).
     * 다른 파일은 null 이에요
     */
    public record FileLinks(String downloadUrl, String previewUrl, long expiresInSeconds, String previewStatus,
                            String previewError) {
    }

    public record StorageUsage(long usedBytes, long fileCount, long trashedBytes) {
    }
}

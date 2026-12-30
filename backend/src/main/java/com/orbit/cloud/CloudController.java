package com.orbit.cloud;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.dto.CloudDtos.CreateFolderRequest;
import com.orbit.cloud.dto.CloudDtos.FileDetailDto;
import com.orbit.cloud.dto.CloudDtos.FileDto;
import com.orbit.cloud.dto.CloudDtos.FileLinks;
import com.orbit.cloud.dto.CloudDtos.FolderContentsDto;
import com.orbit.cloud.dto.CloudDtos.FolderDto;
import com.orbit.cloud.dto.CloudDtos.StorageUsage;
import com.orbit.cloud.dto.CloudDtos.TrashFolderDto;
import com.orbit.cloud.dto.CloudDtos.RestoreFileRequest;
import com.orbit.cloud.dto.CloudDtos.UpdateFileRequest;
import com.orbit.cloud.dto.CloudDtos.UpdateFolderRequest;
import com.orbit.cloud.dto.CloudDtos.UploadResult;
import com.orbit.common.auth.CurrentUser;

/** 팀 클라우드 API (업로드·다운로드·폴더·미리보기·휴지통) */
@RestController
@RequestMapping("/api")
public class CloudController {

    private static final Logger log = LoggerFactory.getLogger(CloudController.class);
    private final FolderZip zip;
    private final CloudService cloud;
    private final CurrentUser me;
    private final FolderTrash folderTrash;

    public CloudController(CloudService cloud, CurrentUser me, FolderZip zip, FolderTrash folderTrash) {
        this.folderTrash = folderTrash;
        this.zip = zip;
        this.cloud = cloud;
        this.me = me;
    }

    // ---------- 폴더

    @GetMapping("/teams/{teamId}/folders")
    public List<FolderDto> folders(@PathVariable long teamId) {
        return cloud.folders(teamId, me.id());
    }

    @PostMapping("/teams/{teamId}/folders")
    @ResponseStatus(HttpStatus.CREATED)
    public FolderDto createFolder(@PathVariable long teamId, @Valid @RequestBody CreateFolderRequest req) {
        return cloud.createFolder(teamId, me.id(), req.name(), req.parentId());
    }

    /** 이름 바꾸기·옮기기 */
    @PatchMapping("/folders/{folderId}")
    public FolderDto updateFolder(@PathVariable long folderId, @Valid @RequestBody UpdateFolderRequest req) {
        return cloud.updateFolder(folderId, me.id(), req);
    }

    /** 휴지통으로. withContents 가 아니면 빈 폴더만 */
    @DeleteMapping("/folders/{folderId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFolder(@PathVariable long folderId,
                             @RequestParam(defaultValue = "false") boolean withContents) {
        folderTrash.delete(folderId, me.id(), withContents);
    }

    @GetMapping("/folders/{folderId}/contents")
    public FolderContentsDto contents(@PathVariable long folderId) {
        return folderTrash.contents(folderId, me.id());
    }

    @PostMapping("/folders/{folderId}/restore")
    public FolderDto restoreFolder(@PathVariable long folderId) {
        return folderTrash.restore(folderId, me.id());
    }

    @GetMapping("/teams/{teamId}/trash/folders")
    public List<TrashFolderDto> trashFolders(@PathVariable long teamId) {
        return folderTrash.trashed(teamId, me.id());
    }

    @GetMapping("/folders/{folderId}/zip-link")
    public FolderZip.Link zipLink(@PathVariable long folderId) {
        return zip.link(folderId, me.id());
    }

    @GetMapping("/folders/zip")
    public void downloadZip(@RequestParam String token, HttpServletResponse response) throws IOException {
        zip.download(token, (path, name) -> sendZip(path, name, response));
    }

    private void sendZip(Path path, String name, HttpServletResponse response) throws IOException {
        long length = Files.size(path);
        try (var in = Files.newInputStream(path)) {
            response.setContentType("application/zip");
            response.setContentLengthLong(length);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(name, StandardCharsets.UTF_8).build().toString());
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
            in.transferTo(response.getOutputStream());
            response.flushBuffer();
        } catch (IOException e) {
            if (!response.isCommitted()) {
                response.reset();
                throw e;
            }
            log.debug("ZIP 을 보내는 중에 연결이 끊겼어요", e);
        }
    }

    // ---------- 파일

    /** folderId 가 없으면 최상위. q 를 주면 팀 전체에서 이름으로, tag 를 주면 팀 전체에서 AI 태그로 찾아요 */
    @GetMapping("/teams/{teamId}/files")
    public List<FileDto> files(@PathVariable long teamId, @RequestParam(required = false) Long folderId,
                               @RequestParam(required = false) String q,
                               @RequestParam(required = false) String tag) {
        return cloud.list(teamId, me.id(), folderId, q, tag);
    }

    /**
     * multipart/form-data: file (필수), folderId (선택).
     * fromChat=true (채팅방·회의 채팅 첨부): 제목이 아니라 내용으로 같은 파일인지 봐요. 자세한 규칙은 {@link CloudService#uploadFromChat}
     * fromTask=true (할 일 제출 첨부): 다른 사람의 같은 이름 파일을 덮지 않아요. {@link CloudService#uploadFromTask}
     */
    @PostMapping(path = "/teams/{teamId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public UploadResult upload(@PathVariable long teamId, @RequestPart("file") MultipartFile file,
                               @RequestParam(required = false) Long folderId,
                               @RequestParam(defaultValue = "false") boolean fromChat,
                               @RequestParam(defaultValue = "false") boolean fromTask) {
        if (fromTask) {
            return cloud.uploadFromTask(teamId, me.id(), folderId, file);
        }
        return fromChat ? cloud.uploadFromChat(teamId, me.id(), folderId, file)
                : cloud.upload(teamId, me.id(), folderId, file);
    }

    @GetMapping("/teams/{teamId}/trash")
    public List<FileDto> trash(@PathVariable long teamId) {
        return cloud.trash(teamId, me.id());
    }

    /**
     * 휴지통 비우기: 영구 삭제해요 (되돌릴 수 없어요). 지운 파일 수를 돌려줘요.
     * ids · folderIds 를 주면 (?ids=1,2&folderIds=3) 그것만, 둘 다 없으면 휴지통 전부. 빈 값(ids=)은 아무것도 안 지워요.
     * until 을 주면 그때까지 지운 것만 (화면에서 본 뒤 다시 지운 것은 남겨요)
     */
    @DeleteMapping("/teams/{teamId}/trash")
    public Map<String, Integer> emptyTrash(@PathVariable long teamId, @RequestParam(required = false) List<Long> ids,
                                           @RequestParam(required = false) List<Long> folderIds,
                                           @RequestParam(required = false)
                                           @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime until) {
        return Map.of("deleted", folderTrash.purge(teamId, me.id(), ids, folderIds, until));
    }

    @GetMapping("/teams/{teamId}/storage")
    public StorageUsage usage(@PathVariable long teamId) {
        return cloud.usage(teamId, me.id());
    }

    @GetMapping("/files/{fileId}")
    public FileDetailDto detail(@PathVariable long fileId) {
        return cloud.detail(fileId, me.id());
    }

    /** 이름 바꾸기·폴더 옮기기 */
    @PatchMapping("/files/{fileId}")
    public FileDto update(@PathVariable long fileId, @Valid @RequestBody UpdateFileRequest req) {
        return cloud.update(fileId, me.id(), req);
    }

    /** 휴지통으로 (30일 뒤 영구 삭제는 추후 스케줄러로) */
    @DeleteMapping("/files/{fileId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void trashFile(@PathVariable long fileId) {
        cloud.moveToTrash(fileId, me.id());
    }

    /** 복원. 본문 없이 보내면 원래 폴더·원래 이름으로, { name, folderId, toRoot } 로 다른 이름·다른 곳에 */
    @PostMapping("/files/{fileId}/restore")
    public FileDto restore(@PathVariable long fileId,
                           @Valid @RequestBody(required = false) RestoreFileRequest req) {
        return cloud.restore(fileId, me.id(), req == null ? RestoreFileRequest.AS_IS : req);
    }

    /** 다운로드·미리보기 주소 받기. versionId 가 없으면 최신 버전 */
    // ---------- 즐겨찾기 (회원마다 따로)

    @GetMapping("/teams/{teamId}/favorites")
    public List<FileDto> favorites(@PathVariable long teamId) {
        return cloud.favorites(teamId, me.id());
    }

    @PutMapping("/files/{fileId}/favorite")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addFavorite(@PathVariable long fileId) {
        cloud.setFavorite(fileId, me.id(), true);
    }

    @DeleteMapping("/files/{fileId}/favorite")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFavorite(@PathVariable long fileId) {
        cloud.setFavorite(fileId, me.id(), false);
    }

    @GetMapping("/files/{fileId}/links")
    public FileLinks links(@PathVariable long fileId, @RequestParam(required = false) Long versionId) {
        return cloud.links(fileId, me.id(), versionId);
    }

    /**
     * 실제 내용. 로그인 헤더 대신 /links 에서 받은 서명 토큰으로 열어요.
     * 동영상 앞뒤 이동(Range 요청)도 돼요.
     */
    @GetMapping("/files/content")
    public ResponseEntity<org.springframework.core.io.Resource> content(@RequestParam String token) {
        CloudService.Content c = cloud.content(token);
        ContentDisposition cd = (c.inline() ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(c.fileName(), java.nio.charset.StandardCharsets.UTF_8).build();
        ResponseEntity.BodyBuilder res = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
                // 예전에 저장된 이상한 값이어도 내려받을 수 있게
                .contentType(Objects.requireNonNullElse(FileTypes.parseMime(c.contentType()),
                        MediaType.APPLICATION_OCTET_STREAM));
        if (c.inline() && !c.contentType().equals("application/pdf")) {
            // 미리보기로 연 파일 안의 스크립트가 실행되지 않게 (PDF 는 브라우저 뷰어가 막혀서 제외)
            res.header("Content-Security-Policy", "sandbox; default-src 'none'; img-src 'self'; media-src 'self'");
        }
        return res.body(c.resource());
    }
}

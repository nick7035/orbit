package com.orbit.market.profile;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.profile.WorkDtos.Work;
import com.orbit.market.profile.WorkDtos.WorkForm;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/** 직접 등록 작업물 API (나를 어필하기: 노션·드라이브·GitHub 링크, PDF·이미지 파일) */
@Tag(name = "마켓 작업물", description = "Orbit 밖에서 한 작업을 링크·파일로 보여 주기 (인증 아님)")
@RestController
@RequestMapping("/api/market")
public class WorkController {

    private final WorkService service;

    public WorkController(WorkService service) {
        this.service = service;
    }

    @Operation(summary = "작업물 목록", description = "공개 프로필의 공개 작업물. 프로필을 고칠 수 있는 사람이면 비공개까지")
    @GetMapping("/profiles/{profileId}/works")
    public ApiResponse<List<Work>> list(@PathVariable long profileId, @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(service.list(profileId, userId));
    }

    @Operation(summary = "작업물 만들기", description = "링크 주소를 보고 종류(노션·드라이브·GitHub…)를 정해요")
    @PostMapping("/profiles/{profileId}/works")
    public ApiResponse<Work> create(@PathVariable long profileId, @Valid @RequestBody WorkForm form,
                                   @LoginUser Long userId) {
        return ApiResponse.ok(service.create(profileId, userId, form));
    }

    @Operation(summary = "작업물 고치기")
    @PutMapping("/works/{workId}")
    public ApiResponse<Work> update(@PathVariable long workId, @Valid @RequestBody WorkForm form,
                                   @LoginUser Long userId) {
        return ApiResponse.ok(service.update(workId, userId, form));
    }

    @Operation(summary = "작업물 지우기")
    @DeleteMapping("/works/{workId}")
    public ApiResponse<Void> delete(@PathVariable long workId, @LoginUser Long userId) {
        service.delete(workId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "작업물 파일 올리기", description = "파일당 20MB, 작업물 하나에 10개까지. 이미지·PDF 는 바로 보기")
    @PostMapping(path = "/works/{workId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Work> upload(@PathVariable long workId, @RequestPart("file") MultipartFile file,
                                   @LoginUser Long userId) {
        return ApiResponse.ok(service.addFile(workId, userId, file));
    }

    @Operation(summary = "작업물 파일 지우기")
    @DeleteMapping("/work-files/{fileId}")
    public ApiResponse<Work> deleteFile(@PathVariable long fileId, @LoginUser Long userId) {
        return ApiResponse.ok(service.deleteFile(fileId, userId));
    }

    @Operation(summary = "작업물 파일 열기", description = "목록이 준 서명 주소(10분)로 열어요. 로그인 없이 &lt;img&gt;·새 창에서 열려요")
    @GetMapping("/work-files/{fileId}/content")
    public ResponseEntity<Resource> content(@PathVariable long fileId, @RequestParam String token) {
        WorkService.Content c = service.content(fileId, token);
        boolean inline = c.inlineType() != null;
        ContentDisposition disposition = (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(c.name(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .contentType(inline ? MediaType.parseMediaType(c.inlineType()) : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                // 올린 사람이 만든 파일이라 이 페이지에서는 스크립트가 돌지 않게 막아요
                .header("Content-Security-Policy", "sandbox")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
                .body(c.resource());
    }
}

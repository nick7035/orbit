package com.orbit.community;

import java.time.Duration;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.community.CommunityDtos.Uploaded;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 사진", description = "레시피 사진 올리기·보기")
@RestController
@RequestMapping("/api/community/images")
public class CommunityImageController {

    private final CommunityImageService service;

    public CommunityImageController(CommunityImageService service) {
        this.service = service;
    }

    @Operation(summary = "사진 올리기", description = "PNG·JPG·GIF·WEBP, 5MB, 가로·세로 8192 까지. 돌려준 token 을 imageTokens 에 넣어요")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Uploaded> upload(@RequestPart(value = "file", required = false) MultipartFile file,
                                        @LoginUser Long userId) {
        return ApiResponse.ok(service.upload(userId, file));
    }

    @Operation(summary = "사진 보기", description = "로그인 없이. 설계도나 결과물에 붙은 사진만 열려요")
    @GetMapping("/{token}")
    public ResponseEntity<Resource> show(@PathVariable String token) {
        CommunityImageService.View view = service.view(token);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(view.mimeType()))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
                .body(view.content());
    }
}

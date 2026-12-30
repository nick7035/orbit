package com.orbit.user.avatar;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse;
import com.orbit.user.dto.UserResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "프로필 사진", description = "내 사진 올리기·기본 이미지·지우기")
@RestController
@RequestMapping("/api/users")
public class UserAvatarController {

    public record PresetRequest(String preset) {
    }

    private final UserAvatarService service;

    public UserAvatarController(UserAvatarService service) {
        this.service = service;
    }

    @Operation(summary = "프로필 사진 올리기", description = "PNG·JPG·WEBP, 1MB 까지, 가로·세로 4096 이하. 내 정보를 돌려줘요")
    @PostMapping(value = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<UserResponse> upload(@RequestPart(value = "file", required = false) MultipartFile file,
                                            @LoginUser Long userId) {
        return ApiResponse.ok(service.upload(userId, file));
    }

    @Operation(summary = "기본 이미지로 바꾸기", description = "preset: cat, dog, bear, rabbit, fox, penguin, panda, koala")
    @PutMapping("/me/avatar")
    public ApiResponse<UserResponse> preset(@RequestBody PresetRequest request, @LoginUser Long userId) {
        return ApiResponse.ok(service.usePreset(userId, request.preset()));
    }

    @Operation(summary = "프로필 사진 지우기", description = "지우면 이름 첫 글자가 보여요")
    @DeleteMapping("/me/avatar")
    public ApiResponse<UserResponse> remove(@LoginUser Long userId) {
        return ApiResponse.ok(service.remove(userId));
    }

    @Operation(summary = "프로필 사진 보기", description = "로그인 없이 (사진 주소가 무작위라 짐작할 수 없어요)")
    @GetMapping("/avatars/{token}")
    public ResponseEntity<Resource> show(@PathVariable String token) {
        UserAvatarRepository.Stored stored = service.find(token)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "사진을 찾을 수 없어요"));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.mimeType().toLowerCase(Locale.ROOT)))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate())
                .body(service.load(stored));
    }

    @Operation(summary = "나와 같은 팀 사람들의 프로필 사진", description = "나 + 지금 같은 팀 사람 중 사진이 있는 사람만")
    @GetMapping("/me/avatars")
    public ApiResponse<List<UserAvatarRepository.Entry>> shared(@LoginUser Long userId) {
        return ApiResponse.ok(service.shared(userId));
    }
}

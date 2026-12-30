package com.orbit.trip;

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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "여행 사진첩", description = "여행 팀 사진첩: 올리기·설명·찍은 날·지우기·대표 사진으로")
@RestController
public class TripPhotoController {

    private final TripPhotoService photos;
    private final TripReceiptService receipts;

    public TripPhotoController(TripPhotoService photos, TripReceiptService receipts) {
        this.photos = photos;
        this.receipts = receipts;
    }

    @Operation(summary = "영수증 읽기", description = "영수증 사진을 AI 가 읽어 지출 초안(날짜·내용·금액·항목)을 줘요. 사진은 저장하지 않아요")
    @PostMapping(value = "/api/teams/{teamId}/trip/expenses/receipt", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<TripReceiptService.Draft> receipt(@PathVariable long teamId,
                                                         @RequestPart("file") MultipartFile file,
                                                         @LoginUser long userId) {
        return ApiResponse.ok(receipts.read(teamId, userId, file));
    }

    @Operation(summary = "사진첩", description = "찍은 날 순서. ready=false 면 DB 업데이트(V60) 전이에요")
    @GetMapping("/api/teams/{teamId}/trip/photos")
    public ApiResponse<TripPhotoService.Album> album(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(photos.album(teamId, userId));
    }

    @Operation(summary = "사진 올리기", description = "팀원 누구나. 한 번에 20장, 한 장 10MB 까지, PNG·JPG·WEBP")
    @PostMapping(value = "/api/teams/{teamId}/trip/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<List<TripPhotoService.Photo>> upload(@PathVariable long teamId,
                                                            @RequestPart("files") List<MultipartFile> files,
                                                            @LoginUser long userId) {
        return ApiResponse.ok(photos.upload(teamId, userId, files));
    }

    @Operation(summary = "사진 설명·찍은 날 고치기", description = "올린 사람, 팀장·관리자")
    @PatchMapping("/api/teams/{teamId}/trip/photos/{photoId}")
    public ApiResponse<TripPhotoService.Photo> patch(@PathVariable long teamId, @PathVariable long photoId,
                                                     @RequestBody TripPhotoService.PhotoPatch req,
                                                     @LoginUser long userId) {
        return ApiResponse.ok(photos.patch(teamId, userId, photoId, req));
    }

    @Operation(summary = "사진 지우기", description = "올린 사람, 팀장·관리자")
    @DeleteMapping("/api/teams/{teamId}/trip/photos/{photoId}")
    public ApiResponse<Void> delete(@PathVariable long teamId, @PathVariable long photoId, @LoginUser long userId) {
        photos.delete(teamId, userId, photoId);
        return ApiResponse.ok();
    }

    @Operation(summary = "대표 사진으로", description = "팀장·관리자만. 사진 내용을 복사해서 대표 사진으로 써요")
    @PostMapping("/api/teams/{teamId}/trip/photos/{photoId}/cover")
    public ApiResponse<TripDtos.CoverResponse> useAsCover(@PathVariable long teamId, @PathVariable long photoId,
                                                          @LoginUser long userId) {
        return ApiResponse.ok(photos.useAsCover(teamId, userId, photoId));
    }

    @Operation(summary = "사진 보기", description = "로그인 없이 (주소가 무작위라 짐작할 수 없어요)")
    @GetMapping("/api/trip/photos/{token}")
    public ResponseEntity<Resource> photo(@PathVariable String token) {
        TripPhotoRepository.Photo photo = photos.byToken(token);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(photo.mimeType().toLowerCase(Locale.ROOT)))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePrivate())
                .body(photos.load(photo));
    }
}

package com.orbit.market.common;

import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ImageSniff;
import com.orbit.common.auth.LoginUser;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 마켓 사진 (V40 market_images): 프로필 사진, 의뢰 대표 사진, 서비스 썸네일.
 *
 * <p>올리면 {@code /api/market/images/{token}} 주소를 돌려주고, 화면은 그 주소를 각 칸(avatarUrl, coverUrl,
 * thumbnailUrl)에 넣어 저장해요. 마켓에 공개하는 사진이라 로그인 없이 보여요. token 은 무작위라 짐작할 수 없어요.
 * PNG·JPG·GIF·WEBP 만 받고, 파일 앞부분(매직 넘버)까지 확인해요. SVG 는 스크립트가 들어갈 수 있어서 받지 않아요.
 */
public final class MarketImages {

    private MarketImages() {
    }

    public static final String PREFIX = "/api/market/images/";
    private static final Pattern OUR_URL = Pattern.compile("^/api/market/images/[0-9a-f]{32}$");
    static final long MAX_BYTES = 5L * 1024 * 1024;

    /**
     * 사진 칸 검사: 비면 null, 우리 서버에 올린 사진 주소만 받아요 (다른 사이트 사진은 방문자 추적에 쓰일 수 있어서).
     *
     * @param what 오류 문구에 쓸 이름 (예: "프로필 사진")
     */
    public static String check(String url, String what) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String u = url.strip();
        if (!OUR_URL.matcher(u).matches()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, what + "은(는) 사진 올리기 버튼으로 올린 사진만 쓸 수 있어요");
        }
        return u;
    }

    public record Uploaded(String url) {
    }

    @Service
    public static class ImageService {

        private static final SecureRandom RANDOM = new SecureRandom();

        private final JdbcTemplate jdbc;
        private final StorageService storage;

        public ImageService(JdbcTemplate jdbc, StorageService storage) {
            this.jdbc = jdbc;
            this.storage = storage;
        }

        @Transactional
        public Uploaded upload(long userId, MultipartFile file) {
            if (file == null || file.isEmpty()) {
                throw bad("올릴 사진을 골라 주세요");
            }
            if (file.getSize() > MAX_BYTES) {
                throw bad("사진은 5MB 까지 올릴 수 있어요");
            }
            String mime;
            try (InputStream in = file.getInputStream()) {
                mime = ImageSniff.mime(ImageSniff.detect(in.readNBytes(32)));
            } catch (IOException e) {
                throw bad("사진을 읽지 못했어요. 다시 시도해 주세요");
            }
            if (mime == null) {
                throw bad("PNG·JPG·GIF·WEBP 사진만 올릴 수 있어요");
            }
            StorageService.StoredObject saved;
            try (InputStream in = file.getInputStream()) {
                saved = storage.save(in);
            } catch (IOException e) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "사진을 저장하지 못했어요. 다시 시도해 주세요");
            }
            byte[] b = new byte[16];
            RANDOM.nextBytes(b);
            String token = HexFormat.of().formatHex(b);
            jdbc.update("insert into market_images (token, uploaded_by, storage_key, mime_type, size_bytes) values (?, ?, ?, ?, ?)",
                    token, userId, saved.key(), mime, saved.sizeBytes());
            return new Uploaded(PREFIX + token);
        }

        public Optional<Image> find(String token) {
            if (token == null || !token.matches("[0-9a-f]{32}")) {
                return Optional.empty();
            }
            return jdbc.query("select storage_key, mime_type from market_images where token = ?",
                    (rs, i) -> new Image(rs.getString(1), rs.getString(2)), token).stream().findFirst();
        }

        public Resource load(Image img) {
            return storage.load(img.storageKey());
        }
    }

    public record Image(String storageKey, String mimeType) {
    }

    @Tag(name = "마켓 사진", description = "프로필 사진·의뢰 대표 사진·서비스 썸네일 올리기")
    @RestController
    @RequestMapping("/api/market/images")
    public static class ImageController {

        private final ImageService service;

        public ImageController(ImageService service) {
            this.service = service;
        }

        @Operation(summary = "사진 올리기", description = "PNG·JPG·GIF·WEBP, 5MB 까지. 돌려준 url 을 avatarUrl·coverUrl·thumbnailUrl 에 넣어 저장해요")
        @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        public ApiResponse<Uploaded> upload(@RequestPart("file") MultipartFile file, @LoginUser Long userId) {
            return ApiResponse.ok(service.upload(userId, file));
        }

        @Operation(summary = "사진 보기", description = "로그인 없이 (마켓 공개용 사진)")
        @GetMapping("/{token}")
        public ResponseEntity<Resource> show(@PathVariable String token) {
            Image img = service.find(token).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "사진을 찾을 수 없어요"));
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(img.mimeType().toLowerCase(Locale.ROOT)))
                    .header("X-Content-Type-Options", "nosniff")
                    .header("Content-Security-Policy", "sandbox")
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                    .cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(7)).cachePublic())
                    .body(service.load(img));
        }
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}

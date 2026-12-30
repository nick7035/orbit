package com.orbit.community;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.ImageMetadata;
import com.orbit.common.ImageSniff;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.Uploaded;
import com.orbit.community.CommunityLimits.Action;
import com.orbit.community.RecipeRepository.Lock;

/** 설계도 사진 · 결과물 사진 올리기와 보기. 올릴 때 찍은 위치 같은 부가 정보를 지워요 */
@Service
public class CommunityImageService {

    static final int MAX_BYTES = 5 * 1024 * 1024;
    static final int MAX_SIDE = 8192;
    private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{32}");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 사진 보기의 재료 */
    public record View(Resource content, String mimeType) {
    }

    private record Picture(byte[] bytes, String mime) {
    }

    private final ImageRepository images;
    private final ResultImageRepository resultImages;
    private final RecipeRepository recipes;
    private final CommunityLimits limits;
    private final StorageService storage;
    private final TransactionTemplate tx;

    public CommunityImageService(ImageRepository images, ResultImageRepository resultImages, RecipeRepository recipes,
                                 CommunityLimits limits, StorageService storage, TransactionTemplate tx) {
        this.images = images;
        this.resultImages = resultImages;
        this.recipes = recipes;
        this.limits = limits;
        this.storage = storage;
        this.tx = tx;
    }

    /** 설계도에 붙일 사진 */
    public Uploaded upload(long userId, MultipartFile file) {
        return upload(userId, file, false);
    }

    /** 결과물("이 설계도로 만들었어요")에 붙일 사진 */
    public Uploaded uploadForResult(long userId, MultipartFile file) {
        return upload(userId, file, true);
    }

    private Uploaded upload(long userId, MultipartFile file, boolean forResult) {
        if (file == null || file.isEmpty()) {
            throw bad("올릴 사진을 골라 주세요");
        }
        // 사진만 파일을 읽기 전에 세요
        limits.count(Action.IMAGE, userId);
        Picture picture = checked(file);
        byte[] raw = new byte[16];
        RANDOM.nextBytes(raw);
        String token = HexFormat.of().formatHex(raw);
        tx.executeWithoutResult(status -> {
            StorageService.StoredObject saved;
            try {
                saved = storage.save(new ByteArrayInputStream(picture.bytes()));
            } catch (UncheckedIOException e) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "사진을 저장하지 못했어요. 다시 시도해 주세요");
            }
            // 이 뒤에 저장이 실패하면 방금 저장한 파일을 지워요
            AfterCommit.onRollback(() -> storage.deleteQuietly(saved.key()));
            List<String> old;
            if (forResult) {
                resultImages.insert(token, userId, saved.key(), picture.mime(), saved.sizeBytes());
                old = resultImages.removeUnused(userId);
            } else {
                images.insert(token, userId, saved.key(), picture.mime(), saved.sizeBytes());
                old = images.removeUnused(userId);
            }
            AfterCommit.run(() -> old.forEach(storage::deleteQuietly));
        });
        return new Uploaded(token);
    }

    private static Picture checked(MultipartFile file) {
        byte[] original;
        try (InputStream in = file.getInputStream()) {
            original = in.readNBytes(MAX_BYTES + 1);
        } catch (IOException | UncheckedIOException e) {
            throw bad("사진을 읽지 못했어요. 다시 시도해 주세요");
        }
        if (original.length > MAX_BYTES) {
            throw bad("사진은 5MB 까지 올릴 수 있어요");
        }
        String kind = ImageSniff.detect(original);
        if (kind == null) {
            throw bad("PNG·JPG·GIF·WEBP 사진만 올릴 수 있어요");
        }
        boolean gif = ImageSniff.GIF.equals(kind);
        int[] size = gif ? gifSize(original) : ImageSniff.size(original, kind);
        if (size == null) {
            throw bad("사진의 크기를 읽을 수 없어요. 다른 사진을 골라 주세요");
        }
        if (size[0] > MAX_SIDE || size[1] > MAX_SIDE) {
            throw bad("사진이 너무 커요 (가로·세로 " + MAX_SIDE + "픽셀까지)");
        }
        // GIF 는 지울 수 있는 도구가 없어서 그대로 저장해요
        byte[] bytes = gif ? original : ImageMetadata.strip(original, kind);
        if (bytes == null) {
            throw bad("사진을 읽지 못했어요. 다른 사진을 골라 주세요");
        }
        return new Picture(bytes, ImageSniff.mime(kind));
    }

    /** GIF 머리의 6~9번째 바이트 (리틀 엔디언). 10바이트보다 짧거나 0 이면 null */
    private static int[] gifSize(byte[] b) {
        if (b.length < 10) {
            return null;
        }
        int width = (b[6] & 0xff) | (b[7] & 0xff) << 8;
        int height = (b[8] & 0xff) | (b[9] & 0xff) << 8;
        return width == 0 || height == 0 ? null : new int[] {width, height};
    }

    /** 설계도나 결과물에 붙은 사진만 열려요. img 태그는 출입증을 못 보내서, 숨긴 글의 사진은 쓴 사람에게도 안 열려요 */
    public View view(String token) {
        if (!TOKEN.matcher(token).matches()) {
            throw notFound();
        }
        var ofRecipe = images.find(token);
        if (ofRecipe.isPresent()) {
            var stored = ofRecipe.get();
            if (stored.recipeId() == null) {
                throw notFound();
            }
            return open(stored.recipeId(), stored.storageKey(), stored.mimeType());
        }
        var stored = resultImages.findShown(token).orElseThrow(CommunityImageService::notFound);
        return open(stored.recipeId(), stored.storageKey(), stored.mimeType());
    }

    /** 설계도가 누구에게나 보일 때만 */
    private View open(long recipeId, String storageKey, String mimeType) {
        if (recipes.visible(recipeId, null, Lock.NONE).isEmpty()) {
            throw notFound();
        }
        return new View(storage.load(storageKey), mimeType);
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, "사진을 찾을 수 없어요");
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}

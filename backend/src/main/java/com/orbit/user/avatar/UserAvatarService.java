package com.orbit.user.avatar;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.ImageMetadata;
import com.orbit.common.ImageSniff;
import com.orbit.common.SlidingWindow;
import com.orbit.common.auth.ActiveUsers;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.User;
import com.orbit.user.UserRepository;
import com.orbit.user.UserService;
import com.orbit.user.dto.UserResponse;

/**
 * 프로필 사진 올리기·기본 이미지로 바꾸기·지우기.
 * 바이트 검사는 트랜잭션 밖에서 끝내고, 트랜잭션은 항상 User 행 잠금부터 시작해요 (같은 사람이 동시에 올려도 교착이 없게).
 * 이미 열린 트랜잭션 안에서 부르지 마세요.
 */
@Service
public class UserAvatarService {

    static final int MAX_BYTES = 1024 * 1024;
    static final int MAX_SIDE = 4096;
    private static final int UPLOADS_PER_WINDOW = 20;
    private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{32}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository users;
    private final UserService userService;
    private final UserAvatarRepository avatars;
    private final StorageService storage;
    private final TransactionTemplate tx;
    private final ActiveUsers activeUsers;
    private final SlidingWindow uploads = new SlidingWindow(Duration.ofMinutes(10));

    public UserAvatarService(UserRepository users, UserService userService, UserAvatarRepository avatars,
                             StorageService storage, TransactionTemplate tx, ActiveUsers activeUsers) {
        this.activeUsers = activeUsers;
        this.users = users;
        this.userService = userService;
        this.avatars = avatars;
        this.storage = storage;
        this.tx = tx;
    }

    /** 검사를 마치고 부가 정보를 뺀, 저장해도 되는 사진 */
    public record Picture(byte[] bytes, String mime) {
    }

    /**
     * 올린 사진을 검사해요 (계정 사진·프로젝트 사진이 같이 써요. 횟수 제한도 합쳐서 세요).
     *
     * @param ready 사진을 담을 표가 있는지
     */
    public Picture checkedPicture(long userId, MultipartFile file, boolean ready) {
        if (file == null || file.isEmpty()) {
            throw bad("올릴 사진을 골라 주세요");
        }
        if (!ready) {
            throw bad("사진 올리기는 아직 준비 중이에요");
        }
        // 횟수 제한은 큰 파일을 읽기 전에 먼저 세요
        if (!uploads.tryAcquire("u" + userId, UPLOADS_PER_WINDOW)) {
            throw bad("잠시 뒤에 다시 올려 주세요");
        }
        byte[] original;
        try (InputStream in = file.getInputStream()) {
            original = in.readNBytes(MAX_BYTES + 1);
        } catch (IOException | UncheckedIOException e) {
            throw bad("사진을 읽지 못했어요. 다시 시도해 주세요");
        }
        if (original.length == 0) {
            throw bad("올릴 사진을 골라 주세요");
        }
        if (original.length > MAX_BYTES) {
            throw bad("사진은 1MB 까지 올릴 수 있어요");
        }
        String kind = ImageSniff.detect(original);
        if (!ImageSniff.PNG.equals(kind) && !ImageSniff.JPEG.equals(kind) && !ImageSniff.WEBP.equals(kind)) {
            throw bad("PNG·JPG·WEBP 사진만 올릴 수 있어요");
        }
        int[] size = ImageSniff.size(original, kind);
        if (size == null) {
            throw bad("사진의 크기를 읽을 수 없어요. 다른 사진을 골라 주세요");
        }
        if (size[0] > MAX_SIDE || size[1] > MAX_SIDE) {
            throw bad("사진이 너무 커요 (가로·세로 " + MAX_SIDE + "픽셀까지)");
        }
        if (ImageSniff.isAnimatedWebp(original) || ImageMetadata.isAnimatedPng(original)) {
            throw bad("움직이는 사진은 올릴 수 없어요");
        }
        // 찍은 위치(GPS) 같은 부가 정보는 빼고 저장해요. 프로필 사진은 누구나 보니까요 (검수 L-3)
        byte[] bytes = ImageMetadata.strip(original, kind);
        if (bytes == null) {
            throw bad("사진을 읽지 못했어요. 다른 사진을 골라 주세요");
        }

        return new Picture(bytes, ImageSniff.mime(kind));
    }

    /** 사진 주소에 쓰는 무작위 32자 */
    public static String newToken() {
        byte[] raw = new byte[16];
        RANDOM.nextBytes(raw);
        return HexFormat.of().formatHex(raw);
    }

    /** 사진 올리기 */
    public UserResponse upload(long userId, MultipartFile file) {
        Picture picture = checkedPicture(userId, file, avatars.ready());
        String token = newToken();
        return tx.execute(status -> {
            User user = lock(userId);
            StorageService.StoredObject saved;
            try {
                saved = storage.save(new ByteArrayInputStream(picture.bytes()));
            } catch (UncheckedIOException e) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "사진을 저장하지 못했어요. 다시 시도해 주세요");
            }
            // 이 뒤에 무엇이 실패해 롤백되든 방금 저장한 내용은 지워요
            AfterCommit.onRollback(() -> storage.deleteQuietly(saved.key()));
            List<String> old = avatars.deleteOf(userId);
            avatars.insert(token, userId, saved.key(), picture.mime(), saved.sizeBytes());
            user.changeAvatar(UserAvatars.UPLOAD_PREFIX + token);
            users.flush();
            AfterCommit.run(() -> old.forEach(storage::deleteQuietly));
            return userService.myResponse(user);
        });
    }

    /** 기본 이미지로 바꾸기 */
    public UserResponse usePreset(long userId, String preset) {
        if (preset == null || !UserAvatars.PRESETS.contains(preset)) {
            throw bad("고를 수 없는 기본 이미지예요");
        }
        return replace(userId, UserAvatars.presetUrl(preset));
    }

    /** 지우기 (이름 첫 글자가 보여요) */
    public UserResponse remove(long userId) {
        return replace(userId, null);
    }

    private UserResponse replace(long userId, String url) {
        return tx.execute(status -> {
            User user = lock(userId);
            List<String> old = avatars.ready() ? avatars.deleteOf(userId) : List.of();
            user.changeAvatar(url);
            users.flush();
            AfterCommit.run(() -> old.forEach(storage::deleteQuietly));
            return userService.myResponse(user);
        });
    }

    /** 회원 행을 잠가요. 방금 탈퇴했으면 지운 사진이 다시 생기지 않게 401 */
    private User lock(long userId) {
        activeUsers.lock(userId);
        return users.lockById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }

    public Optional<UserAvatarRepository.Stored> find(String token) {
        if (token == null || !TOKEN.matcher(token).matches()) {
            return Optional.empty();
        }
        Optional<UserAvatarRepository.Stored> mine = avatars.ready() ? avatars.find(token) : Optional.empty();
        // 계정 사진에 없으면 프로젝트에 올린 사진에서 찾아요 (주소 모양이 같아요)
        return mine.isPresent() ? mine : avatars.findOfTeamProfile(token);
    }

    public Resource load(UserAvatarRepository.Stored stored) {
        return storage.load(stored.storageKey());
    }

    public List<UserAvatarRepository.Entry> shared(long userId) {
        return avatars.sharedWith(userId);
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}

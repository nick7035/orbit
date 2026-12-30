package com.orbit.team;

import java.io.ByteArrayInputStream;
import java.io.UncheckedIOException;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.avatar.UserAvatarRepository;
import com.orbit.user.avatar.UserAvatarService;
import com.orbit.user.avatar.UserAvatars;

/**
 * 프로젝트 안에서의 내 이름·사진. 내 것만 바꿀 수 있어요.
 * 바꾸는 트랜잭션은 항상 내 팀원 행 잠금부터 시작해요. 이미 열린 트랜잭션 안에서 부르지 마세요.
 */
@Service
public class TeamProfileService {

    static final int MAX_NAME = 50;

    /** displayName·avatarUrl: 이 프로젝트에서 따로 정한 값 (안 정했으면 null). account*: 계정의 이름·사진 */
    public record ProfileResponse(String displayName, String avatarUrl, String accountName, String accountAvatarUrl) {
    }

    private final TeamLookup teams;
    private final TeamRepository teamRepository;
    private final TeamProfileRepository profiles;
    private final UserAvatarService userAvatars;
    private final StorageService storage;
    private final TransactionTemplate tx;

    public TeamProfileService(TeamLookup teams, TeamRepository teamRepository, TeamProfileRepository profiles,
                              UserAvatarService userAvatars, StorageService storage, TransactionTemplate tx) {
        this.teams = teams;
        this.teamRepository = teamRepository;
        this.profiles = profiles;
        this.userAvatars = userAvatars;
        this.storage = storage;
        this.tx = tx;
    }

    public ProfileResponse get(long teamId, long userId) {
        teams.requireMember(teamId, userId);
        return response(teamId, userId);
    }

    /** 표시 이름 바꾸기. 비우면 계정 이름이 보여요 */
    public ProfileResponse rename(long teamId, long userId, String displayName) {
        teams.requireMember(teamId, userId);
        String name = cleanName(displayName);
        requireReady();
        return tx.execute(status -> {
            teamRepository.lockMember(teamId, userId);
            profiles.saveName(teamId, userId, name);
            return response(teamId, userId);
        });
    }

    /** 이 프로젝트에서 쓸 사진 올리기 */
    public ProfileResponse upload(long teamId, long userId, MultipartFile file) {
        teams.requireMember(teamId, userId);
        // 바이트 검사는 트랜잭션 밖에서 끝내요
        UserAvatarService.Picture picture = userAvatars.checkedPicture(userId, file, profiles.ready());
        String token = UserAvatarService.newToken();
        return replaceAvatar(teamId, userId, () -> {
            StorageService.StoredObject saved;
            try {
                saved = storage.save(new ByteArrayInputStream(picture.bytes()));
            } catch (UncheckedIOException e) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "사진을 저장하지 못했어요. 다시 시도해 주세요");
            }
            // 이 뒤에 무엇이 실패해 롤백되든 방금 저장한 내용은 지워요
            AfterCommit.onRollback(() -> storage.deleteQuietly(saved.key()));
            profiles.saveAvatar(teamId, userId, UserAvatars.UPLOAD_PREFIX + token, token, saved.key(), picture.mime());
        });
    }

    /** 기본 그림으로 바꾸기 */
    public ProfileResponse usePreset(long teamId, long userId, String preset) {
        teams.requireMember(teamId, userId);
        if (preset == null || !UserAvatars.PRESETS.contains(preset)) {
            throw bad("고를 수 없는 기본 이미지예요");
        }
        requireReady();
        return replaceAvatar(teamId, userId,
                () -> profiles.saveAvatar(teamId, userId, UserAvatars.presetUrl(preset), null, null, null));
    }

    /** 지우기 (계정 사진으로 돌아가요) */
    public ProfileResponse removeAvatar(long teamId, long userId) {
        teams.requireMember(teamId, userId);
        requireReady();
        return replaceAvatar(teamId, userId, () -> profiles.saveAvatar(teamId, userId, null, null, null, null));
    }

    /** 이 프로젝트에서 보일 사진 목록 (팀원만) */
    public List<UserAvatarRepository.Entry> avatars(long teamId, long userId) {
        teams.requireMember(teamId, userId);
        return profiles.avatars(teamId);
    }

    /** 팀원 행을 잠그고 사진을 바꾼 뒤, 예전 파일은 저장이 끝난 다음에 지워요 */
    private ProfileResponse replaceAvatar(long teamId, long userId, Runnable change) {
        return tx.execute(status -> {
            teamRepository.lockMember(teamId, userId);
            List<String> old = profiles.storageKeys(teamId, userId);
            change.run();
            AfterCommit.run(() -> old.forEach(storage::deleteQuietly));
            return response(teamId, userId);
        });
    }

    private ProfileResponse response(long teamId, long userId) {
        TeamProfileRepository.Account account = profiles.account(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        TeamProfileRepository.Profile mine = profiles.find(teamId, userId)
                .orElse(new TeamProfileRepository.Profile(null, null));
        return new ProfileResponse(mine.displayName(), UserAvatars.shown(mine.avatarUrl()), account.name(),
                UserAvatars.shown(account.avatarUrl()));
    }

    /** 제어 문자(줄바꿈·탭 등)를 빼고 앞뒤 공백을 지워요. 남는 게 없으면 null */
    static String cleanName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.replaceAll("\\p{Cc}", "").strip();
        if (name.isEmpty()) {
            return null;
        }
        // DB 의 varchar(50) 처럼 글자(코드 포인트) 수로 세요
        if (name.codePointCount(0, name.length()) > MAX_NAME) {
            throw bad("표시 이름은 " + MAX_NAME + "자까지예요");
        }
        return name;
    }

    private void requireReady() {
        if (!profiles.ready()) {
            throw bad("프로젝트 프로필은 아직 준비 중이에요");
        }
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}

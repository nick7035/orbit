package com.orbit.community;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.CardPage;
import com.orbit.community.CommunityDtos.Me;
import com.orbit.community.CommunityDtos.Profile;
import com.orbit.community.CommunityDtos.ProfileResults;
import com.orbit.community.CommunityLimits.Action;

@Service("communityProfileService")
public class ProfileService {

    private static final Pattern NICKNAME = Pattern.compile("[가-힣A-Za-z0-9._-]{2,20}");
    /** 맥에서 쓴 한글은 자모가 나뉘어 길어져요. 2~20자는 합친 뒤에 봐요 */
    private static final int MAX_RAW = 200;

    /** 운영자 계정의 고정 닉네임. 닉네임은 겹칠 수 없어서 운영자가 여럿이면 운영자2, 운영자3 … 이 돼요 */
    private static final String ADMIN_NICKNAME = "운영자";
    private static final Pattern ADMIN_NICKNAMES = Pattern.compile(ADMIN_NICKNAME + "[0-9]*");

    private static final List<String> AVATARS = List.of(
            "alien-mint", "alien-lavender", "alien-coral", "alien-sky",
            "alien-pink", "alien-sun", "alien-gray", "alien-teal",
            "astro-white", "astro-orange", "astro-mint", "astro-pink",
            "astro-yellow", "astro-navy", "astro-red", "astro-visor");

    private final TransactionTemplate tx;
    private final RecipeRepository recipes;
    private final ProfileRepository profiles;
    private final CommunityLimits limits;
    private final CommunityAdmins admins;

    public ProfileService(ProfileRepository profiles, CommunityLimits limits, CommunityAdmins admins,
                          RecipeRepository recipes, TransactionTemplate tx) {
        this.tx = tx;
        this.recipes = recipes;
        this.admins = admins;
        this.profiles = profiles;
        this.limits = limits;
    }

    public Me me(long userId) {
        boolean admin = fixAdminNickname(userId);
        var author = profiles.author(userId);
        return new Me(author.nickname(), author.avatar(), admin);
    }

    /** 운영자면 닉네임을 "운영자"로 맞추고 true. 이미 맞으면 아무것도 바꾸지 않아요. 트랜잭션 밖에서 불러요 */
    private boolean fixAdminNickname(long userId) {
        if (!admins.isAdmin(userId)) {
            return false;
        }
        for (int n = 1; !profiles.nickname(userId).filter(s -> ADMIN_NICKNAMES.matcher(s).matches()).isPresent(); n++) {
            String name = n == 1 ? ADMIN_NICKNAME : ADMIN_NICKNAME + n;
            if (profiles.takenByOther(name, userId)) {
                continue;
            }
            try {
                tx.executeWithoutResult(status -> {
                    lockActive(userId);
                    profiles.save(userId, name);
                });
            } catch (DuplicateKeyException e) {
                // 그 사이 다른 운영자가 먼저 가져갔어요. 다음 번호로 가요
            }
        }
        return true;
    }

    /** 없거나 탈퇴했으면 404 */
    ProfileRepository.Owner find(String raw) {
        if (raw == null || raw.length() > MAX_RAW || !Checks.storable(raw)) {
            throw missing();
        }
        String name = Normalizer.normalize(raw, Normalizer.Form.NFC);
        if (!NICKNAME.matcher(name).matches()) {
            throw missing();
        }
        return profiles.find(name).orElseThrow(ProfileService::missing);
    }

    static BusinessException missing() {
        return new BusinessException(ErrorCode.NOT_FOUND, "없는 프로필이에요");
    }

    public Profile profile(String nickname, Long viewer) {
        return profiles.profile(find(nickname), viewer);
    }

    public CardPage recipes(String nickname, Long viewer, String sort, int page) {
        checkPage(page);
        var found = recipes.byAuthor(find(nickname).id(), viewer, sort, page);
        return new CardPage(found.items(), found.hasNext());
    }

    public ProfileResults results(String nickname, int page) {
        checkPage(page);
        return profiles.results(find(nickname).id(), page);
    }

    private static void checkPage(int page) {
        if (page < 0 || page > 10000) {
            throw CommunityException.invalid("page", "0에서 10000 사이여야 해요");
        }
    }

    /** 회원 행을 잠그고 탈퇴를 다시 봐요. 로그인 확인 뒤에 탈퇴가 끝났으면 401. 부르는 쪽 트랜잭션 안에서만 불러요 */
    void lockActive(long userId) {
        if (!profiles.lockActive(userId)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }

    public Me setAvatar(long userId, String avatar) {
        if (avatar != null && !AVATARS.contains(avatar)) {
            throw CommunityException.invalid("avatar", "고를 수 없는 캐릭터예요");
        }
        limits.count(Action.AVATAR, userId);
        fixAdminNickname(userId);
        return tx.execute(status -> {
            lockActive(userId);
            String nickname = profiles.saveAvatar(userId, avatar)
                    .orElseThrow(() -> new BusinessException(ErrorCode.COMMUNITY_NICKNAME_REQUIRED));
            return new Me(nickname, avatar, admins.isAdmin(userId));
        });
    }

    /** 올리기·질문에는 닉네임이 있어야 해요. 운영자는 고정 닉네임이 바로 붙어요 */
    void requireNickname(long userId) {
        if (!fixAdminNickname(userId) && profiles.nickname(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.COMMUNITY_NICKNAME_REQUIRED);
        }
    }

    /** 운영자 계정은 무엇을 보내도 고정 닉네임 그대로예요 */
    public Me setNickname(long userId, String raw) {
        if (admins.isAdmin(userId)) {
            return me(userId);
        }
        Checks c = new Checks();
        c.text("nickname", raw, MAX_RAW);
        c.throwIfAny();
        if (raw != null) {
            RecipeService.blockSecrets(List.of(new SecretScan.Text("nickname", raw)));
        }
        String nickname = raw == null ? "" : Normalizer.normalize(raw.strip(), Normalizer.Form.NFC);
        if (!NICKNAME.matcher(nickname).matches()) {
            throw CommunityException.invalid("nickname", "2~20자의 한글·영어·숫자와 . _ - 만 쓸 수 있어요");
        }
        if (reserved(nickname)) {
            throw CommunityException.invalid("nickname", "쓸 수 없는 이름이에요");
        }
        if (profiles.takenByOther(nickname, userId)) {
            throw new BusinessException(ErrorCode.COMMUNITY_NICKNAME_TAKEN);
        }
        limits.count(Action.NICKNAME, userId);
        try {
            return tx.execute(status -> {
                lockActive(userId);
                return new Me(nickname, profiles.save(userId, nickname), false);
            });
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMUNITY_NICKNAME_TAKEN);
        }
    }

    /** 대소문자와 . _ - 를 무시하고 견줘요 */
    private static boolean reserved(String nickname) {
        String s = nickname.toLowerCase(Locale.ROOT).replaceAll("[._-]", "");
        return s.startsWith("탈퇴회원") || s.equals("admin") || s.equals("orbit") || s.contains("운영자") || s.contains("관리자");
    }
}

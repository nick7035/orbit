package com.orbit.community;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.Following;
import com.orbit.community.CommunityDtos.FollowingPage;
import com.orbit.community.CommunityDtos.MemberFollow;

/**
 * 사람 팔로우. 설계도 발사(FollowService)와는 다른 기능이에요. 설계: docs/커뮤니티-팔로우-설계.md
 * 누가 팔로우했는지는 팔로우받은 사람에게도 안 보여 주고 수만 알려 줘요.
 */
@Service
public class MemberFollowService {

    private final MemberFollowRepository follows;
    private final ProfileService profiles;
    private final ProfileRepository members;
    private final CommunityNotificationRepository notifications;
    private final TransactionTemplate tx;

    public MemberFollowService(MemberFollowRepository follows, ProfileService profiles, ProfileRepository members,
                               CommunityNotificationRepository notifications, TransactionTemplate tx) {
        this.follows = follows;
        this.profiles = profiles;
        this.members = members;
        this.notifications = notifications;
        this.tx = tx;
    }

    /** 이미 팔로우했어도 그대로 성공이에요 */
    public MemberFollow follow(long userId, String nickname) {
        long targetId = profiles.find(nickname).id();
        if (targetId == userId) {
            throw CommunityException.invalid("nickname", "나는 팔로우할 수 없어요");
        }
        return tx.execute(status -> {
            // 두 회원 행을 번호 순으로 잠근 다음 문장에서 탈퇴를 봐야, 탈퇴와 겹쳐도 탈퇴한 회원의 팔로우가 안 남아요
            notifications.lockUsers(userId, targetId);
            if (!members.lockActive(userId)) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED);
            }
            if (!members.lockActive(targetId)) {
                throw ProfileService.missing();
            }
            follows.add(userId, targetId);
            return new MemberFollow(true, follows.count(targetId), follows.id(userId, targetId).orElse(null));
        });
    }

    /**
     * 팔로우하지 않았어도 그대로 성공이에요. 이미 받은 알림은 남아요.
     * followId(화면이 받아 둔 팔로우 번호)가 있으면 그 번호로 취소해요. 닉네임은 바뀌거나 다른 사람이 가져갈 수 있어서,
     * 닉네임으로 찾으면 엉뚱한 사람의 팔로우가 취소될 수 있어요.
     */
    public MemberFollow unfollow(long userId, String nickname, Long followId) {
        if (followId != null) {
            Optional<Long> left = follows.removeById(userId, followId);
            if (left.isPresent()) {
                return new MemberFollow(false, follows.count(left.get()), null);
            }
        }
        long targetId = profiles.find(nickname).id();
        if (followId == null) {
            follows.remove(userId, targetId);
        } else if (follows.id(userId, targetId).isPresent()) {
            // 그 번호는 이미 취소했는데 지금 이 이름의 사람은 팔로우 중이에요. 누구인지 알 수 없어 지우지 않아요
            throw new BusinessException(ErrorCode.COMMUNITY_EDIT_CONFLICT, "그 사이 팔로우가 바뀌었어요. 새로고침하고 다시 눌러 주세요");
        }
        return new MemberFollow(false, follows.count(targetId), null);
    }

    /** before: 앞에서 받은 마지막 팔로우 번호. 목록에서 취소해도 다음 쪽에서 빠지는 사람이 없게 쪽 번호를 안 써요 */
    public FollowingPage following(long userId, Long before) {
        if (before != null && before < 1) {
            throw CommunityException.invalid("before", "1 이상이어야 해요");
        }
        List<Following> rows = follows.following(userId, before);
        int size = MemberFollowRepository.PAGE_SIZE;
        return new FollowingPage(rows.stream().limit(size).toList(), rows.size() > size);
    }
}

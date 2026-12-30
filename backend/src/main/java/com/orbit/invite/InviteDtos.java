package com.orbit.invite;

import java.time.OffsetDateTime;

public final class InviteDtos {

    private InviteDtos() {
    }

    /**
     * 가입 주소(/join/{slug})로 들어왔을 때 보여 줄 정보. 로그인 안 해도 볼 수 있어요.
     *
     * membership:
     *   GUEST   로그인 안 함
     *   NONE    로그인했고 아직 팀원도, 신청 중도 아님 → 가입 신청 버튼
     *   PENDING 이미 가입 신청을 보내고 기다리는 중
     *   MEMBER  이미 팀원 (teamId 를 같이 줘서 "팀으로 이동" 가능)
     *
     * archived: 보관한 팀. 새 가입 신청을 받지 않아요
     */
    public record JoinPreviewResponse(String teamName, String teamImageUrl, String teamIntro, long memberCount,
                                      Membership membership, Long teamId, boolean archived) {
    }

    public enum Membership { GUEST, NONE, PENDING, MEMBER }

    /** 가입 신청 하나 (관리 화면용) */
    public record JoinRequestResponse(Long id, Long userId, String userName, String userEmail, String userAvatarUrl,
                                      String inviterName, TeamJoinRequest.Status status, OffsetDateTime createdAt) {
    }

    /** 가입 신청을 보낸 결과 */
    public record JoinRequestCreatedResponse(Long requestId, String teamName) {
    }
}

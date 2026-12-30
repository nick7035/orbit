package com.orbit.invite;

import java.time.OffsetDateTime;

import com.orbit.invite.InviteDtos.Membership;

public final class TeamJoinQrDtos {

    private TeamJoinQrDtos() {
    }

    /** 새로 만든 QR. 토큰은 이 응답에서 한 번만 나가요 */
    public record CreatedResponse(String token, long expiresInSeconds, OffsetDateTime createdAt) {
        @Override
        public String toString() {
            return "CreatedResponse[createdAt=" + createdAt + "]"; // 토큰이 로그에 찍히지 않게
        }
    }

    /** QR 을 띄운 뒤 들어온 사람 */
    public record JoinedMember(Long userId, String name, String avatarUrl, OffsetDateTime joinedAt) {
    }

    /** 토큰은 접속 기록에 남지 않게 주소가 아니라 본문으로 받아요 */
    public record TokenRequest(String token) {
        @Override
        public String toString() {
            return "TokenRequest";
        }
    }

    public enum State { ACTIVE, EXPIRED }

    /**
     * QR 을 찍은 사람에게 보여 줄 정보. teamId 는 이미 팀원일 때만, slug 는 EXPIRED 이고 보관된 팀이 아닐 때만,
     * inviterName 은 ACTIVE 일 때만 줘요.
     */
    public record PreviewResponse(State state, String teamName, String teamImageUrl, String teamIntro,
                                  long memberCount, String inviterName, Membership membership, Long teamId,
                                  String slug) {
    }

    public record JoinResponse(Long teamId, String teamName, boolean alreadyMember) {
    }
}

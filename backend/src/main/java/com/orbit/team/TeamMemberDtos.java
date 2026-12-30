package com.orbit.team;

import java.time.OffsetDateTime;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public final class TeamMemberDtos {

    private TeamMemberDtos() {
    }

    /** 내 팀 하나. canManage: 내가 팀장·관리자라서 가입 수락·링크 관리·내보내기를 할 수 있는지 */
    public record MyTeamResponse(Long teamId, String name, String imageUrl, String role, boolean canManage,
                                 String slug, boolean personal) {

        /** 개인 공간 칸 없이 만들 때 */
        public MyTeamResponse(Long teamId, String name, String imageUrl, String role, boolean canManage,
                              String slug) {
            this(teamId, name, imageUrl, role, canManage, slug, false);
        }
    }

    /** 팀원 하나. name·avatarUrl 은 이 프로젝트에서 보이는 것이에요 (프로젝트 프로필이 없으면 계정 별명 → 이름, 계정 사진). role: LEADER, MANAGER, MEMBER */
    public record MemberResponse(Long userId, String name, String avatarUrl, String role, OffsetDateTime joinedAt) {
    }

    /** 역할 바꾸기 (팀장만). role: MANAGER 또는 MEMBER */
    public record ChangeRoleRequest(@NotBlank(message = "역할을 골라 주세요") String role) {
    }

    /** 팀장 넘기기. 실수 방지를 위해 넘겨받을 팀원의 이름(화면에 보이는 이름)을 한 번 더 입력받아요 */
    public record TransferLeaderRequest(
            @NotNull(message = "넘겨받을 팀원을 골라 주세요") Long newLeaderUserId,
            @NotBlank(message = "확인용 이름을 입력해 주세요") String confirmName) {
    }

    /** 팀 나가기. 팀장이면 관리자 중 한 명을 newLeaderUserId 로 골라야 하고, 확인용 이름도 필요해요 */
    public record LeaveRequest(Long newLeaderUserId, String confirmName) {
    }

    /** 내보내기·나가기 결과. 담당자를 비운(다시 나눠야 할) 할 일 개수 */
    public record RemovedResponse(int unassignedTaskCount) {
    }

    /** 팀원 변동 기록 하나 */
    public record MemberLogResponse(Long id, TeamMemberLog.Action action, String targetName, String actorName,
                                    String fromRole, String toRole, OffsetDateTime createdAt) {
    }
}

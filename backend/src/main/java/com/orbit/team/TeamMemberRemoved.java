package com.orbit.team;

/** 팀원이 팀에서 빠졌어요 (내보내기·나가기). 회의·실시간 구독 같은 다른 기능이 남은 권한을 정리해요 */
public record TeamMemberRemoved(Long teamId, Long userId) {
}

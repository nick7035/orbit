package com.orbit.chat;

/** 지정 멤버 채팅방에서 멤버가 빠졌어요 (제외·나가기). 실시간 구독 권한 기억을 바로 지우는 데 써요 */
public record ChatRoomMemberRemoved(long roomId, long userId) {
}

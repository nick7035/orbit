package com.orbit.chat;

/**
 * 팀 대화 메시지를 누가 지울 수 있는지. 화면(features/chat/chatRules.js)도 같은 규칙으로 메뉴를 보여 줘요.
 * <ul>
 *   <li>내가 쓴 글: 누구나</li>
 *   <li>팀장: 관리자·팀원의 글, 보낸 사람이 없는 알림(리포트 카드 등)</li>
 *   <li>관리자: 팀원의 글 (팀을 나간 사람의 글 포함). 팀장·다른 관리자 글은 못 지워요</li>
 * </ul>
 * 역할(role)은 team_members.role 이고, 팀을 나간 사람은 null 이에요.
 */
public final class ChatDeleteRule {

    public static final String LEADER = "LEADER";
    public static final String MANAGER = "MANAGER";
    public static final String DENIED = "내가 쓴 글만 지울 수 있어요. (팀장은 관리자·팀원 글, 관리자는 팀원 글을 지울 수 있어요)";

    private ChatDeleteRule() {
    }

    public static boolean canDelete(long viewerId, String viewerRole, Long senderId, String senderRole) {
        if (senderId != null && senderId == viewerId) {
            return true;
        }
        if (LEADER.equals(viewerRole)) {
            return true;
        }
        if (MANAGER.equals(viewerRole)) {
            return senderId != null && !LEADER.equals(senderRole) && !MANAGER.equals(senderRole);
        }
        return false;
    }
}

package com.orbit.notification;

/**
 * 보낼 알림 내용. 받는 사람은 {@link NotificationService#send} 에 따로 넘겨요.
 *
 * <pre>
 * notifications.send(
 *     Notice.of(NotificationType.TASK, teamId, "'로그인 화면' 할 일을 맡았어요")
 *           .body("마감 11월 30일")
 *           .link("/teams/" + teamId + "/board")
 *           .from(userId),          // 본인에게는 안 보내요
 *     assigneeId);
 * </pre>
 *
 * @param teamId  어느 팀 알림인지 (팀과 관계없으면 null)
 * @param title   알림 제목 (필수, 200자까지)
 * @param body    두 번째 줄 설명 (없으면 null)
 * @param link    누르면 이동할 화면 주소. "/teams/1/board" 처럼 / 로 시작 (없으면 null)
 * @param actorId 알림을 일으킨 사람. 받는 사람과 같으면 보내지 않아요 (없으면 null)
 */
public record Notice(NotificationType type, Long teamId, String title, String body, String link, Long actorId,
                     String pushText, Long roomId, String roomName, Long messageId, boolean hidden) {

    public static Notice of(NotificationType type, Long teamId, String title) {
        return new Notice(type, teamId, title, null, null, null, null, null, null, null, false);
    }

    public Notice body(String body) {
        return new Notice(type, teamId, title, body, link, actorId, pushText, roomId, roomName, messageId, hidden);
    }

    public Notice link(String link) {
        return new Notice(type, teamId, title, body, link, actorId, pushText, roomId, roomName, messageId, hidden);
    }

    public Notice from(Long actorId) {
        return new Notice(type, teamId, title, body, link, actorId, pushText, roomId, roomName, messageId, hidden);
    }

    /** 잠금 화면에는 코드에 정해 둔 문구만 넣어요. */
    public Notice push(String pushText) {
        return new Notice(type, teamId, title, body, link, actorId, pushText, roomId, roomName, messageId, hidden);
    }

    public Notice chat(Long roomId, String roomName, Long messageId) {
        return new Notice(type, teamId, title, body, link, actorId, pushText, roomId, roomName, messageId, hidden);
    }

    public Notice hideSender() {
        return new Notice(type, teamId, title, body, link, actorId, pushText, roomId, roomName, messageId, true);
    }
}

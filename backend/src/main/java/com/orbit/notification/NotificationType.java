package com.orbit.notification;

import java.util.Arrays;
import java.util.List;

/**
 * 알림 종류. DB 의 notifications.type 과 같은 값이에요 (V6, V17, V27, V106).
 *
 * <p>Orbit 알림과 마켓 알림은 {@link Area} 로 나눠요. 종도 설정도 따로예요 (12/24).
 *
 * <p>화면 탭은 {@link Tab} 으로 묶어요. 마감 알림(DEADLINE)은 "할 일" 탭에 같이 보여요.
 * 탭이 없는 종류(회의·팀·투표)는 "전체" 탭에서만 보여요.
 */
public enum NotificationType {

    /** 채팅·파일 댓글에서 누가 나를 @불렀을 때 */
    MENTION(Tab.MENTION),
    /** 할 일 배정, 리뷰 요청, AI 할 일 제안 */
    TASK(Tab.TASK),
    /** 마감 하루 전·당일 */
    DEADLINE(Tab.TASK),
    /** 커밋으로 내 카드가 완료됨, 공동 작성자로 기록됨 */
    COMMIT(Tab.COMMIT),
    /** 팀 클라우드 업로드(새 파일·새 버전), 파일 댓글 */
    FILE(Tab.FILE),
    /** 회의 시작 10분 전, 회의 시작 */
    MEETING(Tab.ALL),
    /** 가입 신청·수락·거절, 역할 변경, 내보내기 */
    TEAM(Tab.ALL),
    /** 투표 마감 임박·결과 */
    VOTE(Tab.ALL),
    /** 마켓 — 외주: 결제 완료, 납품, 승인·수정 요청, 후기, 분쟁 신청 */
    MARKET(Tab.CONTRACT),
    /** 마켓 — 내 분야에 올라온 새 의뢰 */
    MARKET_REQUEST(Tab.REQUEST),
    /** 마켓 — 받은 견적, 의뢰 초대, 견적 기간이 끝남 */
    MARKET_QUOTE(Tab.QUOTE),
    /** 마켓 — 진행 일지 */
    MARKET_DEVLOG(Tab.CONTRACT);

    private final Tab tab;

    NotificationType(Tab tab) {
        this.tab = tab;
    }

    /** 이 종류가 보이는 탭 (전체 탭에는 모두 보여요) */
    public Tab tab() {
        return tab;
    }

    public Area area() {
        return name().startsWith("MARKET") ? Area.MARKET : Area.ORBIT;
    }

    /** 알림이 보이는 곳: Orbit 의 종 / 마켓의 종 */
    public enum Area {
        ORBIT, MARKET;

        /** 이 탭에 보일, 이쪽 알림의 종류 */
        public List<NotificationType> types(Tab tab) {
            return Arrays.stream(NotificationType.values())
                    .filter(t -> t.area() == this && (tab == Tab.ALL || t.tab == tab)).toList();
        }
    }

    /** 화면의 알림 탭 (REQUEST 부터는 마켓) */
    public enum Tab {
        ALL, MENTION, TASK, COMMIT, FILE, REQUEST, QUOTE, CONTRACT;

        /** 이 탭에 보일 종류. ALL 이면 null (거르지 않음) */
        public List<NotificationType> types() {
            if (this == ALL) {
                return null;
            }
            return Arrays.stream(NotificationType.values()).filter(t -> t.tab == this).toList();
        }
    }
}

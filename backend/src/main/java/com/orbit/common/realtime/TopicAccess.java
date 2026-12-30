package com.orbit.common.realtime;

/**
 * 웹소켓 구독 주소별 권한 확인. 새 기능이 자기 주소(/topic/...)를 쓰려면 이걸 구현한 bean 을 만들어요.
 * StompAuthInterceptor 가 채팅방 주소가 아니면 이 bean 들에게 차례로 물어봐요.
 */
public interface TopicAccess {

    /** 이 주소를 내가 맡는지 */
    boolean handles(String destination);

    /** 맡은 주소를 이 사람이 구독해도 되는지 */
    boolean canSubscribe(String destination, long userId);
}

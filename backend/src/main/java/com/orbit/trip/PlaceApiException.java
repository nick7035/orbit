package com.orbit.trip;

/** 외부 장소 API(카카오 로컬, 한국관광공사)를 부르다 생긴 문제. 화면에는 종류별 안내 문구로 바꿔 보여요 */
public class PlaceApiException extends RuntimeException {

    public enum Kind {
        /** 키가 없어요 */
        NO_KEY,
        /** 키가 맞지 않거나, 서비스를 켜지 않았거나, 활용 신청 전이에요 */
        KEY_REJECTED,
        /** 호출 한도를 넘었어요 */
        LIMIT,
        /** 연결 실패·서버 오류 */
        ERROR
    }

    private final Kind kind;

    public PlaceApiException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}

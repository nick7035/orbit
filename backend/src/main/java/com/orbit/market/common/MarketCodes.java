package com.orbit.market.common;

import java.util.Arrays;
import java.util.Locale;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 마켓 공통 상태 값. 이름은 DB check 값과 똑같아요 (V27).
 * 화면 상수는 {@code frontend/src/features/market/common/codes.js} 에 같은 이름으로 있어요.
 */
public final class MarketCodes {

    private MarketCodes() {
    }

    /** 분야 */
    public enum Category {
        DEV_APP("앱 개발"), DEV_WEB("웹사이트 제작"), DESIGN("디자인"), DOC("PPT·문서"), VIDEO("영상"), MARKETING("마케팅");

        public final String label;

        Category(String label) {
            this.label = label;
        }

        /** 이름에 검색어가 들어 있는 분야들의 코드 ("웹사이트" → DEV_WEB). 띄어쓰기·기호·대소문자는 안 따져요 */
        public static String[] matching(String q) {
            String word = plain(q);
            if (word.isEmpty()) {
                return new String[0]; // "%" 처럼 글자가 없는 검색어에 모든 분야가 걸리지 않게
            }
            return Arrays.stream(values()).filter(c -> plain(c.label).contains(word)).map(Enum::name).toArray(String[]::new);
        }

        private static String plain(String s) {
            return s.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
        }
    }

    /** 예산 방식 */
    public enum BudgetType {
        FIXED("금액 고정"), RANGE("범위로"), QUOTE("견적 받기");

        public final String label;

        BudgetType(String label) {
            this.label = label;
        }
    }

    /** 지원 범위 */
    public enum RequestScope {
        ALL("누구나"), VERIFIED_ONLY("인증 전문가만"), INVITED_ONLY("정해진 전문가만");

        public final String label;

        RequestScope(String label) {
            this.label = label;
        }
    }

    /** 의뢰 상태 (client_requests.status) */
    public enum RequestStatus { OPEN, CLOSED, AWARDED }

    /** 지원 상태 (request_applications.status) */
    public enum ApplicationStatus { PENDING, ON_HOLD, ACCEPTED, REJECTED, WITHDRAWN }

    /** 견적 상태 (quotes.status) */
    public enum QuoteStatus { DRAFT, SENT, ACCEPTED, DECLINED, EXPIRED }

    /** 의뢰함 들어온 곳 (studio_inbox.source) */
    public enum InboxSource { MARKET, EXTERNAL, LINK, REPEAT }

    /** 의뢰함 상태 (studio_inbox.status) */
    public enum InboxStatus { NEW, QUESTION, QUOTED, DECLINED, ACCEPTED, ARCHIVED }

    /**
     * 문자열을 enum 으로. 비었으면 null, 모르는 값이면 친절한 400.
     *
     * @param what 오류 문구에 쓸 이름 (예: "분야")
     */
    public static <E extends Enum<E>> E parse(Class<E> type, String value, String what) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim());
        } catch (IllegalArgumentException e) {
            String allowed = String.join(", ", Arrays.stream(type.getEnumConstants()).map(Enum::name).toList());
            throw new BusinessException(ErrorCode.INVALID_INPUT, what + " 값이 올바르지 않아요 (" + allowed + " 중 하나)");
        }
    }

    /** 필수 값 */
    public static <E extends Enum<E>> E require(Class<E> type, String value, String what) {
        E e = parse(type, value, what);
        if (e == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, what + "을(를) 골라 주세요");
        }
        return e;
    }
}

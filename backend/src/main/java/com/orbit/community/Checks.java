package com.orbit.community;

import java.util.ArrayList;
import java.util.List;

import com.orbit.common.StorableText;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse.FieldErrorDetail;

/** 칸 오류를 모았다가 한 번에 알려 줘요 */
final class Checks {

    private final List<FieldErrorDetail> errors = new ArrayList<>();

    void add(String field, String reason) {
        errors.add(new FieldErrorDetail(field, reason));
    }

    void throwIfAny() {
        if (!errors.isEmpty()) {
            throw new CommunityException(ErrorCode.INVALID_INPUT, errors);
        }
    }

    /** DB 에 저장할 수 있는 글자인지와 길이(글자 수)를 봐요 */
    void text(String field, String value, int max) {
        if (value == null) {
            return;
        }
        if (!storable(value)) {
            add(field, "저장할 수 없는 글자가 있어요");
        } else if (value.codePointCount(0, value.length()) > max) {
            add(field, max + "자까지 쓸 수 있어요");
        }
    }

    /** NUL 과 짝이 없는 서로게이트는 DB 에 저장할 수 없어요 */
    static boolean storable(String value) {
        return StorableText.ok(value);
    }

    /** 한 줄 칸: 앞뒤 공백을 지우고, 비면 null */
    static String line(String value) {
        if (value == null) {
            return null;
        }
        String s = value.strip();
        return s.isEmpty() ? null : s;
    }

    /** 줄바꿈이 있는지 (\r \n \u0085 \u2028 \u2029) */
    static boolean hasLineBreak(String value) {
        return value.chars().anyMatch(ch -> ch == '\r' || ch == '\n' || ch == 0x85 || ch == 0x2028 || ch == 0x2029);
    }

    /** 한 줄 칸에 줄바꿈이 들어오면 오류 */
    void singleLine(String field, String value) {
        if (value != null && hasLineBreak(value)) {
            add(field, "한 줄로 써 주세요");
        }
    }

    /** 여러 줄 칸: 뒤쪽 공백만 지워요 (들여쓰기와 줄 번호를 지키려고) */
    static String block(String value) {
        if (value == null) {
            return null;
        }
        String s = value.stripTrailing();
        return s.isEmpty() ? null : s;
    }
}

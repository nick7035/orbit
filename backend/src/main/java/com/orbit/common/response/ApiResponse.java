package com.orbit.common.response;

import java.util.List;

import com.orbit.common.error.ErrorCode;

/**
 * 모든 API 가 돌려주는 공통 응답 형식.
 *
 * <pre>
 * 성공: { "success": true,  "data": {...}, "error": null }
 * 실패: { "success": false, "data": null,  "error": { "code": "EMAIL_DUPLICATED", "message": "...", "fields": null } }
 * </pre>
 *
 * 컨트롤러에서는 {@code return ApiResponse.ok(데이터);} 만 쓰면 돼요.
 * 실패는 직접 만들지 말고 {@code throw new BusinessException(ErrorCode.XXX);} 를 던지세요.
 */
public record ApiResponse<T>(boolean success, T data, ErrorBody error) {

    /** 성공 + 돌려줄 데이터 */
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null);
    }

    /** 성공 + 돌려줄 데이터 없음 (삭제 등) */
    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(true, null, null);
    }

    /** 실패. GlobalExceptionHandler 가 쓰는 용도라 보통 직접 부를 일은 없어요. */
    public static ApiResponse<Void> fail(ErrorCode code, String message, List<FieldErrorDetail> fields) {
        return new ApiResponse<>(false, null, new ErrorBody(code.name(), message, fields));
    }

    /** 실패 정보. fields 는 입력값 검사(@Valid)에 실패했을 때만 채워져요. */
    public record ErrorBody(String code, String message, List<FieldErrorDetail> fields) {
    }

    /** 어느 입력값이 왜 틀렸는지. 예: { "field": "email", "reason": "이메일 형식이 아니에요" } */
    public record FieldErrorDetail(String field, String reason) {
    }
}

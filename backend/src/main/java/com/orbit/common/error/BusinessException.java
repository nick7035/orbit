package com.orbit.common.error;

/**
 * 서비스 코드에서 "이건 실패로 응답해야 해" 할 때 던지는 예외.
 *
 * <pre>
 * if (userRepository.existsByEmail(email)) {
 *     throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
 * }
 * </pre>
 *
 * GlobalExceptionHandler 가 받아서 ErrorCode 의 HTTP 상태와 실패 형식 JSON 으로 바꿔 줘요.
 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.message());
        this.errorCode = errorCode;
    }

    /** 기본 메시지 대신 상황에 맞는 메시지를 보여 주고 싶을 때 */
    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}

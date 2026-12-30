package com.orbit.common.error;

import java.sql.SQLException;
import java.util.List;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.orbit.common.ApiException;
import com.orbit.common.response.ApiResponse;
import com.orbit.common.response.ApiResponse.ErrorBody;
import com.orbit.common.response.ApiResponse.FieldErrorDetail;

/**
 * 어디서 예외가 나든 여기서 받아 실패 형식 JSON 으로 바꿔요.
 * 각자 컨트롤러에서 try-catch 로 응답을 만들 필요가 없어요.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 우리가 던진 예외 (throw new BusinessException(...)) */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException e) {
        return fail(e.getErrorCode(), e.getMessage(), null);
    }

    /** 채팅·클라우드·투표가 던지는 예외 (throw ApiException.forbidden(...)). 같은 실패 형식으로 보내요 */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse<Void>> handleApi(ApiException e) {
        return ResponseEntity.status(e.getStatus())
                .body(new ApiResponse<>(false, null, new ErrorBody(e.getCode(), e.getMessage(), null)));
    }

    /** 팀 클라우드 업로드가 2GB 를 넘음 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleTooLarge(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(new ApiResponse<>(false, null, new ErrorBody("FILE_TOO_LARGE", "파일은 2GB 까지 올릴 수 있어요.", null)));
    }

    /** @Valid 가 붙은 요청 본문(DTO) 검사 실패 → 어느 필드가 왜 틀렸는지 같이 알려 줘요 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleInvalidBody(MethodArgumentNotValidException e) {
        List<FieldErrorDetail> fields = e.getBindingResult().getFieldErrors().stream()
                .map(f -> new FieldErrorDetail(f.getField(), f.getDefaultMessage()))
                .toList();
        return fail(ErrorCode.INVALID_INPUT, ErrorCode.INVALID_INPUT.message(), fields);
    }

    /** @RequestParam·@PathVariable 에 붙은 검사(@Min, @NotBlank 등) 실패 */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponse<Void>> handleInvalidParams(HandlerMethodValidationException e) {
        List<FieldErrorDetail> fields = e.getParameterValidationResults().stream()
                .flatMap(r -> r.getResolvableErrors().stream()
                        .map(err -> new FieldErrorDetail(
                                r.getMethodParameter().getParameterName(), err.getDefaultMessage())))
                .toList();
        return fail(ErrorCode.INVALID_INPUT, ErrorCode.INVALID_INPUT.message(), fields);
    }

    /**
     * 클래스에 @Validated 가 붙은 컨트롤러(UserController 등)의 @RequestParam 검사 실패.
     * 이 경우 Spring 이 HandlerMethodValidationException 대신 이 예외를 던져요. (안 잡으면 500 이 돼요)
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(ConstraintViolationException e) {
        List<FieldErrorDetail> fields = e.getConstraintViolations().stream()
                .map(v -> new FieldErrorDetail(lastName(v.getPropertyPath()), v.getMessage()))
                .toList();
        return fail(ErrorCode.INVALID_INPUT, ErrorCode.INVALID_INPUT.message(), fields);
    }

    /** "checkEmail.email" 같은 경로에서 마지막 이름(email)만 */
    private static String lastName(Path path) {
        String name = null;
        for (Path.Node node : path) {
            name = node.getName();
        }
        return name;
    }

    /** 필수 쿼리 파라미터가 없거나, 숫자 자리에 글자가 오는 등 형식이 틀림 */
    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiResponse<Void>> handleBadParam(Exception e) {
        return fail(ErrorCode.INVALID_INPUT, ErrorCode.INVALID_INPUT.message(), null);
    }

    /** 주소의 % 글자가 UTF-8 이 아님 (예: 옛 한글 인코딩 %C1%A4). Tomcat 이 값을 읽을 때 던져요 */
    @ExceptionHandler(InvalidParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleBrokenAddress(InvalidParameterException e) {
        return fail(ErrorCode.INVALID_INPUT, ErrorCode.INVALID_INPUT.message(), null);
    }

    /** 요청 본문이 JSON 이 아니거나 깨짐 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException e) {
        return fail(ErrorCode.INVALID_JSON, ErrorCode.INVALID_JSON.message(), null);
    }

    /**
     * DB 에 넣을 수 없는 글자(NUL 글자)가 섞인 글. 복사해 붙인 글에 가끔 있어요.
     * 그 밖의 DB 오류는 예전처럼 서버 오류로 답해요
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadText(DataIntegrityViolationException e) {
        if (NestedExceptionUtils.getMostSpecificCause(e) instanceof SQLException sql
                && ("22021".equals(sql.getSQLState()) || "22P05".equals(sql.getSQLState()))) {
            return fail(ErrorCode.INVALID_INPUT, "저장할 수 없는 글자가 섞여 있어요. 지우고 다시 해 주세요", null);
        }
        return handleUnexpected(e);
    }

    /** 없는 주소 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NoResourceFoundException e) {
        return fail(ErrorCode.NOT_FOUND, ErrorCode.NOT_FOUND.message(), null);
    }

    /** 파일 칸(multipart 파트)이 없음 */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingPart(MissingServletRequestPartException e) {
        return fail(ErrorCode.INVALID_INPUT, "올릴 파일을 골라 주세요", null);
    }

    /** 파일 형식으로 받지 못한 요청 (임시 파일 저장 실패, 깨진 multipart 등). 413 은 위의 더 구체적인 처리기가 맡아요 */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMultipart(MultipartException e) {
        log.warn("파일 요청을 받지 못했어요", e);
        return fail(ErrorCode.INVALID_INPUT, "파일을 받지 못했어요. 다시 시도해 주세요", null);
    }

    /** 받지 않는 본문 형식 (예: 파일 올리기에 JSON 을 보냄) */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaType(HttpMediaTypeNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(new ApiResponse<>(false, null, new ErrorBody("UNSUPPORTED_MEDIA_TYPE", "보낸 형식을 받을 수 없어요", null)));
    }

    /** GET 만 되는 주소에 POST 를 보내는 등 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethod(HttpRequestMethodNotSupportedException e) {
        return fail(ErrorCode.METHOD_NOT_ALLOWED, ErrorCode.METHOD_NOT_ALLOWED.message(), null);
    }

    /** 예상하지 못한 모든 오류. 원인은 서버 로그에만 남기고, 화면에는 일반 메시지만 보내요. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e) {
        log.error("처리하지 못한 예외", e);
        return fail(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.message(), null);
    }

    private ResponseEntity<ApiResponse<Void>> fail(ErrorCode code, String message, List<FieldErrorDetail> fields) {
        return ResponseEntity.status(code.status()).body(ApiResponse.fail(code, message, fields));
    }
}

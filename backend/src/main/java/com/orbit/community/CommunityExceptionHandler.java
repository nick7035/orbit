package com.orbit.community;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.orbit.common.response.ApiResponse;

/** CommunityException 만 먼저 받아요. 나머지는 GlobalExceptionHandler 가 맡아요 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CommunityExceptionHandler {

    @ExceptionHandler(CommunityException.class)
    public ResponseEntity<ApiResponse<Void>> handle(CommunityException e) {
        return ResponseEntity.status(e.getErrorCode().status())
                .body(ApiResponse.fail(e.getErrorCode(), e.getMessage(), e.getFields()));
    }
}

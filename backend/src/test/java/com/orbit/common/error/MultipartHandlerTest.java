package com.orbit.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/** 파일 올리기 요청의 예외가 500 이 아니라 알맞은 상태로 나가요 */
class MultipartHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void 파일_칸이_없으면_400() {
        var reply = handler.handleMissingPart(new MissingServletRequestPartException("file"));

        assertThat(reply.getStatusCode().value()).isEqualTo(400);
        assertThat(reply.getBody().error().message()).isEqualTo("올릴 파일을 골라 주세요");
    }

    @Test
    void 그_밖의_multipart_오류는_400() {
        var reply = handler.handleMultipart(new MultipartException("임시 파일을 쓰지 못함"));

        assertThat(reply.getStatusCode().value()).isEqualTo(400);
        assertThat(reply.getBody().error().message()).isEqualTo("파일을 받지 못했어요. 다시 시도해 주세요");
    }

    @Test
    void 너무_크면_413_그대로() {
        var reply = handler.handleTooLarge(new MaxUploadSizeExceededException(1));

        assertThat(reply.getStatusCode().value()).isEqualTo(413);
    }

    @Test
    void 받지_않는_형식은_415() {
        var reply = handler.handleMediaType(
                new HttpMediaTypeNotSupportedException(MediaType.APPLICATION_JSON, List.of(MediaType.MULTIPART_FORM_DATA)));

        assertThat(reply.getStatusCode().value()).isEqualTo(415);
    }
}

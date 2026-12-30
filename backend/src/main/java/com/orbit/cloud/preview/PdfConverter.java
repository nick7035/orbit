package com.orbit.cloud.preview;

import java.nio.file.Path;

/** 문서(PPT·워드·엑셀)를 PDF 로 바꾸는 도구. 실제로는 {@link LibreOfficeConverter} 를 써요 */
public interface PdfConverter {

    /** 이 서버에서 바꿀 수 있는지 (LibreOffice 가 깔려 있는지) */
    boolean available();

    /**
     * {@code input} 을 PDF 로 바꿔서 그 경로를 돌려줘요. 결과는 {@code workDir} 안에 만들어요.
     *
     * @throws ConversionException 바꾸지 못했을 때 (메시지는 화면에 그대로 보여 줘요)
     */
    Path toPdf(Path input, Path workDir);

    /** 변환 실패. 메시지는 사용자에게 보여 줄 수 있는 짧은 한국어예요 */
    class ConversionException extends RuntimeException {
        public ConversionException(String message) {
            super(message);
        }

        public ConversionException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}

package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 업로드 알림에 붙는 파일 크기 글자 */
class ReadableSizeTest {

    @Test
    void 크기를_읽기_쉽게_바꾼다() {
        assertThat(CloudService.readableSize(500)).isEqualTo("500B");
        assertThat(CloudService.readableSize(1536)).isEqualTo("1.5KB");
        assertThat(CloudService.readableSize(25L * 1024 * 1024)).isEqualTo("25MB");
        assertThat(CloudService.readableSize(2L * 1024 * 1024 * 1024)).isEqualTo("2.0GB");
    }
}

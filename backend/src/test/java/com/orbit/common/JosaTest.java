package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JosaTest {

    @Test
    @DisplayName("받침에 맞는 조사를 붙여요")
    void korean() {
        assertThat(Josa.attach("파일", "을", "를")).isEqualTo("파일을");
        assertThat(Josa.attach("메시지", "을", "를")).isEqualTo("메시지를");
    }

    @Test
    @DisplayName("숫자·영어는 읽는 소리로, 끝의 따옴표·괄호는 건너뛰어요")
    void others() {
        assertThat(Josa.attach("'바다.png'", "은", "는")).isEqualTo("'바다.png'는");
        assertThat(Josa.attach("회의 3", "을", "를")).isEqualTo("회의 3을");
        assertThat(Josa.attach("표 (최종)", "을", "를")).isEqualTo("표 (최종)을");
        assertThat(Josa.attach("", "을", "를")).isEqualTo("를");
    }
}

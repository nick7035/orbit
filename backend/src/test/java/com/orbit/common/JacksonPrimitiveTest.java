package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.orbit.cloud.dto.CloudDtos.UpdateFileRequest;

import tools.jackson.databind.json.JsonMapper;

/** 화면은 바꿀 것만 보내요: 빠진 boolean·숫자 칸은 기본값으로 받아야 해요 (application.yml 설정) */
class JacksonPrimitiveTest {

    @Test
    void 빠진_boolean_칸은_false_로_읽어요() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer()) // application.yml 을 읽어요
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> {
                    JsonMapper json = context.getBean(JsonMapper.class);

                    UpdateFileRequest rename = json.readValue("{\"name\":\"a.txt\"}", UpdateFileRequest.class);
                    UpdateFileRequest move = json.readValue("{\"folderId\":3}", UpdateFileRequest.class);

                    assertThat(rename).isEqualTo(new UpdateFileRequest("a.txt", null, false));
                    assertThat(move).isEqualTo(new UpdateFileRequest(null, 3L, false));
                });
    }
}

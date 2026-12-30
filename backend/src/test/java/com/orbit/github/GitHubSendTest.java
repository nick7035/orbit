package com.orbit.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/** 다시 보내기는 GET 만, 주소 조각 검사, 포크 PR 의 저장소 이름 */
class GitHubSendTest {

    private final GitHubClient client = new GitHubClient(JsonMapper.builder().build(), "http://api", "http://web");

    @Test
    void 끊기면_GET_만_한_번_더_보내요() throws Exception {
        for (String method : new String[] {"GET", "POST", "PUT", "PATCH", "DELETE"}) {
            HttpClient http = mock(HttpClient.class);
            when(http.send(any(), any())).thenThrow(new IOException("closed"));
            HttpRequest req = HttpRequest.newBuilder(URI.create("http://api/x"))
                    .method(method, HttpRequest.BodyPublishers.noBody()).build();

            assertThatThrownBy(() -> client.send(http, req, HttpResponse.BodyHandlers.discarding()))
                    .isInstanceOf(GitHubException.class);
            verify(http, times(method.equals("GET") ? 2 : 1)).send(any(), any());
        }
    }

    @Test
    void 비었거나_점인_경로_조각은_거절해요() {
        assertThat(GitHubClient.path("feature/한 글")).startsWith("feature/").contains("%20");
        for (String bad : new String[] {"", "a//b", "a/", "/a", ".", "a/../b"}) {
            assertThatThrownBy(() -> GitHubClient.path(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void PR_의_head_저장소를_담고_지워졌으면_null_이에요() {
        Map<String, Object> fork = Map.of("head", Map.of("ref", "develop", "repo", Map.of("full_name", "other/orbit")));
        Map<String, Object> gone = Map.of("head", Map.of("ref", "develop"));

        assertThat(GitHubClient.toPull(fork).headRepo()).isEqualTo("other/orbit");
        assertThat(GitHubClient.toPull(gone).headRepo()).isNull();
    }
}

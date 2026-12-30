package com.orbit.meeting.minutes;

import java.net.http.HttpClient;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.orbit.ai.AiErrorBody;
import com.orbit.meeting.minutes.MinutesDtos.AiMinutesRequest;
import com.orbit.meeting.minutes.MinutesDtos.AiMinutesResponse;

/** AI 서버의 회의록 작성(/meetings/minutes) 부르기. 긴 회의 Map-Reduce 를 고려해 타임아웃을 15분으로 둬요 */
@Component
public class MinutesAiClient {

    public static class MinutesAiException extends RuntimeException {
        private final boolean retryable;

        public MinutesAiException(String message, boolean retryable) {
            super(message);
            this.retryable = retryable;
        }

        public boolean retryable() {
            return retryable;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(MinutesAiClient.class);
    /** AI 서버 최악: (구간 6 + 합치기 1) × Claude 60초 × 2회 = 14분. MeetingMinutesService.STUCK_TIMEOUT 은 이보다 길어야 해요 */
    static final Duration READ_TIMEOUT = Duration.ofMinutes(15);
    static final String OFF = "AI 서버에 연결하지 못했어요. 잠시 후 다시 시도해 주세요";
    static final String OLD = "AI 서버가 예전 버전이에요. AI 서버를 다시 켜 주세요";
    static final String FAILED = "AI 회의록을 만들지 못했어요. 잠시 후 다시 시도해 주세요";

    private final RestClient client;

    public MinutesAiClient(@Value("${orbit.ai.base-url}") String baseUrl,
                           @Value("${orbit.ai.internal-token:}") String token) {
        // HTTP/1.1 고정: 기본값(HTTP/2 업그레이드 시도)을 uvicorn 이 받지 않아요
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(READ_TIMEOUT);
        RestClient.Builder builder = RestClient.builder().baseUrl(baseUrl).requestFactory(factory);
        if (!token.isBlank()) {
            builder.defaultHeader("X-Internal-Token", token.trim());
        }
        this.client = builder.build();
    }

    public AiMinutesResponse generate(AiMinutesRequest request) {
        try {
            AiMinutesResponse r = client.post().uri("/meetings/minutes")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(AiMinutesResponse.class);
            if (r == null || r.overview() == null) {
                throw new MinutesAiException(FAILED, false);
            }
            return r;
        } catch (ResourceAccessException e) {
            throw new MinutesAiException(OFF, true);
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            if (code == 404) {
                throw new MinutesAiException(OLD, false);
            }
            boolean retryable = code == 429 || code >= 500;
            throw new MinutesAiException(AiErrorBody.messageOf(e, "/meetings/minutes", FAILED), retryable);
        } catch (RestClientException e) {
            log.warn("AI 회의록 응답을 읽지 못했어요: {}", e.toString());
            throw new MinutesAiException(FAILED, false);
        }
    }
}

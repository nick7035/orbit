package com.orbit.meeting.recording;

import java.net.http.HttpClient;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.orbit.ai.AiErrorBody;
import com.orbit.meeting.recording.RecordingDtos.SttResult;
import com.orbit.meeting.recording.RecordingDtos.SttStatus;

/** AI 서버의 음성 → 글 부르기. 요약(AiClient)보다 오래 걸려서 기다리는 시간을 따로 둬요 */
@Component
public class SttClient {

    /** 변환 실패. unavailable 이면 이 녹음 탓이 아니라 AI 서버가 준비되지 않은 거예요 */
    public static class SttException extends RuntimeException {
        private final boolean unavailable;

        public SttException(String message, boolean unavailable) {
            super(message);
            this.unavailable = unavailable;
        }

        public boolean unavailable() {
            return unavailable;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(SttClient.class);

    static final String OFF = "AI 서버가 꺼져 있어요. 켜지면 이어서 변환해요";
    static final String FAILED = "음성을 글로 바꾸지 못했어요";
    /** 연결이 끊겼거나 너무 오래 걸렸을 때 */
    static final String BROKEN = "AI 서버가 응답하지 않아서 변환하지 못했어요";
    /** 예전 AI 서버는 /transcribe 가 없어요 */
    static final String OLD = "AI 서버가 예전 버전이에요. AI 서버를 다시 켜 주세요";

    private final RestClient quick;
    private final RestClient slow;

    public SttClient(@Value("${orbit.ai.base-url}") String baseUrl,
                     @Value("${orbit.ai.internal-token:}") String token) {
        this.quick = client(baseUrl, token, Duration.ofSeconds(10));
        this.slow = client(baseUrl, token, MeetingRecordingService.STT_TIMEOUT);
    }

    private static RestClient client(String baseUrl, String token, Duration timeout) {
        // HTTP/1.1 고정: 기본값(HTTP/2 업그레이드 시도)을 uvicorn 이 받지 않아요
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(timeout);
        RestClient.Builder builder = RestClient.builder().baseUrl(baseUrl).requestFactory(factory);
        if (!token.isBlank()) {
            builder.defaultHeader("X-Internal-Token", token.trim());
        }
        return builder.build();
    }

    /** 변환할 수 있는 상태인지. 예외를 던지지 않아요 */
    public SttStatus status() {
        try {
            SttStatus s = quick.get().uri("/transcribe/status").retrieve().body(SttStatus.class);
            return s != null ? s : new SttStatus(false, null, false, FAILED);
        } catch (ResourceAccessException e) {
            return new SttStatus(false, null, false, OFF);
        } catch (RestClientResponseException e) {
            return new SttStatus(false, null, false,
                    e.getStatusCode().value() == 404 ? OLD : AiErrorBody.messageOf(e, "/transcribe/status", FAILED));
        } catch (RestClientException e) {
            log.warn("음성 변환 상태 확인 실패: {}", e.toString());
            return new SttStatus(false, null, false, FAILED);
        }
    }

    public SttResult transcribe(Resource audio) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(ContentDisposition.formData().name("file").filename("upload").build());
        headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new HttpEntity<>(audio, headers));
        try {
            SttResult r = slow.post().uri("/transcribe").contentType(MediaType.MULTIPART_FORM_DATA).body(form)
                    .retrieve().body(SttResult.class);
            if (r == null || r.segments() == null) {
                throw new SttException(FAILED, false);
            }
            return r;
        } catch (ResourceAccessException e) {
            // 시간 초과일 수도 있어서 시도 횟수에 넣어요 (같은 녹음이 끝없이 돌지 않게)
            throw new SttException(BROKEN, false);
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            // 503 은 status() 는 준비됐다는데 모델을 올리다 실패한 거예요. 시도 횟수에 넣어야 끝없이 다시 돌지 않아요
            // 429 는 음성 변환 서비스(Groq)의 사용 한도·키 문제예요. 세지 않고 기다렸다가 이어서 해요
            throw new SttException(AiErrorBody.messageOf(e, "/transcribe", FAILED),
                    code == 401 || code == 404 || code == 429);
        } catch (RestClientException e) {
            log.warn("음성 변환 응답을 읽지 못했어요: {}", e.toString());
            throw new SttException(FAILED, false);
        }
    }
}

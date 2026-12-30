package com.orbit.ai;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.report.ReportDtos;

/** AI 서버(FastAPI, ai-server 폴더) 부르기. Claude API 키는 AI 서버에만 있어요 */
@Component
public class AiClient {

    private final RestClient restClient;
    /** 대화형 기능(AI 비서)용: 오래 기다리게 하지 않아요 (AI 서버도 Claude 를 30초까지만 기다려요) */
    private final RestClient quickClient;
    private final RestClient shortClient;

    public AiClient(@Value("${orbit.ai.base-url}") String baseUrl,
                    @Value("${orbit.ai.internal-token:}") String internalToken) {
        // HTTP/1.1 고정: 기본값(HTTP/2 업그레이드 시도)을 uvicorn 이 받지 않아요. HttpClient 는 하나를 같이 써요
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        // 요약은 보통 5~10초. AI 서버가 Claude 를 60초씩 두 번까지 부르니 그보다 길게 기다려요
        // (먼저 포기하고 다시 부르면 같은 요청이 두 번 과금돼요)
        this.restClient = build(http, baseUrl, internalToken, Duration.ofSeconds(150));
        this.quickClient = build(http, baseUrl, internalToken, Duration.ofSeconds(45));
        this.shortClient = build(http, baseUrl, internalToken, Duration.ofSeconds(25));
    }

    /** Claude 응답 제한 20초에 여유를 두고 화면의 30초 안에 답하도록 25초만 기다려요 */
    public <T> T postShort(String uri, Object request, Class<T> responseType) {
        return shortClient.post().uri(uri).contentType(MediaType.APPLICATION_JSON)
                .body(request).retrieve().body(responseType);
    }

    private static RestClient build(HttpClient http, String baseUrl, String internalToken, Duration readTimeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(readTimeout);
        RestClient.Builder builder = RestClient.builder().baseUrl(baseUrl).requestFactory(factory);
        if (!internalToken.isBlank()) {
            builder.defaultHeader("X-Internal-Token", internalToken.trim());
        }
        return builder.build();
    }

    public AiDtos.AiResult summarize(AiDtos.AiRequest request) {
        return post("/summarize", request, AiDtos.AiResult.class);
    }

    /** AI 서버의 다른 기능 (실시간 코딩 AI 등). 실패하면 AI 서버가 준 문구로 BusinessException */
    public <T> T post(String uri, Object request, Class<T> responseType) {
        try {
            return restClient.post().uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(responseType);
        } catch (ResourceAccessException e) {
            // 연결이 안 되거나 시간 초과
            throw new BusinessException(ErrorCode.AI_SERVER_UNAVAILABLE);
        } catch (RestClientResponseException e) {
            // AI 서버가 { code, message } 로 알려 준 문구를 그대로 보여 줘요 (키 오류, 크레딧 없음 등)
            throw new BusinessException(ErrorCode.AI_FAILED, messageOf(e, uri));
        }
    }

    /** {@link #post} 와 같지만 짧은 시간(45초)만 기다려요. AI 비서처럼 사람이 화면 앞에서 기다리는 기능용 */
    public <T> T postQuick(String uri, Object request, Class<T> responseType) {
        try {
            return quickClient.post().uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(responseType);
        } catch (ResourceAccessException e) {
            if (isTimeout(e)) {
                // 연결은 됐는데 답이 늦은 것: "서버가 꺼져 있다"가 아니에요
                throw new BusinessException(ErrorCode.AI_FAILED, "AI 답이 늦어요. 잠시 후 다시 시도해 주세요");
            }
            throw new BusinessException(ErrorCode.AI_SERVER_UNAVAILABLE);
        } catch (RestClientResponseException e) {
            throw new BusinessException(ErrorCode.AI_FAILED, messageOf(e, uri));
        }
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof java.net.http.HttpTimeoutException || t instanceof java.net.SocketTimeoutException) {
                return !(t instanceof java.net.http.HttpConnectTimeoutException);
            }
        }
        return false;
    }

    /**
     * 주간 리포트 AI 한마디와 위험·제안·회의 안건 (AI 서버 POST /report-comment). 주간 리포트(ReportService)가 불러요.
     * 실패하면 예외를 던지고, 리포트는 한마디 없이 만들어져요.
     */
    public ReportDtos.AiCommentResult reportComment(Object request) {
        return post("/report-comment", request, ReportDtos.AiCommentResult.class);
    }

    /**
     * 자료 세 줄 요약·태그 (POST /files/summarize, multipart).
     * 파일 이름은 글자 칸(name)으로 따로 보내요. 한글 이름이 헤더에서 깨지지 않게요.
     */
    public AiDtos.AiFileResult summarizeFile(String fileName, Resource content, List<String> teamTags) {
        // MultipartBodyBuilder 는 WebFlux(reactive) 용이라 여기서는 못 써요. 칸을 직접 담아요
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentDisposition(ContentDisposition.formData().name("file").filename("upload").build());
        fileHeaders.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new HttpEntity<>(content, fileHeaders));
        form.add("name", fileName); // 글자 칸은 UTF-8 로 보내요 (FormHttpMessageConverter 기본값)
        teamTags.forEach(t -> form.add("teamTags", t));
        try {
            return restClient.post().uri("/files/summarize")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve()
                    .body(AiDtos.AiFileResult.class);
        } catch (ResourceAccessException e) {
            throw new BusinessException(ErrorCode.AI_SERVER_UNAVAILABLE);
        } catch (RestClientResponseException e) {
            throw new BusinessException(ErrorCode.AI_FAILED, messageOf(e, "/files/summarize"));
        }
    }

    private static String messageOf(RestClientResponseException e, String kind) {
        return AiErrorBody.messageOf(e, kind, ErrorCode.AI_FAILED.message());
    }
}

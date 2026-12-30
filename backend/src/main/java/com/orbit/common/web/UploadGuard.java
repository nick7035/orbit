package com.orbit.common.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.orbit.common.auth.BearerToken;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 파일 올리기(multipart)는 <b>본문을 읽기 전에</b> 출입증과 크기를 봐요.
 *
 * <p>컨트롤러의 {@code @LoginUser} 는 파일을 다 받은 뒤에 확인해요. 그래서 로그인하지 않은 사람도
 * 2GB 를 여러 번 보내 서버 디스크를 채울 수 있었어요 (검수 H-25). 파일을 받는 주소는 모두 로그인이 필요해요.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class UploadGuard extends OncePerRequestFilter {

    private static final long MB = 1024L * 1024;
    /** 팀 클라우드만 2GB (application.yml 의 multipart 한도가 마저 봐요) */
    private static final Pattern CLOUD = Pattern.compile("/api/teams/\\d+/files/?");
    /** 여행 사진은 한 번에 20장 × 10MB */
    private static final Pattern TRIP_PHOTOS = Pattern.compile("/api/teams/\\d+/trip/photos/?");
    static final long TRIP_PHOTOS_MAX = 210 * MB;
    /** 나머지는 가장 큰 것이 대화 파일 50MB. 경계 · 글 몫을 조금 더해요 */
    static final long OTHERS_MAX = 55 * MB;

    private final UserTokens tokens;
    private final JsonMapper json;

    public UploadGuard(UserTokens tokens, JsonMapper json) {
        this.tokens = tokens;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String type = request.getContentType();
        return type == null || !type.stripLeading().toLowerCase(Locale.ROOT).startsWith("multipart/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<UserTokens.Session> session =
                BearerToken.from(request.getHeader(HttpHeaders.AUTHORIZATION)).flatMap(tokens::verify);
        if (session.isEmpty()) {
            reject(response, ErrorCode.UNAUTHORIZED);
            return;
        }
        long max = limit(request.getRequestURI());
        long size = request.getContentLengthLong();
        // 크기를 안 알려 주면(chunked) 끝까지 받아 봐야 알아서 받지 않아요. 브라우저와 앱은 늘 알려 줘요
        if (max > 0 && (size < 0 || size > max)) {
            reject(response, ErrorCode.UPLOAD_TOO_LARGE);
            return;
        }
        chain.doFilter(request, response);
    }

    /** 이 주소가 받을 수 있는 크기. 0 이면 여기서 막지 않아요 */
    static long limit(String uri) {
        if (CLOUD.matcher(uri).matches()) {
            return 0;
        }
        return TRIP_PHOTOS.matcher(uri).matches() ? TRIP_PHOTOS_MAX : OTHERS_MAX;
    }

    /** 본문을 읽지 않고 답해요. 남은 본문은 톰캣이 2MB 까지만 버리고 연결을 닫아요 */
    private void reject(HttpServletResponse response, ErrorCode code) throws IOException {
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json.writeValueAsString(ApiResponse.fail(code, code.message(), null)));
    }
}

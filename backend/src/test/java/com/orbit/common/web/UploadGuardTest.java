package com.orbit.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.orbit.common.auth.UserTokens;

import jakarta.servlet.ServletException;
import tools.jackson.databind.json.JsonMapper;

/** 파일 올리기는 본문을 읽기 전에 출입증과 크기를 봐요 */
class UploadGuardTest {

    private static final long MB = 1024L * 1024;
    private final UserTokens tokens = mock(UserTokens.class);
    private final UploadGuard guard = new UploadGuard(tokens, JsonMapper.builder().build());

    @BeforeEach
    void setUp() {
        when(tokens.verify(anyString())).thenReturn(Optional.empty());
        when(tokens.verify("good")).thenReturn(Optional.of(mock(UserTokens.Session.class)));
    }

    /** 본문을 읽으면 실패하는 요청. 통과하면 200, 막히면 그 상태 */
    private int send(String uri, String type, String token, long size) throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri) {
            @Override
            public long getContentLengthLong() {
                return size;
            }

            @Override
            public jakarta.servlet.ServletInputStream getInputStream() {
                throw new AssertionError("본문을 읽으면 안 돼요");
            }
        };
        request.setContentType(type);
        if (token != null) {
            request.addHeader("Authorization", "Bearer " + token);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        guard.doFilter(request, response, chain);
        assertThat(chain.getRequest() != null).isEqualTo(response.getStatus() == 200);
        return response.getStatus();
    }

    @Test
    void 로그인하지_않았거나_출입증이_틀리면_401() throws Exception {
        assertThat(send("/api/teams/1/files", "multipart/form-data; boundary=x", null, 10)).isEqualTo(401);
        assertThat(send("/api/teams/1/files", "Multipart/Form-Data; boundary=x", "bad", 10)).isEqualTo(401);
        assertThat(send("/api/anything", " multipart/mixed; boundary=x", null, 10)).isEqualTo(401);
    }

    @Test
    void 클라우드만_크게_올릴_수_있어요() throws Exception {
        String type = "multipart/form-data; boundary=x";
        assertThat(send("/api/teams/1/files", type, "good", 1900 * MB)).isEqualTo(200);
        assertThat(send("/api/teams/1/files", type, "good", -1)).isEqualTo(200);
        assertThat(send("/api/teams/1/trip/photos", type, "good", 200 * MB)).isEqualTo(200);
        assertThat(send("/api/teams/1/trip/photos", type, "good", 220 * MB)).isEqualTo(413);
        assertThat(send("/api/users/me/avatar", type, "good", 5 * MB)).isEqualTo(200);
        assertThat(send("/api/users/me/avatar", type, "good", 60 * MB)).isEqualTo(413);
        assertThat(send("/api/users/me/avatar", type, "good", -1)).isEqualTo(413);
    }

    @Test
    void 파일이_아닌_요청은_보지_않아요() throws Exception {
        assertThat(send("/api/auth/login", "application/json", null, 10)).isEqualTo(200);
        assertThat(send("/api/auth/login", null, null, 0)).isEqualTo(200);
    }
}

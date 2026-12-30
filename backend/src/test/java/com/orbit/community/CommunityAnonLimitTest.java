package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

class CommunityAnonLimitTest {

    private final UserTokens tokens = mock(UserTokens.class);
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private CommunityAnonLimit limit(int perMinute) {
        when(tokens.verify(anyString())).thenReturn(Optional.empty());
        when(tokens.verify("good")).thenReturn(Optional.of(new UserTokens.Session(1L, 0, null)));
        return new CommunityAnonLimit(tokens, perMinute);
    }

    private MockHttpServletRequest request(String ip, String method, String uri, String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr(ip);
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return request;
    }

    private void call(CommunityAnonLimit limit, String ip, String authorization) {
        limit.check(request(ip, "GET", "/api/community/recipes", authorization), response);
    }

    private static void assertLimited(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.COMMUNITY_RATE_LIMITED));
    }

    @Test
    void 한도를_넘으면_429_와_Retry_After() {
        CommunityAnonLimit limit = limit(2);
        call(limit, "203.0.113.1", null);
        call(limit, "203.0.113.1", null);
        assertThat(response.getHeader("Retry-After")).isNull();
        assertLimited(() -> call(limit, "203.0.113.1", null));
        assertThat(response.getHeader("Retry-After")).isEqualTo("60");
        // 다른 주소는 따로 세요
        assertThatCode(() -> call(limit, "203.0.113.2", null)).doesNotThrowAnyException();
    }

    @Test
    void 영_또는_음수면_세지_않고_통과() {
        for (int max : new int[] {0, -1}) {
            CommunityAnonLimit limit = limit(max);
            for (int i = 0; i < 20; i++) {
                call(limit, "203.0.113.1", null);
            }
        }
        // 한 번도 SlidingWindow 를 부르지 않았으니 출입증도 확인하지 않아요
        org.mockito.Mockito.verifyNoInteractions(tokens);
    }

    @Test
    void 유효한_출입증은_소문자_bearer_여도_안_세요() {
        CommunityAnonLimit limit = limit(1);
        for (int i = 0; i < 5; i++) {
            call(limit, "203.0.113.1", "bearer good");
            call(limit, "203.0.113.1", "Bearer good");
        }
        // 주소의 한도는 그대로 남아 있어요
        call(limit, "203.0.113.1", null);
        assertLimited(() -> call(limit, "203.0.113.1", null));
    }

    @Test
    void 만료_폐기_가짜_출입증은_주소로_세요() {
        CommunityAnonLimit limit = limit(1);
        call(limit, "203.0.113.1", "Bearer revoked-or-expired");
        assertLimited(() -> call(limit, "203.0.113.1", "Bearer x"));
        assertLimited(() -> call(limit, "203.0.113.1", "Basic good"));
    }

    @Test
    void 사진_보기는_출입증이_있어도_세요() {
        CommunityAnonLimit limit = limit(1);
        limit.check(request("203.0.113.1", "GET", "/api/community/images/1", "Bearer good"), response);
        assertThatThrownBy(() -> limit.check(
                request("203.0.113.1", "GET", "/api/community/images/2", "Bearer good"), response))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 링크_미리보기_og_주소도_출입증이_있어도_세요() {
        CommunityAnonLimit limit = limit(1);
        limit.check(request("203.0.113.1", "GET", "/api/community/og/recipes/1", "Bearer good"), response);
        assertThatThrownBy(() -> limit.check(
                request("203.0.113.1", "GET", "/api/community/og", "Bearer good"), response))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void IPv6_는_앞_64비트로_묶어요() {
        CommunityAnonLimit limit = limit(1);
        call(limit, "2001:db8:1:2:aaaa:bbbb:cccc:dddd", null);
        assertLimited(() -> call(limit, "2001:db8:1:2:1:2:3:4", null));
        assertThatCode(() -> call(limit, "2001:db8:1:3::1", null)).doesNotThrowAnyException();
        assertThat(CommunityAnonLimit.key("2001:db8:1:2:aaaa:bbbb:cccc:dddd"))
                .isEqualTo(CommunityAnonLimit.key("2001:db8:1:2::1"));
        assertThat(CommunityAnonLimit.key("203.0.113.9")).isEqualTo("203.0.113.9");
        assertThat(CommunityAnonLimit.key("not:an:address:zzzz")).isEqualTo("not:an:address:zzzz");
    }

    @Test
    void IP_글자가_아닌_값은_조회하지_않고_그대로() {
        assertThat(CommunityAnonLimit.key("a:b.example")).isEqualTo("a:b.example");
        assertThat(CommunityAnonLimit.key("fe80::1%eth0")).isEqualTo("fe80::1%eth0");
    }

    @Test
    void 키_상한이_차면_세지_않고_통과() {
        CommunityAnonLimit limit = limit(1);
        // 50,000 개 키를 채운 뒤에는 새 주소가 한도(1)를 넘어도 막지 않아요
        for (int i = 0; i < 50_000; i++) {
            call(limit, "10." + (i / 65536) + "." + ((i / 256) % 256) + "." + (i % 256), null);
        }
        call(limit, "198.51.100.1", null);
        assertThatCode(() -> call(limit, "198.51.100.1", null)).doesNotThrowAnyException();
        // 이미 있던 키는 계속 세요
        assertLimited(() -> call(limit, "10.0.0.0", null));
    }
}

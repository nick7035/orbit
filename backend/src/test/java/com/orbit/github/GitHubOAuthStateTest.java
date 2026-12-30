package com.orbit.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** GitHub 연결은 시작한 브라우저(쿠키)에서 돌아와야만 이어져요 */
class GitHubOAuthStateTest {

    private final GitHubClient github = mock(GitHubClient.class);
    private final GitHubAccountService service = new GitHubAccountService(mock(GitHubAccountRepository.class), github,
            new TokenCrypto("test-token-key", "unused"), mock(ApplicationEventPublisher.class),
            mock(com.orbit.common.auth.UserTokens.class), mock(com.orbit.auth.LoginMethods.class),
            "client-id", "client-secret");

    private record Begun(String state, String nonce) {
    }

    private Begun begin() {
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        when(github.authorizeUrl(any(), any(), state.capture())).thenReturn("https://github.example/authorize");
        GitHubAccountService.Start start = service.start(1L, "http://localhost:5173", "/me");
        return new Begun(state.getValue(), start.nonce());
    }

    @Test
    void 쿠키가_없거나_다르면_토큰을_바꾸지_않고_거절해요() {
        Begun begun = begin();
        for (String cookie : new String[] {null, "", "0".repeat(18)}) {
            assertThat(service.callback("code", begun.state(), null, cookie)).startsWith("/me?github=error&reason=");
        }
        verify(github, never()).exchangeCode(any(), any(), any(), any());
    }

    @Test
    void 돌아갈_주소에_공백_한글_제어문자가_있으면_기본_화면으로() {
        assertThat(GitHubAccountService.safeReturnTo("/teams/1/code?repo=2")).isEqualTo("/teams/1/code?repo=2");
        for (String bad : new String[] {"/a b", "/팀", "/a\r\nSet-Cookie:x", "/a\u007f"}) {
            assertThat(GitHubAccountService.safeReturnTo(bad)).as(bad).isEqualTo("/me");
        }
    }

    @Test
    void 쿠키가_같으면_다음_단계로_가요() {
        Begun begun = begin();
        assertThat(service.callback(null, begun.state(), "access_denied", begun.nonce())).isEqualTo("/me?github=cancelled");
    }
}

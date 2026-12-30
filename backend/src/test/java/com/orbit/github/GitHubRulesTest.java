package com.orbit.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;

/** GitHub 연동 규칙: 토큰 암호화, 저장소 이름 읽기, 돌아갈 주소 */
class GitHubRulesTest {

    private final TokenCrypto crypto = new TokenCrypto("", "test-jwt-secret-0123456789-0123456789");

    @Test
    void 토큰은_암호화했다가_다시_읽을_수_있어요() {
        String enc = crypto.encrypt("gho_secret");
        assertThat(enc).startsWith("v1:").doesNotContain("gho_secret");
        assertThat(crypto.encrypt("gho_secret")).isNotEqualTo(enc); // 매번 다른 값
        assertThat(crypto.decrypt(enc)).isEqualTo("gho_secret");
    }

    @Test
    void 키가_다르면_못_읽어요() {
        TokenCrypto other = new TokenCrypto("", "another-secret-0123456789-0123456789");
        assertThat(other.decrypt(crypto.encrypt("gho_secret"))).isNull();
        assertThat(crypto.decrypt("garbage")).isNull();
    }

    @Test
    void 서명이_맞는지_확인해요() {
        String sig = crypto.sign("hello");
        assertThat(crypto.verify("hello", sig)).isTrue();
        assertThat(crypto.verify("hellO", sig)).isFalse();
        assertThat(crypto.verify("hello", null)).isFalse();
    }

    @Test
    void 저장소는_여러_모양으로_적어도_돼요() {
        assertThat(RepoService.parse("octocat/hello-world")).containsExactly("octocat", "hello-world");
        assertThat(RepoService.parse("https://github.com/octocat/hello-world.git")).containsExactly("octocat", "hello-world");
        assertThat(RepoService.parse("git@github.com:octocat/hello.world.git")).containsExactly("octocat", "hello.world");
        assertThat(RepoService.parse(" https://github.com/octocat/hello-world/ ")).containsExactly("octocat", "hello-world");
        assertThatThrownBy(() -> RepoService.parse("https://gitlab.com/a/b")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> RepoService.parse("justname")).isInstanceOf(BusinessException.class);
    }

    @Test
    void 연결이_끝나면_같은_사이트_안으로만_돌아가요() {
        assertThat(GitHubAccountService.safeReturnTo("/teams/1/code")).isEqualTo("/teams/1/code");
        assertThat(GitHubAccountService.safeReturnTo("https://evil.example")).isEqualTo("/me");
        assertThat(GitHubAccountService.safeReturnTo("//evil.example")).isEqualTo("/me");
        assertThat(GitHubAccountService.safeReturnTo(null)).isEqualTo("/me");
    }

    @Test
    void 파일_지문은_git_과_같아요() {
        // git hash-object 로 확인한 값: printf 'hello\n' | git hash-object --stdin
        assertThat(GitHubClient.blobSha("hello\n")).isEqualTo("ce013625030ba8dba906f756967f9e9ca394464a");
    }
}

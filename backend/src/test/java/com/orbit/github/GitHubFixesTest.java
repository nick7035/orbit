package com.orbit.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.realtime.ServerNotice;

/** 보호 브랜치 기본값·가리키는 브랜치 이름·돌아갈 주소·협업자 상태 */
class GitHubFixesTest {

    private static TeamRepoRepository.TeamRepo repo(String defaultBranch, String raw) {
        return new TeamRepoRepository.TeamRepo(1, 1, "acme", "app", defaultBranch, null, null, null, raw);
    }

    @Test
    void 기본_브랜치가_develop_이면_main_과_master_를_모두_보호해요() {
        assertThat(BranchPolicy.parse(null, "develop")).containsExactly("main", "develop", "master");
        assertThat(BranchPolicy.parse(null, "master")).containsExactly("master", "develop");
        assertThat(BranchPolicy.parse(null, "main")).containsExactly("main", "develop");
        assertThat(BranchPolicy.parse("main", "develop")).containsExactly("main");
    }

    @Test
    void 이미_있는_브랜치_이름은_한글과_대문자도_돼요() {
        assertThat(BranchPolicy.checkRef(" Feature/로그인 ")).isEqualTo("Feature/로그인");
        assertThat(BranchPolicy.checkRef("v1.2_a-b")).isEqualTo("v1.2_a-b");
    }

    @Test
    void 주소를_벗어날_수_있는_브랜치_이름은_막아요() {
        for (String bad : new String[] {null, "", "  ", "a/../b", ".", "..", "a//b", "/a", "a/", ".hidden", "a/.b",
                "a.lock", "a.lock/b", "a..b", "a@{1}", "a\u0001b", "a b", "a~1", "a^", "a:b", "a?", "a*", "a[0]",
                "a\\b", "a.", "x".repeat(256)}) {
            assertThatThrownBy(() -> BranchPolicy.checkRef(bad)).as(String.valueOf(bad))
                    .isInstanceOf(BusinessException.class).hasMessage("브랜치 이름이 올바르지 않아요.");
        }
    }

    @Test
    void 새_브랜치_이름도_조각의_lock_과_끝의_점을_막아요() {
        for (String bad : new String[] {"a.lock/b", "a.", "feature/a."}) {
            assertThatThrownBy(() -> BranchPolicy.checkName(bad)).as(bad).isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void 다른_서버가_보호_목록을_바꾸면_기억을_지워요() {
        TeamRepoRepository repos = mock(TeamRepoRepository.class);
        when(repos.findById(1)).thenReturn(Optional.of(repo("main", null)), Optional.of(repo("main", "release")));
        BranchPolicy policy = new BranchPolicy(repos);
        assertThat(policy.isProtected(1L, "release")).isFalse();

        policy.onServerNotice(new ServerNotice("다른 알림", Map.of("repoId", 1)));
        assertThat(policy.isProtected(1L, "release")).isFalse();
        policy.onServerNotice(new ServerNotice("branch-policy", Map.of("repoId", 1)));
        assertThat(policy.isProtected(1L, "release")).isTrue();
    }

    @Test
    void 주소로_못_읽는_돌아갈_곳은_내_정보로() {
        assertThat(GitHubAccountService.safeReturnTo("/teams/1/code")).isEqualTo("/teams/1/code");
        for (String bad : new String[] {"/a%zz", "/a{b}", "/a\"b", "/a<b", "//evil.com", "https://evil.com"}) {
            assertThat(GitHubAccountService.safeReturnTo(bad)).as(bad).isEqualTo("/me");
        }
    }

    @Test
    void 결과_값은_조각_앞에_붙여요() {
        assertThat(GitHubAccountService.withQuery("/a#top", "github=ok")).isEqualTo("/a?github=ok#top");
        assertThat(GitHubAccountService.withQuery("/a?x=1#top", "github=ok")).isEqualTo("/a?x=1&github=ok#top");
        assertThat(URI.create(GitHubAccountService.withQuery("/a", "github=ok")).getQuery()).isEqualTo("github=ok");
    }

    @Test
    void 계정_이름이_없는_팀원은_연결_안_됨으로_보여요() {
        TeamRepoRepository repos = mock(TeamRepoRepository.class);
        when(repos.find(1, 1)).thenReturn(Optional.of(repo("main", null)));
        TeamLookup teams = mock(TeamLookup.class);
        when(teams.members(1)).thenReturn(List.of(new TeamLookup.UserBrief(5, "팀원", null)));
        when(teams.isMember(1, 5)).thenReturn(true);
        GitHubAccountRepository accountRepo = mock(GitHubAccountRepository.class);
        GitHubAccountRepository.Account account = mock(GitHubAccountRepository.Account.class);
        when(account.userId()).thenReturn(5L);
        when(accountRepo.findAll(anyList())).thenReturn(List.of(account));
        GitHubClient github = mock(GitHubClient.class);
        when(github.pendingInvitees(anyString(), anyString())).thenReturn(List.of("someone"));
        GitHubAccountService accounts = mock(GitHubAccountService.class);
        when(accounts.tokenOrNull(5)).thenReturn("token");

        var list = new CollaboratorService(repos, accountRepo, accounts, github, teams).list(1, 1, 5);

        assertThat(list).extracting(CollaboratorService.MemberStatus::state).containsExactly("NOT_CONNECTED");
    }
}

package com.orbit.code;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.time.Clock;
import java.util.Optional;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.github.BranchPolicy;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.TeamRepoRepository;
import com.orbit.team.TeamAccess;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.orbit.github.GitHubClient.CommitInfo;

/** 브랜치 지도: 커밋 합치기·그리는 순서·브랜치 고르기 */
class BranchGraphServiceTest {

    static CommitInfo c(String sha, String date, String... parents) {
        return new CommitInfo(sha, List.of(parents), "msg " + sha, "작성자", "", "", "2026-11-27T" + date + ":00Z");
    }

    static List<String> shas(List<CommitInfo> l) {
        return l.stream().map(CommitInfo::sha).toList();
    }

    @Test
    void 두_브랜치의_같은_커밋은_하나로_합치고_최근_것부터() {
        // main: m2 → m1 → a,   feature: f2 → f1 → m1
        List<CommitInfo> main = List.of(c("m2", "10:00", "m1"), c("m1", "08:00", "a"), c("a", "07:00"));
        List<CommitInfo> feature = List.of(c("f2", "09:30", "f1"), c("f1", "09:00", "m1"), c("m1", "08:00", "a"));

        List<CommitInfo> out = BranchGraphService.order(List.of(main, feature));

        assertThat(shas(out)).containsExactly("m2", "f2", "f1", "m1", "a");
    }

    @Test
    void 시각이_뒤죽박죽이어도_자식이_부모보다_먼저() {
        // 부모(p) 시각이 자식(k)보다 늦게 적혀 있어도 (시계가 틀린 PC 에서 커밋)
        List<CommitInfo> l = List.of(c("k", "08:00", "p"), c("p", "12:00", "r"), c("r", "07:00"));

        assertThat(shas(BranchGraphService.order(List.of(l)))).containsExactly("k", "p", "r");
    }

    @Test
    void 머지_커밋은_두_부모보다_먼저() {
        List<CommitInfo> l = List.of(c("merge", "12:00", "x", "y"), c("x", "11:00", "base"), c("y", "10:00", "base"),
                c("base", "09:00"));

        List<String> out = shas(BranchGraphService.order(List.of(l)));

        assertThat(out.getFirst()).isEqualTo("merge");
        assertThat(out.indexOf("base")).isGreaterThan(out.indexOf("x")).isGreaterThan(0);
        assertThat(out.indexOf("base")).isGreaterThan(out.indexOf("y"));
    }

    @Test
    void 받은_범위_밖의_부모는_그대로_둔다() {
        List<CommitInfo> l = List.of(c("top", "10:00", "older-not-fetched"));

        List<CommitInfo> out = BranchGraphService.order(List.of(l));

        assertThat(shas(out)).containsExactly("top");
        assertThat(out.getFirst().parents()).containsExactly("older-not-fetched");
    }

    @Test
    void 브랜치는_main_develop_PR_나머지_순서로_최대_20개() {
        List<String> all = new ArrayList<>(List.of("zeta", "develop", "main", "feature/pr", "alpha"));
        IntStream.range(0, 30).forEach(i -> all.add("feature/x" + String.format("%02d", i)));

        List<String> picked = BranchGraphService.pick(all, "main", "develop", List.of("feature/pr", "gone"));

        assertThat(picked).hasSize(BranchGraphService.MAX_BRANCHES);
        assertThat(picked.subList(0, 4)).containsExactly("main", "develop", "feature/pr", "alpha");
        assertThat(picked).doesNotContain("gone");
    }

    @Test
    void 기억은_회원마다_따로이고_연결은_매번_확인해요() {
        TeamRepoRepository repos = mock(TeamRepoRepository.class);
        when(repos.find(1, 2)).thenReturn(Optional.of(
                new TeamRepoRepository.TeamRepo(2, 1, "acme", "app", "main", null, null, null, null)));
        GitHubAccountService accounts = mock(GitHubAccountService.class);
        when(accounts.token(10)).thenReturn("a");
        when(accounts.token(11)).thenReturn("b");
        GitHubClient github = mock(GitHubClient.class);
        BranchGraphService graph = new BranchGraphService(repos, mock(CodeDocRepository.class), accounts, github,
                new BranchPolicy(repos), mock(TeamAccess.class), Clock.systemUTC());

        graph.graph(1, 2, 10, false);
        graph.graph(1, 2, 10, false);
        graph.graph(1, 2, 11, false);

        verify(github, times(1)).branches("a", "acme/app");
        verify(github, times(1)).branches("b", "acme/app");
        verify(accounts, times(2)).token(10);

        when(accounts.token(10)).thenThrow(new BusinessException(ErrorCode.INVALID_INPUT, "연결이 끊겼어요"));
        assertThatThrownBy(() -> graph.graph(1, 2, 10, false)).hasMessage("연결이 끊겼어요");
    }
}

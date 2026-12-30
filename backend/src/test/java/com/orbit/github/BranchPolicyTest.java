package com.orbit.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;

/** 보호 브랜치·PR 기본 대상·브랜치 이름 규칙 */
class BranchPolicyTest {

    private final BranchPolicy policy = new BranchPolicy(null);

    private static TeamRepoRepository.TeamRepo repo(String defaultBranch, String raw) {
        return new TeamRepoRepository.TeamRepo(1, 1, "acme", "app", defaultBranch, null, null, null, raw);
    }

    @Test
    void 기본값은_main_과_develop() {
        assertThat(policy.protectedOf(repo("main", null))).containsExactly("main", "develop");
        assertThat(policy.isProtected(repo("main", null), "feature/login")).isFalse();
    }

    @Test
    void GitHub_기본_브랜치를_develop_으로_바꿔도_main_은_보호돼요() {
        assertThat(policy.protectedOf(repo("develop", null))).containsExactly("main", "develop", "master");
        assertThat(BranchPolicy.finalBranch("develop", List.of("develop", "main"))).isEqualTo("main");
        assertThat(BranchPolicy.finalBranch("develop", List.of("develop", "master"))).isEqualTo("master");
        assertThat(BranchPolicy.finalBranch("main", List.of("main", "develop"))).isEqualTo("main");
        assertThat(policy.prBase(repo("develop", null), List.of("main", "develop"), "develop")).isEqualTo("main");
        assertThat(policy.prBase(repo("develop", null), List.of("main", "develop"), "feature/a")).isEqualTo("develop");
    }

    @Test
    void 팀이_정한_목록을_따르고_빈_값이면_보호하지_않아요() {
        assertThat(policy.protectedOf(repo("main", " main , release "))).containsExactly("main", "release");
        assertThat(policy.protectedOf(repo("main", ""))).isEmpty();
    }

    @Test
    void PR_기본_대상은_develop_이_있으면_develop() {
        assertThat(policy.prBase(repo("main", null), List.of("main", "develop", "feature/a"), "feature/a")).isEqualTo("develop");
        assertThat(policy.prBase(repo("main", null), List.of("main", "develop"), "develop")).isEqualTo("main");
        assertThat(policy.prBase(repo("main", null), List.of("main", "feature/a"), "feature/a")).isEqualTo("main");
    }

    @Test
    void 브랜치_이름_규칙() {
        assertThat(BranchPolicy.checkName(" feature/login ")).isEqualTo("feature/login");
        assertThat(BranchPolicy.checkName("fix/upload-size_2")).isEqualTo("fix/upload-size_2");
        for (String bad : new String[] {"", "Feature/Login", "feature//a", "/a", "a/", "a..b", "a.lock", "한글", "a b"}) {
            assertThatThrownBy(() -> BranchPolicy.checkName(bad)).as(bad).isInstanceOf(BusinessException.class);
        }
    }
}

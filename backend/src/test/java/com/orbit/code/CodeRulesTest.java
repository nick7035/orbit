package com.orbit.code;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;

/** 실시간 코딩 규칙: 파일 경로, 커밋 메시지의 #번호, 글자가 아닌 파일 */
class CodeRulesTest {

    @Test
    void 경로는_앞의_슬래시와_공백을_정리해요() {
        assertThat(CodeService.normalizePath("  /src/App.jsx ")).isEqualTo("src/App.jsx");
        assertThat(CodeService.normalizePath("README.md")).isEqualTo("README.md");
    }

    @Test
    void 위험하거나_이상한_경로는_거절해요() {
        for (String bad : new String[] {"", "/", "../etc/passwd", "src/../x", "a//b", "src\\x.js", "src/", ".git/config", ".GIT/config", "a/.Git/x",
                "a/ b", "a\u0000b"}) {
            assertThatThrownBy(() -> CodeService.normalizePath(bad)).as(bad).isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void 같은_저장소의_브랜치만_지워요() {
        assertThat(CodeBranchService.sameRepo("Team/Orbit", "team/orbit")).isTrue();
        assertThat(CodeBranchService.sameRepo("fork/orbit", "team/orbit")).isFalse();
        assertThat(CodeBranchService.sameRepo(null, "team/orbit")).isFalse();
    }

    @Test
    void 완료_번호와_연결_번호를_골라내요() {
        String msg = "로그인 화면 완료 #3, fix #4 그리고 #7 참고. Closes #8, #9 완료";
        assertThat(CodeGitService.closeNumbers(msg)).containsExactlyInAnyOrder(3, 4, 8, 9);
        assertThat(CodeGitService.refNumbers(msg)).containsExactly(3, 4, 7, 8, 9);
    }

    @Test
    void 그림이나_압축_파일은_글자_파일이_아니에요() {
        assertThat(CodeGitService.isBinaryPath("assets/logo.PNG")).isTrue();
        assertThat(CodeGitService.isBinaryPath("lib/app.jar")).isTrue();
        assertThat(CodeGitService.isBinaryPath("src/App.jsx")).isFalse();
        assertThat(CodeGitService.isBinaryPath("Dockerfile")).isFalse();
        assertThat(CodeGitService.isBinaryPath(".gitignore")).isFalse();
    }

    @Test
    void 다른_줄을_고치면_자동으로_합쳐지고_같은_줄이면_충돌이에요() {
        String base = "a\nb\nc\nd\ne\n";
        Merge3.Result clean = Merge3.merge(base, "A\nb\nc\nd\ne\n", "a\nb\nc\nd\nE\n", "Orbit", "GitHub");
        assertThat(clean.clean()).isTrue();
        assertThat(clean.text).isEqualTo("A\nb\nc\nd\nE\n");
        Merge3.Result conflict = Merge3.merge(base, "a\nB1\nc\nd\ne\n", "a\nB2\nc\nd\ne\n", "Orbit", "GitHub");
        assertThat(conflict.clean()).isFalse();
        assertThat(Merge3.hasMarkers(conflict.text)).isTrue();
    }

    @Test
    void 충돌_표시는_줄_처음에_순서대로_있을_때만이에요() {
        assertThat(Merge3.hasMarkers("a\n<<<<<<< 내 변경\nx\n=======\ny\n>>>>>>> 들어온 변경\nb")).isTrue();
        assertThat(Merge3.hasMarkers("a\r\n<<<<<<< a\r\nx\r\n=======\r\ny\r\n>>>>>>> b\r\n")).isTrue();
        assertThat(Merge3.hasMarkers("제목\n=======\n본문")).isFalse();
        assertThat(Merge3.hasMarkers("x <<<<<<< a\n x=======\n >>>>>>> b")).isFalse();
        assertThat(Merge3.hasMarkers(">>>>>>> b\n=======\n<<<<<<< a\n")).isFalse();
        assertThat(Merge3.hasMarkers("")).isFalse();
        assertThat(Merge3.hasMarkers(null)).isFalse();
    }

    @Test
    void 닫히지_않은_표시가_많은_큰_파일도_빨리_끝나요() {
        String text = "<<<<<<< a\n=======\n".repeat(20_000);
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertThat(Merge3.hasMarkers(text)).isFalse());
    }
}

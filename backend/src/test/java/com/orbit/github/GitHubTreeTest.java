package com.orbit.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;

/** GitHub 이 파일 목록을 잘라 보내도(truncated) 전체를 모으거나, 못 모으면 그만둬요 */
class GitHubTreeTest {

    private static Map<String, Object> entry(String type, String path, String sha) {
        return Map.of("type", type, "path", path, "sha", sha, "size", 3);
    }

    private final List<String> asked = new ArrayList<>();

    private final GitHubClient.TreeFetch truncated = (sha, recursive) -> {
        asked.add(sha + (recursive ? "*" : ""));
        if (recursive) {
            return Map.of("truncated", true, "tree", List.of(entry("blob", "a.txt", "1")));
        }
        return switch (sha) {
            case "root" -> Map.of("tree", List.of(entry("blob", "a.txt", "1"), entry("tree", "src", "s"),
                    entry("commit", "lib", "sub")));
            case "s" -> Map.of("tree", List.of(entry("tree", "deep", "d"), entry("blob", "b.js", "2")));
            default -> Map.of("tree", List.of(entry("blob", "c.js", "3")));
        };
    };

    @Test
    void 잘렸으면_폴더를_하나씩_읽어_전체를_모아요() {
        List<GitHubClient.RemoteFile> files = GitHubClient.collectFiles("root", truncated, 100, 100);

        assertThat(files).extracting(GitHubClient.RemoteFile::path).containsExactly("a.txt", "src/b.js", "src/deep/c.js");
        assertThat(asked).containsExactly("root*", "root", "s", "d"); // submodule 은 안 열어요
    }

    @Test
    void 안_잘렸으면_한_번만_읽어요() {
        List<GitHubClient.RemoteFile> files = GitHubClient.collectFiles("root",
                (sha, recursive) -> Map.of("truncated", false, "tree", List.of(entry("blob", "x/y.txt", "1"))), 1, 100);

        assertThat(files).extracting(GitHubClient.RemoteFile::path).containsExactly("x/y.txt");
    }

    @Test
    void 상한을_넘으면_그만둬요() {
        assertThatThrownBy(() -> GitHubClient.collectFiles("root", truncated, 3, 100))
                .isInstanceOf(BusinessException.class).hasMessageContaining("너무 커서");
        assertThatThrownBy(() -> GitHubClient.collectFiles("root", truncated, 100, 2))
                .isInstanceOf(BusinessException.class).hasMessageContaining("너무 커서");
        assertThatThrownBy(() -> GitHubClient.collectFiles("root",
                (sha, recursive) -> Map.of("truncated", true, "tree", List.of()), 100, 100))
                .isInstanceOf(BusinessException.class);
    }
}

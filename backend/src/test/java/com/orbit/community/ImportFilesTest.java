package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.orbit.github.GitHubClient.RemoteFile;

class ImportFilesTest {

    private static RemoteFile file(String path) {
        return new RemoteFile(path, "sha", 10, "100644");
    }

    private static List<String> picked(String... paths) {
        return ImportFiles.pick(Arrays.stream(paths).map(ImportFilesTest::file).toList()).setups().stream()
                .map(f -> f.kind() + " " + f.file().path()).toList();
    }

    @Test
    void 종류별_경로를_골라요() {
        assertThat(picked("CLAUDE.md", ".claude/CLAUDE.md", "AGENTS.md", "GEMINI.md", ".cursorrules",
                ".windsurfrules", ".github/copilot-instructions.md", ".cursor/rules/a.mdc", ".cursor/rules/x/y.md",
                ".mcp.json", ".cursor/mcp.json", ".vscode/mcp.json", ".claude/agents/review.md",
                ".claude/skills/deploy/SKILL.md", "DESIGN.md", "docs/DESIGN.md"))
                .containsExactlyInAnyOrder("RULE_FILE CLAUDE.md", "RULE_FILE .claude/CLAUDE.md", "RULE_FILE AGENTS.md",
                        "RULE_FILE GEMINI.md", "RULE_FILE .cursorrules", "RULE_FILE .windsurfrules",
                        "RULE_FILE .github/copilot-instructions.md", "RULE_FILE .cursor/rules/a.mdc",
                        "RULE_FILE .cursor/rules/x/y.md", "MCP .mcp.json", "MCP .cursor/mcp.json",
                        "MCP .vscode/mcp.json", "SUBAGENT .claude/agents/review.md",
                        "SKILL .claude/skills/deploy/SKILL.md", "DESIGN_DOC DESIGN.md", "DESIGN_DOC docs/DESIGN.md");
    }

    @Test
    void 이름은_대소문자를_가리지_않고_깊이를_지켜요() {
        assertThat(picked("claude.md", "Agents.MD", "gemini.md", "design.md", "apps/web/src/CLAUDE.md"))
                .containsExactly("RULE_FILE Agents.MD", "RULE_FILE claude.md", "RULE_FILE gemini.md",
                        "RULE_FILE apps/web/src/CLAUDE.md", "DESIGN_DOC design.md");
        assertThat(picked("a/b/c/d/CLAUDE.md", "a/b/c/d/AGENTS.md", "sub/GEMINI.md", "sub/.mcp.json",
                ".claude/agents/x/deep.md", ".claude/skills/SKILL.md", ".claude/skills/a/b/SKILL.md",
                ".cursor/rules/a.txt", "other/DESIGN.md", "README.md")).isEmpty();
    }

    @Test
    void 빌드_폴더와_개인_메모와_바로_가기는_빼요() {
        assertThat(picked("node_modules/a/CLAUDE.md", "vendor/CLAUDE.md", "dist/CLAUDE.md", "build/CLAUDE.md",
                ".next/CLAUDE.md", "target/CLAUDE.md", "CLAUDE.local.md", "CLAUDE.LOCAL.md", ".claude/agents/a.local.md",
                ".cursor/rules/me.local")).isEmpty();
        assertThat(ImportFiles.pick(List.of(new RemoteFile("CLAUDE.md", "s", 1, "120000"))).setups()).isEmpty();
    }

    @Test
    void 종류_깊이_이름_순으로_20개까지() {
        assertThat(picked("DESIGN.md", ".mcp.json", "z/CLAUDE.md", "b/CLAUDE.md", "CLAUDE.md"))
                .containsExactly("RULE_FILE CLAUDE.md", "RULE_FILE b/CLAUDE.md", "RULE_FILE z/CLAUDE.md",
                        "MCP .mcp.json", "DESIGN_DOC DESIGN.md");

        List<RemoteFile> many = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            many.add(file(".claude/agents/a%02d.md".formatted(i)));
        }
        ImportFiles.Picked result = ImportFiles.pick(many);
        assertThat(result.setups()).hasSize(20);
        assertThat(result.more()).isEqualTo(3);
    }

    @Test
    void 긴_이름은_앞을_자르고_이모지를_반으로_자르지_않아요() {
        assertThat(ImportFiles.name("frontend/CLAUDE.md")).isEqualTo("frontend/CLAUDE.md");
        String longPath = "a".repeat(150) + "/CLAUDE.md";
        assertThat(ImportFiles.name(longPath)).hasSize(100).startsWith("…").endsWith("/CLAUDE.md");
        // 자르는 자리가 이모지 한가운데가 되게
        String emoji = "a".repeat(10) + "😀" + "b".repeat(98);
        assertThat(ImportFiles.name(emoji)).isEqualTo("…" + "b".repeat(98));
    }

    @Test
    void 웹_주소() {
        assertThat(ImportFiles.blobUrl("kim", "app", "feature/x", "내 문서/a b+c.md"))
                .isEqualTo("https://github.com/kim/app/blob/feature/x/%EB%82%B4%20%EB%AC%B8%EC%84%9C/a%20b%2Bc.md");
        assertThat(ImportFiles.blobUrl("kim", "app", "main", "a/../b.md")).isNull();
        assertThat(ImportFiles.blobUrl("kim", "app", "main", "a//b.md")).isNull();
        assertThat(ImportFiles.blobUrl("kim", "app", "..", "b.md")).isNull();
        assertThat(ImportFiles.blobUrl("kim", "app", "main", "a".repeat(500))).isNull();
        assertThat(ImportFiles.blobUrl("kim/x", "app", "main", "b.md")).isNull();
        assertThat(ImportFiles.blobUrl("kim", "a?b", "main", "b.md")).isNull();
    }
}

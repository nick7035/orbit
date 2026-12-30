package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.orbit.github.GitHubClient.RemoteFile;

class StackDetectTest {

    private static List<String> dependency(String name) {
        return StackDetect.detect(Map.of("package.json", "{\"dependencies\":{\"" + name + "\":\"1\"}}"));
    }

    @Test
    void package_json_의_키() {
        Map<String, String> table = Map.ofEntries(Map.entry("react", "React"), Map.entry("next", "Next.js"),
                Map.entry("vite", "Vite"), Map.entry("typescript", "TypeScript"),
                Map.entry("tailwindcss", "Tailwind CSS"), Map.entry("@supabase/supabase-js", "Supabase"),
                Map.entry("firebase", "Firebase"), Map.entry("firebase-admin", "Firebase"),
                Map.entry("pg", "PostgreSQL"), Map.entry("postgres", "PostgreSQL"), Map.entry("express", "Node.js"),
                Map.entry("fastify", "Node.js"), Map.entry("@nestjs/core", "Node.js"), Map.entry("koa", "Node.js"),
                Map.entry("hono", "Node.js"), Map.entry("vue", "Vue"), Map.entry("svelte", "Svelte"));
        table.forEach((key, stack) -> assertThat(dependency(key)).as(key).containsExactly(stack));
        assertThat(StackDetect.detect(Map.of("web/package.json", "\uFEFF{\"devDependencies\":{\"vite\":\"1\"}}")))
                .containsExactly("Vite");
        assertThat(dependency("React")).isEmpty();
    }

    @Test
    void 자바와_파이썬은_대소문자를_가리지_않아요() {
        for (String name : List.of("pom.xml", "build.gradle", "build.gradle.kts")) {
            assertThat(StackDetect.detect(Map.of(name, "Spring-Boot PostgreSQL")))
                    .containsExactly("PostgreSQL", "Spring Boot");
        }
        assertThat(StackDetect.detect(Map.of("requirements.txt", "Django==5"))).containsExactly("Python", "Django");
        assertThat(StackDetect.detect(Map.of("pyproject.toml", "FastAPI flask")))
                .containsExactly("Python", "FastAPI", "Flask");
        assertThat(StackDetect.detect(Map.of("requirements.txt", ""))).containsExactly("Python");
    }

    @Test
    void 깨진_JSON_과_객체가_아닌_칸은_건너뛰고_중복은_없어요() {
        assertThat(StackDetect.detect(Map.of("package.json", "{깨짐", "a/package.json",
                "{\"dependencies\":[\"react\"],\"devDependencies\":{\"vite\":\"1\"}}", "b/package.json",
                "{\"dependencies\":{\"vite\":\"1\",\"react\":\"1\"}}"))).containsExactly("React", "Vite");
        assertThat(StackDetect.detect(Map.of("package.json", "[]"))).isEmpty();
    }

    @Test
    void 읽을_파일은_얕은_것부터_6개() {
        List<RemoteFile> files = List.of("a/b/c/package.json", "a/b/package.json", "node_modules/x/package.json",
                        "c/pom.xml", "b/build.gradle", "a/build.gradle.kts", "requirements.txt", "pyproject.toml",
                        "package.json", "readme.md").stream()
                .map(p -> new RemoteFile(p, "s", 1, "100644")).toList();
        assertThat(StackDetect.manifests(files)).extracting(RemoteFile::path).containsExactly("package.json",
                "pyproject.toml", "requirements.txt", "a/build.gradle.kts", "b/build.gradle", "c/pom.xml");
        assertThat(StackDetect.manifests(List.of(new RemoteFile("package.json", "s", 1, "120000")))).isEmpty();
    }
}

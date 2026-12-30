package com.orbit.community;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.orbit.github.GitHubClient.RemoteFile;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 저장소의 설명 파일(package.json 등)을 보고 기술 스택을 찾아요 */
final class StackDetect {

    private static final int MAX_MANIFESTS = 6;
    private static final int MAX_DEPTH = 2;
    /** 화면의 COUNT_MAX.stacks 와 같아요 */
    private static final int MAX_STACKS = 20;
    private static final Set<String> NAMES = Set.of("package.json", "pom.xml", "build.gradle", "build.gradle.kts",
            "requirements.txt", "pyproject.toml");
    /** 결과에 담는 순서. 이름은 화면의 catalog.js 와 같게 써요 */
    private static final List<String> ORDER = List.of("React", "Next.js", "Vite", "TypeScript", "Tailwind CSS",
            "Supabase", "Firebase", "PostgreSQL", "Node.js", "Vue", "Svelte", "Spring Boot", "Python", "Django",
            "FastAPI", "Flask");
    private static final Map<String, String> PACKAGES = Map.ofEntries(
            Map.entry("react", "React"), Map.entry("next", "Next.js"), Map.entry("vite", "Vite"),
            Map.entry("typescript", "TypeScript"), Map.entry("tailwindcss", "Tailwind CSS"),
            Map.entry("@supabase/supabase-js", "Supabase"), Map.entry("firebase", "Firebase"),
            Map.entry("firebase-admin", "Firebase"), Map.entry("pg", "PostgreSQL"),
            Map.entry("postgres", "PostgreSQL"), Map.entry("express", "Node.js"), Map.entry("fastify", "Node.js"),
            Map.entry("@nestjs/core", "Node.js"), Map.entry("koa", "Node.js"), Map.entry("hono", "Node.js"),
            Map.entry("vue", "Vue"), Map.entry("svelte", "Svelte"));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private StackDetect() {
    }

    /** 읽어 볼 파일: 얕은 것부터 6개까지 */
    static List<RemoteFile> manifests(List<RemoteFile> files) {
        return files.stream()
                .filter(f -> NAMES.contains(fileName(f.path())) && ImportFiles.depth(f.path()) <= MAX_DEPTH
                        && !ImportFiles.skipped(f))
                .sorted(Comparator.comparingInt((RemoteFile f) -> ImportFiles.depth(f.path()))
                        .thenComparing(RemoteFile::path))
                .limit(MAX_MANIFESTS)
                .toList();
    }

    /** contents: 경로 → 읽은 내용 */
    static List<String> detect(Map<String, String> contents) {
        Set<String> found = new HashSet<>();
        contents.forEach((path, content) -> {
            String name = fileName(path);
            if (name.equals("package.json")) {
                packageJson(content, found);
                return;
            }
            String lower = content.toLowerCase(Locale.ROOT);
            if (name.equals("requirements.txt") || name.equals("pyproject.toml")) {
                found.add("Python");
                for (String framework : List.of("Django", "FastAPI", "Flask")) {
                    if (lower.contains(framework.toLowerCase(Locale.ROOT))) {
                        found.add(framework);
                    }
                }
            } else {
                if (lower.contains("spring-boot")) {
                    found.add("Spring Boot");
                }
                if (lower.contains("postgresql")) {
                    found.add("PostgreSQL");
                }
            }
        });
        return ORDER.stream().filter(found::contains).limit(MAX_STACKS).toList();
    }

    private static void packageJson(String content, Set<String> found) {
        JsonNode root;
        try {
            root = JSON.readTree(content.startsWith("\uFEFF") ? content.substring(1) : content);
        } catch (JacksonException e) {
            return;
        }
        for (String section : List.of("dependencies", "devDependencies")) {
            JsonNode dependencies = root.path(section);
            if (dependencies.isObject()) {
                PACKAGES.forEach((key, stack) -> {
                    if (dependencies.has(key)) {
                        found.add(stack);
                    }
                });
            }
        }
    }

    private static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }
}

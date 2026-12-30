package com.orbit.community;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.orbit.github.GitHubClient.RemoteFile;

/** 저장소 파일 목록에서 설정 파일을 고르고 GitHub 웹 주소를 만들어요 */
final class ImportFiles {

    static final int MAX_SETUPS = 20;
    private static final int MAX_NAME = 100;
    private static final int MAX_URL = 500;
    private static final Set<String> SKIP_FOLDERS =
            Set.of("node_modules", ".git", "vendor", "dist", "build", ".next", "target");
    private static final Pattern OWNER = Pattern.compile("[A-Za-z0-9-]{1,39}");
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final Pattern SUBAGENT = Pattern.compile("\\.claude/agents/[^/]+\\.md");
    private static final Pattern SKILL = Pattern.compile("\\.claude/skills/[^/]+/SKILL\\.md");

    /** 위에 있는 종류가 먼저예요 */
    enum Kind {
        RULE_FILE, MCP, SUBAGENT, SKILL, DESIGN_DOC
    }

    record Found(RemoteFile file, Kind kind) {
    }

    /** setups 는 앞의 20개, more 는 남은 수 */
    record Picked(List<Found> setups, int more) {
    }

    private ImportFiles() {
    }

    static Picked pick(List<RemoteFile> files) {
        List<Found> found = new ArrayList<>();
        for (RemoteFile file : files) {
            if (skipped(file)) {
                continue;
            }
            Kind kind = kindOf(file.path());
            if (kind != null) {
                found.add(new Found(file, kind));
            }
        }
        found.sort(Comparator.comparing(Found::kind)
                .thenComparingInt((Found f) -> depth(f.file().path()))
                .thenComparing(f -> f.file().path()));
        int shown = Math.min(found.size(), MAX_SETUPS);
        return new Picked(List.copyOf(found.subList(0, shown)), found.size() - shown);
    }

    /** 내려받은 것 · 빌드 결과 폴더, 개인 메모(.local), 바로 가기는 보지 않아요 */
    static boolean skipped(RemoteFile file) {
        if ("120000".equals(file.mode())) {
            return true;
        }
        String[] parts = file.path().split("/");
        for (String part : parts) {
            if (SKIP_FOLDERS.contains(part)) {
                return true;
            }
        }
        String name = parts[parts.length - 1].toLowerCase(Locale.ROOT);
        return name.contains(".local.") || name.endsWith(".local");
    }

    static int depth(String path) {
        return (int) path.chars().filter(c -> c == '/').count();
    }

    static Kind kindOf(String path) {
        int slash = path.lastIndexOf('/');
        String folder = path.substring(0, slash + 1);
        String name = path.substring(slash + 1).toLowerCase(Locale.ROOT);
        if (((name.equals("claude.md") || name.equals("agents.md")) && depth(path) <= 3)
                || (folder.isEmpty() && name.equals("gemini.md"))
                || path.equals(".cursorrules") || path.equals(".windsurfrules")
                || path.equals(".github/copilot-instructions.md")
                || (path.startsWith(".cursor/rules/") && (path.endsWith(".mdc") || path.endsWith(".md")))) {
            return Kind.RULE_FILE;
        }
        if (path.equals(".mcp.json") || path.equals(".cursor/mcp.json") || path.equals(".vscode/mcp.json")) {
            return Kind.MCP;
        }
        if (SUBAGENT.matcher(path).matches()) {
            return Kind.SUBAGENT;
        }
        if (SKILL.matcher(path).matches()) {
            return Kind.SKILL;
        }
        if (name.equals("design.md") && (folder.isEmpty() || folder.equals("docs/"))) {
            return Kind.DESIGN_DOC;
        }
        return null;
    }

    /** 설정 이름: 경로 그대로. 100자를 넘으면 … 뒤에 뒤쪽을 남겨요 (글자를 반으로 자르지 않게) */
    static String name(String path) {
        if (path.length() <= MAX_NAME) {
            return path;
        }
        int start = path.length() - (MAX_NAME - 1);
        if (Character.isLowSurrogate(path.charAt(start))) {
            start++;
        }
        return "…" + path.substring(start);
    }

    /** 공개 저장소의 파일 웹 주소. 만들 수 없으면 null */
    static String blobUrl(String owner, String name, String branch, String path) {
        if (!OWNER.matcher(owner).matches() || !REPO.matcher(name).matches()
                || name.equals(".") || name.equals("..")) {
            return null;
        }
        String encodedBranch = encode(branch);
        String encodedPath = encode(path);
        if (encodedBranch == null || encodedPath == null) {
            return null;
        }
        String url = "https://github.com/" + owner + "/" + name + "/blob/" + encodedBranch + "/" + encodedPath;
        return url.length() > MAX_URL ? null : url;
    }

    private static String encode(String value) {
        List<String> out = new ArrayList<>();
        for (String part : value.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                return null;
            }
            out.add(URLEncoder.encode(part, StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return String.join("/", out);
    }
}

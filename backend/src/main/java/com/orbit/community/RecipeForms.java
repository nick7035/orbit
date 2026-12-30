package com.orbit.community;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import com.orbit.community.CommunityDtos.PromptForm;
import com.orbit.community.CommunityDtos.RecipeForm;
import com.orbit.community.CommunityDtos.RoleForm;
import com.orbit.community.CommunityDtos.SetupForm;

/**
 * 올리기·고치기 form 검사. 순서: 글자·길이·개수({@link #checkLimits}) → 비밀 키({@link #scanFields}) →
 * 정리와 필수 칸·링크·값({@link #clean}).
 */
final class RecipeForms {

    static final int MAX_IMAGES = 8;
    static final int MAX_ROLES = 10;

    static final Set<String> EFFORTS = Set.of("LOW", "MEDIUM", "HIGH", "MAX");
    static final Set<String> CATEGORIES = Set.of("GAME", "WEBSITE", "APP", "ETC");
    private static final Set<String> PLANS = Set.of("SUBSCRIPTION", "API", "FREE");
    private static final Set<String> EXPERIENCES = Set.of("FIRST", "SOME", "DEVELOPER");
    private static final Set<String> KINDS =
            Set.of("MCP", "SKILL", "RULE_FILE", "SUBAGENT", "PLUGIN", "DESIGN_DOC", "REFERENCE");

    private RecipeForms() {
    }

    static void checkLimits(RecipeForm f) {
        Checks c = new Checks();
        c.text("title", f.title(), 80);
        c.text("category", f.category(), 20);
        c.text("siteUrl", f.siteUrl(), 500);
        c.text("repoUrl", f.repoUrl(), 500);
        names(c, "tools", f.tools(), 10);
        names(c, "models", f.models(), 10);
        names(c, "stacks", f.stacks(), 20);
        c.text("effort", f.effort(), 20);
        c.text("plan", f.plan(), 20);
        c.text("costNote", f.costNote(), 100);
        c.text("durationNote", f.durationNote(), 40);
        c.text("experience", f.experience(), 20);
        c.text("workflow", f.workflow(), 2000);
        c.text("deployNote", f.deployNote(), 1000);
        c.text("envNames", f.envNames(), 1000);
        c.text("stuckNote", f.stuckNote(), 2000);
        c.text("stuckBad", f.stuckBad(), 4000);
        c.text("stuckFixed", f.stuckFixed(), 4000);
        items(c, "prompts", f.prompts(), 50, (at, p) -> {
            c.text(at + ".body", p.body(), 10000);
            c.text(at + ".resultNote", p.resultNote(), 500);
        });
        items(c, "setups", f.setups(), 30, (at, s) -> {
            c.text(at + ".kind", s.kind(), 20);
            c.text(at + ".name", s.name(), 100);
            c.text(at + ".note", s.note(), 500);
            c.text(at + ".content", s.content(), 30000);
            c.text(at + ".url", s.url(), 500);
            c.text(at + ".source", s.source(), 200);
        });
        items(c, "roles", f.roles(), MAX_ROLES, (at, r) -> {
            c.text(at + ".role", r.role(), 40);
            c.text(at + ".tool", r.tool(), 40);
            c.text(at + ".model", r.model(), 40);
            c.text(at + ".effort", r.effort(), 20);
            c.text(at + ".note", r.note(), 200);
        });
        List<String> confirmed = f.confirmedWarnings();
        if (confirmed != null) {
            if (confirmed.size() > 100) {
                c.add("confirmedWarnings", "확인한 곳이 너무 많아요");
            } else if (confirmed.stream().anyMatch(t -> t == null || t.length() > 100)) {
                c.add("confirmedWarnings", "확인한 곳을 다시 골라 주세요");
            }
        }
        List<String> tokens = f.imageTokens();
        if (tokens != null) {
            if (tokens.size() > MAX_IMAGES) {
                c.add("imageTokens", "사진은 " + MAX_IMAGES + "장까지 올릴 수 있어요");
            } else if (tokens.stream().anyMatch(t -> t == null || !Checks.storable(t))) {
                c.add("imageTokens", "사진을 다시 골라 주세요");
            }
        }
        c.throwIfAny();
    }

    static void names(Checks c, String field, List<String> values, int max) {
        items(c, field, values, max, (at, value) -> c.text(at, value, 40));
    }

    /** 개수를 먼저 보고(넘으면 안을 안 봐요), 빈 항목(null)은 칸 오류 */
    private static <T> void items(Checks c, String field, List<T> values, int max, BiConsumer<String, T> each) {
        if (values == null) {
            return;
        }
        if (values.size() > max) {
            c.add(field, max + "개까지 넣을 수 있어요");
            return;
        }
        for (int i = 0; i < values.size(); i++) {
            String at = field + "[" + i + "]";
            if (values.get(i) == null) {
                c.add(at, "빈 항목이 있어요");
            } else {
                each.accept(at, values.get(i));
            }
        }
    }

    /** 사람이 쓴 모든 칸과 링크 (칸 이름 → 공백을 지우기 전 글). checkLimits 를 통과한 form 만 */
    static List<SecretScan.Text> scanFields(RecipeForm f) {
        List<SecretScan.Text> out = new ArrayList<>();
        BiConsumer<String, String> add = (field, value) -> {
            if (value != null) {
                out.add(new SecretScan.Text(field, value));
            }
        };
        add.accept("title", f.title());
        add.accept("siteUrl", f.siteUrl());
        add.accept("repoUrl", f.repoUrl());
        each(f.tools(), (i, v) -> add.accept("tools[" + i + "]", v));
        each(f.models(), (i, v) -> add.accept("models[" + i + "]", v));
        each(f.stacks(), (i, v) -> add.accept("stacks[" + i + "]", v));
        add.accept("costNote", f.costNote());
        add.accept("durationNote", f.durationNote());
        add.accept("workflow", f.workflow());
        add.accept("deployNote", f.deployNote());
        add.accept("envNames", f.envNames());
        add.accept("stuckNote", f.stuckNote());
        add.accept("stuckBad", f.stuckBad());
        add.accept("stuckFixed", f.stuckFixed());
        each(f.prompts(), (i, p) -> {
            add.accept("prompts[" + i + "].body", p.body());
            add.accept("prompts[" + i + "].resultNote", p.resultNote());
        });
        each(f.setups(), (i, s) -> {
            String at = "setups[" + i + "].";
            add.accept(at + "name", s.name());
            add.accept(at + "note", s.note());
            add.accept(at + "content", s.content());
            add.accept(at + "url", s.url());
            add.accept(at + "source", s.source());
        });
        each(f.roles(), (i, r) -> {
            String at = "roles[" + i + "].";
            add.accept(at + "role", r.role());
            add.accept(at + "tool", r.tool());
            add.accept(at + "model", r.model());
            add.accept(at + "note", r.note());
        });
        return out;
    }

    private static <T> void each(List<T> values, BiConsumer<Integer, T> action) {
        if (values != null) {
            for (int i = 0; i < values.size(); i++) {
                action.accept(i, values.get(i));
            }
        }
    }

    /**
     * 공백·중복을 정리하고 필수 칸·링크·값을 봐요. 돌려주는 form 의 목록은 null 이 아니에요.
     * needCategory: 새로 올릴 때는 카테고리가 꼭 있어야 해요 (고치기는 비어 있으면 있던 값을 둬요)
     */
    static RecipeForm clean(RecipeForm f, boolean needCategory) {
        Checks c = new Checks();
        String title = Checks.line(f.title());
        if (title == null) {
            c.add("title", "제목을 써 주세요");
        }
        String category = choice(c, "category", f.category(), CATEGORIES);
        if (category == null && needCategory) {
            c.add("category", "카테고리를 골라 주세요. 고르는 칸이 안 보이면 새로고침해 주세요");
        }
        String siteUrl = link(c, "siteUrl", f.siteUrl());
        String repoUrl = link(c, "repoUrl", f.repoUrl());
        // 고른 도구 · 모델에 역할 줄의 것을 더해요. 대소문자만 다르면 먼저 나온 표기 하나로 (역할 줄도 그 표기로)
        Map<String, String> toolNames = names(f.tools());
        Map<String, String> modelNames = names(f.models());
        List<RoleForm> roles = new ArrayList<>();
        each(f.roles(), (i, r) -> {
            String at = "roles[" + i + "].";
            String role = Checks.line(r.role());
            if (role == null) {
                c.add(at + "role", "역할 이름을 써 주세요");
            } else {
                c.singleLine(at + "role", role);
            }
            String tool = oneLine(c, at + "tool", r.tool());
            String model = oneLine(c, at + "model", r.model());
            if (tool == null && model == null) {
                c.add(at + "model", "도구나 모델 중 하나는 적어 주세요");
            }
            String note = oneLine(c, at + "note", r.note());
            String roleEffort = choice(c, at + "effort", r.effort(), EFFORTS);
            roles.add(new RoleForm(role, join(toolNames, tool), join(modelNames, model), roleEffort, note));
        });
        List<String> tools = List.copyOf(toolNames.values());
        List<String> models = List.copyOf(modelNames.values());
        if (tools.isEmpty()) {
            c.add("tools", "도구를 하나 이상 골라 주세요");
        } else if (tools.size() > 10) {
            c.add("tools", "역할에 적은 것까지 합쳐 10개까지 넣을 수 있어요");
        }
        if (models.isEmpty()) {
            c.add("models", "모델을 하나 이상 골라 주세요");
        } else if (models.size() > 10) {
            c.add("models", "역할에 적은 것까지 합쳐 10개까지 넣을 수 있어요");
        }
        String effort = choice(c, "effort", f.effort(), EFFORTS);
        String plan = choice(c, "plan", f.plan(), PLANS);
        String experience = choice(c, "experience", f.experience(), EXPERIENCES);
        if (f.promptCount() != null && (f.promptCount() < 1 || f.promptCount() > 100000)) {
            c.add("promptCount", "1에서 100000 사이로 써 주세요");
        }

        List<PromptForm> prompts = new ArrayList<>();
        each(f.prompts(), (i, p) -> {
            String body = Checks.block(p.body());
            if (body == null) {
                c.add("prompts[" + i + "].body", "프롬프트를 써 주세요");
            }
            prompts.add(new PromptForm(body, Checks.block(p.resultNote())));
        });
        if (prompts.isEmpty()) {
            c.add("prompts", "프롬프트를 하나 이상 써 주세요");
        }

        List<SetupForm> setups = new ArrayList<>();
        each(f.setups(), (i, s) -> {
            String at = "setups[" + i + "].";
            String kind = choice(c, at + "kind", s.kind(), KINDS);
            if (kind == null) {
                c.add(at + "kind", "종류를 골라 주세요");
            }
            String name = Checks.line(s.name());
            if (name == null) {
                c.add(at + "name", "이름을 써 주세요");
            }
            setups.add(new SetupForm(kind, name, Checks.block(s.note()), setupContent(s.content()),
                    link(c, at + "url", s.url()), Checks.line(s.source())));
        });

        List<String> tokens = f.imageTokens() == null ? List.of() : List.copyOf(new LinkedHashSet<>(f.imageTokens()));
        if (Checks.line(f.siteUrl()) == null && Checks.line(f.repoUrl()) == null && tokens.isEmpty()) {
            c.add("siteUrl", "사이트 링크, 저장소 링크, 사진 중 하나는 있어야 해요");
        }
        c.throwIfAny();

        return new RecipeForm(title, category, siteUrl, repoUrl, tools, models, dedupe(f.stacks()), effort, plan,
                Checks.line(f.costNote()), Checks.line(f.durationNote()), f.promptCount(), experience,
                Checks.block(f.workflow()), Checks.block(f.deployNote()), Checks.block(f.envNames()),
                Checks.block(f.stuckNote()), Checks.block(f.stuckBad()), Checks.block(f.stuckFixed()),
                prompts, setups, roles, tokens, f.confirmedWarnings(), f.baseUpdatedAt());
    }

    /**
     * 설정 내용: 줄바꿈을 \n 으로 통일하고 끝 공백을 화면(JS trimEnd)과 같은 기준으로 지워요.
     * 같은 내용이 다른 확인 지문이 되지 않게 하려는 거예요.
     */
    static String setupContent(String value) {
        if (value == null) {
            return null;
        }
        String s = value.replace("\r\n", "\n").replace('\r', '\n');
        int end = s.length();
        while (end > 0 && isJsSpace(s.charAt(end - 1))) {
            end--;
        }
        return end == 0 ? null : s.substring(0, end);
    }

    /** JS 의 trim 이 지우는 글자: Character.isWhitespace 에 더해 NBSP · BOM · 줄 · 문단 구분자 · 유니코드 공백 */
    private static boolean isJsSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF' || c == '\u00A0'
                || c == '\u2028' || c == '\u2029';
    }

    /** 앞뒤 공백과 대소문자만 다른 중복을 지워요 (먼저 쓴 것이 남아요) */
    static List<String> dedupe(List<String> values) {
        return List.copyOf(names(values).values());
    }

    /** 소문자 → 먼저 쓴 표기 (순서 그대로) */
    private static Map<String, String> names(List<String> values) {
        Map<String, String> out = new LinkedHashMap<>();
        if (values != null) {
            for (String value : values) {
                String s = Checks.line(value);
                if (s != null) {
                    out.putIfAbsent(s.toLowerCase(Locale.ROOT), s);
                }
            }
        }
        return out;
    }

    /** 이름을 목록에 더하고(없을 때만) 목록에 있는 표기를 돌려줘요. 비면 null */
    private static String join(Map<String, String> names, String value) {
        return value == null ? null : names.computeIfAbsent(value.toLowerCase(Locale.ROOT), k -> value);
    }

    /** 한 줄 칸: 앞뒤 공백을 지우고, 줄바꿈이 있으면 칸 오류 */
    private static String oneLine(Checks c, String field, String value) {
        String s = Checks.line(value);
        if (s != null) {
            c.singleLine(field, s);
        }
        return s;
    }

    static String choice(Checks c, String field, String value, Set<String> allowed) {
        String s = Checks.line(value);
        if (s != null && !allowed.contains(s)) {
            c.add(field, "고를 수 없는 값이에요");
        }
        return s;
    }

    private static String link(Checks c, String field, String value) {
        String s = Checks.line(value);
        if (s != null && !isLink(s)) {
            c.add(field, "http:// 또는 https:// 로 시작하는 주소를 써 주세요");
        }
        return s;
    }

    /** http(s):// 로 시작하고, 호스트가 있고, 포트가 맞고, 공백·제어 문자가 없어요. 한글 주소도 받아요 */
    static boolean isLink(String url) {
        int start;
        if (url.regionMatches(true, 0, "http://", 0, 7)) {
            start = 7;
        } else if (url.regionMatches(true, 0, "https://", 0, 8)) {
            start = 8;
        } else {
            return false;
        }
        if (url.chars().anyMatch(ch -> Character.isWhitespace(ch) || Character.isSpaceChar(ch)
                || Character.isISOControl(ch))) {
            return false;
        }
        int end = start;
        while (end < url.length() && "/?#\\".indexOf(url.charAt(end)) < 0) {
            end++;
        }
        String host = url.substring(start, end);
        host = host.substring(host.lastIndexOf('@') + 1);
        if (host.startsWith("[")) {
            int close = host.indexOf(']');
            return close > 1 && isPort(host.substring(close + 1));
        }
        int colon = host.indexOf(':');
        return colon < 0 ? !host.isEmpty() : colon > 0 && isPort(host.substring(colon));
    }

    /** 호스트 뒤: 없거나 ":" 또는 ":숫자"(0~65535). 브라우저가 여는 주소와 같게 봐요 */
    private static boolean isPort(String rest) {
        if (rest.isEmpty()) {
            return true;
        }
        String digits = rest.substring(1).replaceFirst("^0+(?=.)", "");
        return rest.charAt(0) == ':' && digits.length() <= 5 && digits.chars().allMatch(ch -> ch >= '0' && ch <= '9')
                && (digits.isEmpty() || Integer.parseInt(digits) <= 65535);
    }
}

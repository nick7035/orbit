package com.orbit.community;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.Prompt;
import com.orbit.community.CommunityDtos.Role;
import com.orbit.community.RecipeRepository.Row;
import com.orbit.community.RecipeRepository.SetupRow;

/**
 * 발사할 때 설계도 원문을 한 번 더 걸러서 "걸러진 자료"를 만들어요 (설계 4-5).
 * 파일 · 카드 · 알림 · 미리보기 · 결과는 모두 이 자료만 써요. 키 값 · 걸린 글자는 어디에도 담지 않아요.
 */
final class FollowSafe {

    /** 넣지 못한 이유. REVIEW 는 확인 전 · 거절 · 알 수 없는 값을 모두 하나로 (비공개 내용을 알려 주지 않게) */
    enum Reason {
        REVIEW, SECRET, HIDDEN
    }

    static final String SKIPPED_STEP = "내용을 넣지 않은 단계예요";
    static final String SKIPPED_PROMPT = "비밀 키로 보이는 값이나 보이지 않는 글자가 있어서 넣지 않았어요";

    /** 프롬프트 한 개. 걸렸으면 body 는 안내 글, skipped = true. warn 은 비밀번호처럼 보이는 값이 있을 수 있다는 표시 */
    record SafePrompt(int number, String body, String resultNote, boolean skipped, boolean warn) {
    }

    /** 설정 한 개. skip 이 있으면 이름 · 종류 말고는 모두 null 이에요 */
    record SafeSetup(int number, String kind, String name, String note, String content, String url, String source,
                     Reason skip, boolean warn, boolean caution, boolean rejected) {

        boolean hasContent() {
            return skip == null && content != null && !content.isBlank();
        }
    }

    /** 역할 한 줄. effort 는 이름(낮음 · 보통 · 높음 · 최대)이고, 칸이 걸렸거나 비었으면 null */
    record SafeRole(String role, String tool, String model, String effort, String note) {
    }

    record Safe(long recipeId, String title, List<String> tools, List<String> models, List<String> stacks,
                String siteUrl, String repoUrl, String envNames, String deployNote, String stuckNote,
                String stuckBad, String stuckFixed, List<String> steps, List<SafePrompt> prompts,
                List<SafeSetup> setups, List<SafeRole> roles) {

        int skippedPrompts() {
            return (int) prompts.stream().filter(SafePrompt::skipped).count();
        }
    }

    private enum Verdict {
        OK, WARN, HIDDEN, SECRET
    }

    private FollowSafe() {
    }

    static Safe of(long recipeId, Row r, List<Prompt> prompts, List<SetupRow> setups, List<Role> roles) {
        String title = r.title() == null ? "" : r.title().strip();
        if (title.isEmpty() || blocked(check(title))) {
            title = "설계도 " + recipeId;
        }
        List<String> steps = new ArrayList<>();
        for (String step : FollowCards.steps(r.workflow())) {
            steps.add(blocked(check(step)) ? SKIPPED_STEP : step);
        }
        List<SafePrompt> safePrompts = new ArrayList<>();
        for (int i = 0; i < prompts.size(); i++) {
            Prompt p = prompts.get(i);
            Verdict body = check(p.body());
            if (blocked(body)) {
                safePrompts.add(new SafePrompt(i + 1, SKIPPED_PROMPT, null, true, false));
            } else {
                safePrompts.add(new SafePrompt(i + 1, p.body() == null ? "" : p.body(), clean(p.resultNote()), false,
                        body == Verdict.WARN));
            }
        }
        List<SafeSetup> safeSetups = new ArrayList<>();
        for (int i = 0; i < setups.size(); i++) {
            safeSetups.add(setup(i + 1, setups.get(i)));
        }
        List<SafeRole> safeRoles = new ArrayList<>();
        for (Role role : roles) {
            SafeRole safe = role(role);
            if (safe != null) {
                safeRoles.add(safe);
            }
        }
        return new Safe(recipeId, title, cleanAll(r.tools()), cleanAll(r.models()), cleanAll(r.stacks()),
                clean(r.siteUrl()), clean(r.repoUrl()), clean(r.envNames()), clean(r.deployNote()),
                clean(r.stuckNote()), clean(r.stuckBad()), clean(r.stuckFixed()), List.copyOf(steps),
                List.copyOf(safePrompts), List.copyOf(safeSetups), List.copyOf(safeRoles));
    }

    private static final Map<String, String> EFFORT_NAMES =
            Map.of("LOW", "낮음", "MEDIUM", "보통", "HIGH", "높음", "MAX", "최대");

    /** 칸마다 걸러요. 이름이 걸리면 줄을 빼고, 도구와 모델이 모두 비어도 빼요 */
    private static SafeRole role(Role r) {
        String name = clean(unbom(r.role()));
        String tool = clean(unbom(r.tool()));
        String model = clean(unbom(r.model()));
        if (name == null || name.isBlank() || (blankToNull(tool) == null && blankToNull(model) == null)) {
            return null;
        }
        return new SafeRole(name.strip(), blankToNull(tool), blankToNull(model),
                r.effort() == null ? null : EFFORT_NAMES.get(r.effort()), blankToNull(clean(unbom(r.note()))));
    }

    /** 맨 앞의 BOM 하나는 떼요 (글 가운데에 있으면 숨긴 글자라 걸러요) */
    private static String unbom(String text) {
        return text != null && text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static SafeSetup setup(int number, SetupRow s) {
        String rawName = s.name() == null ? "" : s.name();
        Verdict nameVerdict = check(rawName);
        String name = blocked(nameVerdict) || rawName.isBlank() ? "설정 " + number : rawName;
        boolean rejected = "REJECTED".equals(s.review());
        // 확인 대상이 아니거나(null) 승인된 것만 내용을 봐요. 그 밖의 값은 모두 막아요
        if (s.review() != null && !"APPROVED".equals(s.review())) {
            return skipped(number, s.kind(), name, Reason.REVIEW, rejected);
        }
        Verdict note = check(s.note());
        Verdict content = check(s.content());
        Verdict url = check(s.url());
        Verdict source = check(s.source());
        List<Verdict> all = List.of(nameVerdict, note, content, url, source);
        if (all.contains(Verdict.SECRET)) {
            return skipped(number, s.kind(), name, Reason.SECRET, rejected);
        }
        if (all.contains(Verdict.HIDDEN)) {
            return skipped(number, s.kind(), name, Reason.HIDDEN, rejected);
        }
        boolean caution = "RULE_FILE".equals(s.kind()) || "SUBAGENT".equals(s.kind());
        return new SafeSetup(number, s.kind(), name, s.note(), s.content(), s.url(), s.source(), null,
                all.contains(Verdict.WARN), caution, rejected);
    }

    private static SafeSetup skipped(int number, String kind, String name, Reason reason, boolean rejected) {
        return new SafeSetup(number, kind, name, null, null, null, null, reason, false, false, rejected);
    }

    private static boolean blocked(Verdict v) {
        return v == Verdict.SECRET || v == Verdict.HIDDEN;
    }

    /** 걸리면 null (그 칸만 빼요) */
    private static String clean(String text) {
        return text == null || blocked(check(text)) ? null : text;
    }

    private static List<String> cleanAll(List<String> values) {
        List<String> out = new ArrayList<>();
        if (values != null) {
            for (String v : values) {
                String c = clean(v);
                if (c != null) {
                    out.add(c);
                }
            }
        }
        return List.copyOf(out);
    }

    /** 칸 하나를 따로 봐요. 검사에서 예외가 나면 발사를 멈춰요 (예외 글에 값을 넣지 않아요) */
    private static Verdict check(String text) {
        if (text == null || text.isEmpty()) {
            return Verdict.OK;
        }
        try {
            boolean warn = false;
            for (SecretScan.Finding f : SecretScan.scan(List.of(new SecretScan.Text("value", text)))) {
                if (f.level() == SecretScan.Level.BLOCK) {
                    return Verdict.SECRET;
                }
                warn = true;
            }
            if (HiddenText.found(text)) {
                return Verdict.HIDDEN;
            }
            return warn ? Verdict.WARN : Verdict.OK;
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "안전 검사를 하지 못해서 발사를 멈췄어요");
        }
    }
}

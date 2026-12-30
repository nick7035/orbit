package com.orbit.community;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 걸러진 설계도를 카드 한 장과 체크리스트로 만들어요. */
final class FollowCards {

    static final int MAX_ITEMS = 50;
    static final int ITEM_MAX = 200;
    static final int TITLE_MAX = 200;   // tasks.title
    static final int DESC_MAX = 5000;   // TaskDtos 의 @Size(max = 5000)
    static final String SETUP_TITLE = "설계도의 설정 확인하기";

    /** 설정 종류 이름표. 화면 lib/labels.js 의 SETUP_KINDS 와 같은 글자로 맞춰요 */
    static final Map<String, String> SETUP_LABELS = Map.of(
            "MCP", "MCP", "SKILL", "스킬", "RULE_FILE", "규칙 파일", "SUBAGENT", "서브에이전트",
            "PLUGIN", "플러그인", "DESIGN_DOC", "설계 문서", "REFERENCE", "참고 자료");

    private static final Pattern LINES = Pattern.compile("\\r\\n|\\r|\\n");
    /** ">" 는 앞뒤가 띄어져 있을 때만. 뒤가 숫자면 "60 > 30" 같은 비교라 나누지 않아요. 화면 lib/steps.js 와 같은 규칙 */
    private static final Pattern ARROWS = Pattern.compile("→|->|=>|⇒|\\s+>\\s+(?![\\s\\d])");
    /** 앞의 번호 · 글머리표. "1." 은 뒤에 공백이 있을 때만 (1.0 배포 는 그대로) */
    private static final Pattern BULLET = Pattern.compile(
            "^(?:\\d{1,3}\\.(?=\\s)|\\d{1,3}\\)|\\(\\d{1,3}\\)|[\\u2460-\\u2473]|[-*•·](?=\\s|$))\\s*");

    private FollowCards() {
    }

    /** 카드 하나 */
    record Card(String title, String description, List<String> items) {
    }

    /** 설정 한 줄 (내용 · 링크 · 출처는 담지 않아요) */
    record SetupItem(String kind, String name) {
    }

    /** 작업 순서를 단계로: 줄 + 화살표로 나누고, 앞의 번호 · 글머리표를 지우고, 빈 것은 버려요 */
    static List<String> steps(String workflow) {
        List<String> out = new ArrayList<>();
        if (workflow == null || workflow.isBlank()) {
            return out;
        }
        for (String line : LINES.split(workflow)) {
            for (String part : ARROWS.split(line.strip())) {
                String step = BULLET.matcher(part.strip()).replaceFirst("").strip();
                if (!step.isEmpty()) {
                    out.add(step);
                }
            }
        }
        return out;
    }

    /** 상세에 보여 줄 체크리스트 개수 */
    static int count(String workflow, int promptCount, boolean hasSetups) {
        int size = steps(workflow).size();
        return Math.min(MAX_ITEMS, size > 0 ? size : promptCount) + (hasSetups ? 1 : 0);
    }

    static Card one(String title, List<String> steps, List<String> prompts, List<SetupItem> setups, String source) {
        List<String> items = new ArrayList<>();
        List<String> sections = new ArrayList<>();
        List<String> longSteps = new ArrayList<>();
        for (int i = 0; i < Math.min(MAX_ITEMS, steps.size()); i++) {
            String step = clean(steps.get(i));
            if (length(step) > ITEM_MAX) {
                longSteps.add("- " + (i + 1) + ". " + step);
            }
            items.add(step.isEmpty() ? FollowSafe.SKIPPED_STEP : shorten(step));
        }
        if (!longSteps.isEmpty()) {
            sections.add("긴 작업 순서:\n" + String.join("\n", longSteps));
        }
        if (steps.size() > MAX_ITEMS) {
            sections.add("나머지 작업 순서:\n- " + String.join("\n- ",
                    steps.stream().skip(MAX_ITEMS).map(FollowCards::clean).toList()));
        }
        if (steps.isEmpty()) {
            for (int i = 0; i < Math.min(MAX_ITEMS, prompts.size()); i++) {
                String first = prompts.get(i).lines().map(FollowCards::clean)
                        .filter(line -> !line.isEmpty()).findFirst().orElse("");
                items.add(shorten("프롬프트 " + (i + 1) + (first.isEmpty() ? "" : ": " + first)));
            }
        }
        if (!setups.isEmpty()) {
            items.add(SETUP_TITLE);
            StringBuilder body = new StringBuilder("쓰는 설정:");
            for (SetupItem s : setups) {
                body.append("\n- [").append(SETUP_LABELS.getOrDefault(s.kind(), s.kind())).append("] ")
                        .append(s.name() == null ? "" : s.name().strip());
            }
            sections.add(body.toString());
        }
        return new Card(cut(title, TITLE_MAX), describe(String.join("\n\n", sections), null, source), items);
    }

    private static String clean(String text) {
        String value = text.strip();
        return value.startsWith("\uFEFF") ? value.substring(1).strip() : value;
    }

    private static String shorten(String text) {
        return length(text) > ITEM_MAX ? cut(text, ITEM_MAX - 1) + "…" : text;
    }

    /** 본문 + (안내 한 줄) + 출처 줄. 5000자를 넘으면 본문만 잘라 … 을 붙여요 (출처 줄은 남겨요) */
    static String describe(String body, String note, String source) {
        StringBuilder tail = new StringBuilder();
        if (note != null) {
            tail.append(note).append("\n\n");
        }
        tail.append(source);
        String main = body == null ? "" : body.strip();
        if (main.isEmpty()) {
            return cut(tail.toString(), DESC_MAX);
        }
        String sep = "\n\n";
        int room = DESC_MAX - length(tail.toString()) - sep.length();
        if (room <= 1) {
            return cut(tail.toString(), DESC_MAX);
        }
        if (length(main) > room) {
            main = cut(main, room - 1) + "…";
        }
        return main + sep + tail;
    }

    /** 글자(코드 포인트) 단위 길이. 이모지가 반쪽 나지 않게 */
    static int length(String s) {
        return s.codePointCount(0, s.length());
    }

    /** 코드 포인트 단위로 max 까지 */
    static String cut(String s, int max) {
        if (length(s) <= max) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, max));
    }
}

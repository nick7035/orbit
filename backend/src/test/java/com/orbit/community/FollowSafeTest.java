package com.orbit.community;

import static com.orbit.community.FollowTestData.KEY;
import static com.orbit.community.FollowTestData.RANDOM;
import static com.orbit.community.FollowTestData.ZWSP;
import static com.orbit.community.FollowTestData.prompt;
import static com.orbit.community.FollowTestData.row;
import static com.orbit.community.FollowTestData.safe;
import static com.orbit.community.FollowTestData.setup;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.orbit.community.CommunityDtos.Prompt;
import com.orbit.community.CommunityDtos.Role;
import com.orbit.community.FollowSafe.Reason;
import com.orbit.community.FollowSafe.Safe;
import com.orbit.community.RecipeRepository.SetupRow;

/** 발사 안전 검사 (설계 4-5). DB 없이 돌아요 */
class FollowSafeTest {

    private static List<SecretScan.Finding> blocks(String text) {
        return SecretScan.scan(List.of(new SecretScan.Text("f", text))).stream()
                .filter(f -> f.level() == SecretScan.Level.BLOCK).toList();
    }

    /** 걸러진 자료와 만든 파일 · 카드 전체를 한 글로 이어요 */
    private static String everything(Safe safe) {
        StringBuilder all = new StringBuilder();
        FollowFiles.Built built = FollowFiles.build(safe, "/community/blueprint/7");
        all.append(built.folderName()).append('\n');
        built.files().forEach(f -> all.append(f.name()).append('\n').append(f.text()).append('\n'));
        List<String> bodies = safe.prompts().stream().map(FollowSafe.SafePrompt::body).toList();
        var card = FollowCards.one(safe.title(), safe.steps(), bodies,
                safe.setups().stream().map(s -> new FollowCards.SetupItem(s.kind(), s.name())).toList(),
                "Launchpad 설계도 「" + safe.title() + "」 /community/blueprint/7");
        all.append(card.title()).append('\n').append(card.description()).append('\n');
        card.items().forEach(item -> all.append(item).append('\n'));
        return all.toString();
    }

    @Test
    void 제목에_키가_있으면_설계도_번호로() {
        Safe s = safe(row(KEY, "1. 만들기"), List.of(prompt("a")), List.of());
        assertThat(s.title()).isEqualTo("설계도 7");
        assertThat(everything(s)).doesNotContain(KEY).doesNotContain(RANDOM);
        assertThat(safe(row("멋진" + ZWSP + "제목", "1. 만들기"), List.of(prompt("a")), List.of()).title())
                .isEqualTo("설계도 7");
        assertThat(safe(row("멋진 제목", "1. 만들기"), List.of(prompt("a")), List.of()).title()).isEqualTo("멋진 제목");
    }

    @Test
    void 만든_순서_한_줄만_안내_글로_바뀌고_수는_그대로() {
        Safe s = safe(row("제목", "1. 화면\n2. 키는 " + KEY + " 야\n3. 배포"), List.of(prompt("a")), List.of());
        assertThat(s.steps()).containsExactly("화면", FollowSafe.SKIPPED_STEP, "배포");
        Safe hidden = safe(row("제목", "화면 → 서" + ZWSP + "버 → 배포"), List.of(prompt("a")), List.of());
        assertThat(hidden.steps()).containsExactly("화면", FollowSafe.SKIPPED_STEP, "배포");
    }

    @Test
    void 프롬프트_본문이_걸리면_그_자리만_안내_글() {
        Safe s = safe(row("제목", "1. 만들기"),
                List.of(prompt("첫째"), prompt("키 " + KEY), prompt("셋" + ZWSP), prompt("넷")), List.of());
        assertThat(s.prompts()).extracting(FollowSafe.SafePrompt::body)
                .containsExactly("첫째", FollowSafe.SKIPPED_PROMPT, FollowSafe.SKIPPED_PROMPT, "넷");
        assertThat(s.prompts()).extracting(FollowSafe.SafePrompt::number).containsExactly(1, 2, 3, 4);
        assertThat(s.skippedPrompts()).isEqualTo(2);
        assertThat(everything(s)).doesNotContain(KEY).doesNotContain(RANDOM).doesNotContain(ZWSP);
    }

    @Test
    void 프롬프트_결과_글이_걸리면_그_칸만_빠져요() {
        Safe s = safe(row("제목", "1. 만들기"), List.of(new Prompt("본문", "결과 " + KEY)), List.of());
        assertThat(s.prompts().getFirst().body()).isEqualTo("본문");
        assertThat(s.prompts().getFirst().resultNote()).isNull();
    }

    @Test
    void 다른_칸은_걸린_칸만_빠져요() {
        Safe s = safe(row("제목", "1. 만들기", "https://example.com/" + ZWSP, "ENV_A=" + KEY, "여기 배포",
                "막힘 " + KEY, "안됨" + ZWSP), List.of(prompt("a")), List.of());
        assertThat(s.siteUrl()).isNull();
        assertThat(s.envNames()).isNull();
        assertThat(s.stuckNote()).isNull();
        assertThat(s.stuckBad()).isNull();
        assertThat(s.deployNote()).isEqualTo("여기 배포");
        assertThat(everything(s)).doesNotContain(KEY).doesNotContain(ZWSP);
    }

    @Test
    void 도구_이름에_키가_있으면_그_항목만_빠져요() {
        Safe s = safe(FollowTestData.rowWithTools(row("제목", "1. 만들기"), List.of("Claude Code", KEY)),
                List.of(prompt("a")), List.of());
        assertThat(s.tools()).containsExactly("Claude Code");
    }

    @Test
    void 설정_칸마다_키나_숨긴_글자가_있으면_이름과_이유만() {
        List<SetupRow> setups = List.of(
                setup("SKILL", "이름", null, "본문 " + KEY, null, null, null),
                setup("SKILL", "이름", "메모 " + KEY, "본문", null, null, null),
                setup("SKILL", "이름", null, "본문", "https://a.com/?k=" + KEY, null, null),
                setup("SKILL", "이름", null, "본문", null, "출처 " + KEY, null),
                setup("SKILL", "이름", null, "본" + ZWSP + "문", null, null, "APPROVED"),
                setup("SKILL", "이름", "메" + ZWSP + "모", "본문", null, null, null));
        Safe s = safe(row("제목", "1. 만들기"), List.of(prompt("a")), setups);
        assertThat(s.setups()).extracting(FollowSafe.SafeSetup::skip).containsExactly(Reason.SECRET, Reason.SECRET,
                Reason.SECRET, Reason.SECRET, Reason.HIDDEN, Reason.HIDDEN);
        assertThat(s.setups()).allSatisfy(x -> {
            assertThat(x.content()).isNull();
            assertThat(x.note()).isNull();
            assertThat(x.url()).isNull();
            assertThat(x.source()).isNull();
        });
        assertThat(everything(s)).doesNotContain(KEY).doesNotContain(RANDOM).doesNotContain(ZWSP);
    }

    @Test
    void 비밀_키와_숨긴_글자가_같이_있으면_비밀_키_이유가_먼저() {
        Safe s = safe(row("제목", "1. 만들기"), List.of(prompt("a")),
                List.of(setup("SKILL", "이름", null, "x" + ZWSP + KEY, null, null, null)));
        assertThat(s.setups().getFirst().skip()).isEqualTo(Reason.SECRET);
    }

    @Test
    void 설정_이름이_걸리면_설정_번호로() {
        Safe s = safe(row("제목", "1. 만들기"), List.of(prompt("a")), List.of(
                setup("SKILL", "좋은 이름", "x", null), setup("SKILL", "이름 " + KEY, "x", null),
                setup("SKILL", "이름" + ZWSP, "x", "PENDING")));
        assertThat(s.setups()).extracting(FollowSafe.SafeSetup::name).containsExactly("좋은 이름", "설정 2", "설정 3");
        assertThat(everything(s)).doesNotContain(KEY).doesNotContain(ZWSP);
    }

    @Test
    void 확인_전과_거절은_내용에_키가_있어도_이유가_REVIEW() {
        Safe s = safe(row("제목", "1. 만들기"), List.of(prompt("a")), List.of(
                setup("MCP", "하나", "메모 " + KEY, "{\"k\":\"" + KEY + "\"}", "https://x.com/" + KEY, null, "PENDING"),
                setup("MCP", "둘", null, "본" + ZWSP + "문", null, null, "REJECTED"),
                setup("MCP", "셋", null, "본문", null, null, "ALIEN")));
        assertThat(s.setups()).extracting(FollowSafe.SafeSetup::skip).containsOnly(Reason.REVIEW);
        assertThat(s.setups()).allSatisfy(x -> {
            assertThat(x.content()).isNull();
            assertThat(x.note()).isNull();
            assertThat(x.url()).isNull();
            assertThat(x.source()).isNull();
        });
        assertThat(everything(s)).doesNotContain(KEY).doesNotContain("거절 이유 글");
    }

    @Test
    void 앞_칸에_키가_백_개_넘어도_뒤_칸의_키를_찾아요() {
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 150; i++) {
            many.append(KEY, 0, KEY.length() - 3).append(String.format("%03d", i)).append('\n');
        }
        List<Prompt> prompts = List.of(prompt(many.toString()), prompt("뒤 " + KEY));
        List<SetupRow> setups = List.of(setup("SKILL", "하나", null, many.toString(), null, null, null),
                setup("SKILL", "둘", null, "뒤 " + KEY, null, null, null));
        Safe s = safe(row("제목", "1. 만들기"), prompts, setups);
        assertThat(s.prompts()).allMatch(FollowSafe.SafePrompt::skipped);
        assertThat(s.setups()).allMatch(x -> x.skip() == Reason.SECRET);
        assertThat(everything(s)).doesNotContain(RANDOM);
    }

    @Test
    void 경고는_막지_않고_표시만() {
        String warn = "password = hunter2value99";
        assertThat(blocks(warn)).isEmpty();
        Safe s = safe(row("제목", "1. 만들기"), List.of(prompt(warn), prompt("깨끗해요")),
                List.of(setup("SKILL", "경고", null, warn, null, null, null),
                        setup("SKILL", "깨끗", null, "깨끗해요", null, null, null)));
        assertThat(s.prompts()).extracting(FollowSafe.SafePrompt::warn).containsExactly(true, false);
        assertThat(s.setups()).extracting(FollowSafe.SafeSetup::warn).containsExactly(true, false);
        FollowFiles.Built built = FollowFiles.build(s, "/u");
        String start = built.files().getFirst().text();
        String prompts = built.files().get(1).text();
        assertThat(start).contains(FollowFiles.WARN_TEXT);
        assertThat(prompts).contains(FollowFiles.WARN_TEXT);
        assertThat(built.files()).extracting(FollowFiles.File::text).anyMatch(t -> t.contains(warn));
    }

    @Test
    void 주의_표시는_규칙_파일과_서브에이전트만() {
        Safe s = safe(row("제목", "1. 만들기"), List.of(prompt("a")), List.of(
                setup("RULE_FILE", "CLAUDE.md", "규칙", "APPROVED"), setup("SUBAGENT", "a", "에이전트", "APPROVED"),
                setup("SKILL", "s", "스킬", null), setup("MCP", "m", "{}", "APPROVED"),
                setup("DESIGN_DOC", "d", "문서", null)));
        assertThat(s.setups()).extracting(FollowSafe.SafeSetup::caution)
                .containsExactly(true, true, false, false, false);
        FollowFiles.Built built = FollowFiles.build(s, "/u");
        assertThat(built.files()).filteredOn(FollowFiles.File::caution).hasSize(2);
        assertThat(built.files().getFirst().text()).contains(FollowFiles.CAUTION_TEXT);
    }

    @Test
    void 확인_전_규칙_파일과_서브에이전트는_빠지고_승인하면_들어가요() {
        Safe waiting = safe(row("제목", "1. 만들기"), List.of(prompt("a")), List.of(
                setup("RULE_FILE", "CLAUDE.md", "규칙", "PENDING"), setup("SUBAGENT", "a", "에이전트", "REJECTED")));
        assertThat(waiting.setups()).extracting(FollowSafe.SafeSetup::skip).containsOnly(Reason.REVIEW);
        assertThat(waiting.setups()).extracting(FollowSafe.SafeSetup::content).containsOnlyNulls();
        assertThat(FollowFiles.build(waiting, "/u").files()).extracting(FollowFiles.File::name)
                .containsExactly("시작하기.md", "프롬프트.md");
        Safe approved = safe(row("제목", "1. 만들기"), List.of(prompt("a")), List.of(
                setup("RULE_FILE", "CLAUDE.md", "규칙", "APPROVED")));
        assertThat(approved.setups().getFirst().skip()).isNull();
        assertThat(approved.setups().getFirst().caution()).isTrue();
    }

    @Test
    void 만든_파일_전체를_다시_검사해도_막힐_게_없어요() {
        List<SetupRow> setups = new ArrayList<>();
        for (String where : new String[] {"본문", "메모", "링크", "출처", "이름"}) {
            setups.add(setup("SKILL", where.equals("이름") ? "이름 " + KEY : "이름", where.equals("메모") ? KEY : null,
                    where.equals("본문") ? KEY : "내용", where.equals("링크") ? "https://a.com/" + KEY : null,
                    where.equals("출처") ? KEY : null, null));
        }
        Safe s = safe(row(KEY, KEY + "\n2. 둘", KEY, KEY, KEY, KEY, KEY), List.of(prompt(KEY), prompt("ok")), setups);
        FollowFiles.Built built = FollowFiles.build(s, "/community/blueprint/7");
        for (FollowFiles.File f : built.files()) {
            assertThat(blocks(f.text())).as(f.name()).isEmpty();
            assertThat(blocks(f.name())).isEmpty();
            assertThat(HiddenText.found(f.text())).as(f.name()).isFalse();
        }
        assertThat(everything(s)).doesNotContain(KEY).doesNotContain(RANDOM);
    }

    @Test
    void 같은_설계도는_같은_자료가_나와요() {
        List<SetupRow> setups = List.of(setup("SKILL", "a", "내용", null));
        assertThat(safe(row("제목", "1. 만들기"), List.of(prompt("a")), setups))
                .isEqualTo(safe(row("제목", "1. 만들기"), List.of(prompt("a")), setups));
        assertThat(safe(row("제목", "1. 만들기"), List.of(prompt("a")), setups))
                .isNotEqualTo(safe(row("제목", "1. 만들기"), List.of(prompt("b")), setups));
    }

    // ── 역할 ──

    private static Safe withRoles(Role... roles) {
        return safe(row("제목", "1. 만들기"), List.of(prompt("a")), List.of(), List.of(roles));
    }

    @Test
    void 역할_줄이_걸러진_자료에_들어가요() {
        Safe s = withRoles(new Role("검수", "Antigravity", "Gemini", "HIGH", "대조"), new Role("구현", "Codex", null, null, null));
        assertThat(s.roles()).hasSize(2);
        assertThat(s.roles().get(0).effort()).isEqualTo("높음");
        assertThat(s.roles().get(1).model()).isNull();
        assertThat(safe(row("제목", "1. 만들기"), List.of(prompt("a")), List.of()).roles()).isEmpty();
    }

    @Test
    void 이름에_키나_숨긴_글자가_있으면_줄을_빼요() {
        Safe s = withRoles(new Role(KEY, "Codex", null, null, null), new Role("구" + ZWSP + "현", "Codex", null, null, null),
                new Role("검수", "Codex", null, null, null));
        assertThat(s.roles()).extracting(FollowSafe.SafeRole::role).containsExactly("검수");
        assertThat(everything(s)).doesNotContain(KEY).doesNotContain(RANDOM).doesNotContain(ZWSP);
    }

    @Test
    void 다른_칸이_걸리면_그_칸만_비워요() {
        Safe s = withRoles(new Role("검수", "Co" + ZWSP + "dex", "Gemini", "MAX", KEY));
        FollowSafe.SafeRole r = s.roles().get(0);
        assertThat(r.tool()).isNull();
        assertThat(r.model()).isEqualTo("Gemini");
        assertThat(r.note()).isNull();
        assertThat(r.effort()).isEqualTo("최대");
        // 도구가 걸렸는데 모델도 없으면 줄을 빼요
        assertThat(withRoles(new Role("검수", "Co" + ZWSP + "dex", null, null, "설명")).roles()).isEmpty();
    }

    @Test
    void 도구와_모델이_공백뿐이면_줄을_빼요() {
        assertThat(withRoles(new Role("검수", "  ", " ", null, "설명")).roles()).isEmpty();
        assertThat(withRoles(new Role("검수", null, null, null, null)).roles()).isEmpty();
        assertThat(withRoles(new Role("  ", "Codex", null, null, null)).roles()).isEmpty();
    }

    @Test
    void 맨_앞_BOM_은_떼고_가운데_BOM_은_걸러요() {
        Safe s = withRoles(new Role("\uFEFF검수", "\uFEFFCodex", null, null, null),
                new Role("구\uFEFF현", "Codex", null, null, null));
        assertThat(s.roles()).hasSize(1);
        assertThat(s.roles().get(0).role()).isEqualTo("검수");
        assertThat(s.roles().get(0).tool()).isEqualTo("Codex");
    }

    @Test
    void 모르는_effort_는_비워요() {
        Safe s = withRoles(new Role("검수", "Codex", null, "EXTREME", null), new Role("구현", "Codex", null, "LOW", null),
                new Role("설계", "Codex", null, "MEDIUM", null));
        assertThat(s.roles()).extracting(FollowSafe.SafeRole::effort).containsExactly(null, "낮음", "보통");
    }

    @Test
    void 역할만_바뀌어도_걸러진_자료가_달라져요() {
        assertThat(withRoles(new Role("검수", "Codex", null, null, null)))
                .isNotEqualTo(withRoles(new Role("검수", "Codex", null, null, "다름")))
                .isNotEqualTo(withRoles());
    }
}

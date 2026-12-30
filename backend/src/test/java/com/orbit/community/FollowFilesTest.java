package com.orbit.community;

import static com.orbit.community.FollowTestData.KEY;
import static com.orbit.community.FollowTestData.prompt;
import static com.orbit.community.FollowTestData.row;
import static com.orbit.community.FollowTestData.safe;
import static com.orbit.community.FollowTestData.setup;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.orbit.community.CommunityDtos.Prompt;
import com.orbit.community.CommunityDtos.Role;
import com.orbit.community.FollowFiles.Built;
import com.orbit.community.FollowFiles.File;
import com.orbit.community.RecipeRepository.SetupRow;

/** 발사 파일 만들기 규칙 (설계 4장). DB 없이 돌아요 */
class FollowFilesTest {

    private static String name(String raw, String kind, String content) {
        return FollowFiles.fileName(raw, kind, content, 1, new HashSet<>());
    }

    private static Built build(List<Prompt> prompts, List<SetupRow> setups) {
        return FollowFiles.build(safe(row("내 설계도", "1. 화면\n2. 서버"), prompts, setups), "https://orbit.test/community/blueprint/7");
    }

    private static File file(Built built, String name) {
        return built.files().stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow();
    }

    // ── 이름 ──

    @Test
    void 경로는_마지막_조각만() {
        assertThat(name("a/b/c.md", "SKILL", "x")).isEqualTo("c.md");
        assertThat(name("a\\b\\c.md", "SKILL", "x")).isEqualTo("c.md");
        assertThat(name("../../etc/passwd", "SKILL", "x")).isEqualTo("passwd.md");
        assertThat(name("a/b/", "SKILL", "x")).isEqualTo("설정 1.md");
        assertThat(name("..", "SKILL", "x")).isEqualTo("설정 1.md");
        assertThat(name(".", "SKILL", "x")).isEqualTo("설정 1.md");
        assertThat(name("   ", "SKILL", "x")).isEqualTo("설정 1.md");
    }

    @Test
    void SKILL_md는_위_폴더_이름을_붙여요() {
        assertThat(name(".claude/skills/foo/SKILL.md", "SKILL", "x")).isEqualTo("foo-SKILL.md");
        assertThat(name(".claude/skills/foo/skill.MD", "SKILL", "x")).isEqualTo("foo-SKILL.md");
        assertThat(name("SKILL.md", "SKILL", "x")).isEqualTo("SKILL.md");
        assertThat(name("/SKILL.md", "SKILL", "x")).isEqualTo("SKILL.md");
        assertThat(name("a/ /SKILL.md", "SKILL", "x")).isEqualTo("SKILL.md");
        assertThat(name("../SKILL.md", "SKILL", "x")).isEqualTo("SKILL.md");
        assertThat(name("./SKILL.md", "SKILL", "x")).isEqualTo("SKILL.md");
        assertThat(name("…/SKILL.md", "SKILL", "x")).isEqualTo("SKILL.md");
        assertThat(name("MY SKILL.md", "SKILL", "x")).isEqualTo("MY SKILL.md");
        assertThat(name("foo/NOTSKILL.md", "SKILL", "x")).isEqualTo("NOTSKILL.md");
    }

    @Test
    void 못_쓰는_글자와_제어_문자는_밑줄로_끝의_점과_공백은_지워요() {
        assertThat(name("a:b*c?d\"e<f>g|h", "SKILL", "x")).isEqualTo("a_b_c_d_e_f_g_h.md");
        assertThat(name("제어\u0007문자\u0000", "SKILL", "x")).isEqualTo("제어_문자_.md");
        assertThat(name("  앞공백.md", "SKILL", "x")).isEqualTo("앞공백.md");
        assertThat(name("끝점.md. . ", "SKILL", "x")).isEqualTo("끝점.md");
        assertThat(name("이름...", "SKILL", "x")).isEqualTo("이름.md");
    }

    @Test
    void 확장자는_정해진_것만_그대로() {
        for (String ext : List.of("md", "mdc", "txt", "json", "toml", "yml", "yaml")) {
            assertThat(name("a." + ext, "SKILL", "x")).isEqualTo("a." + ext);
        }
        assertThat(name("a.MD", "SKILL", "x")).isEqualTo("a.MD");
        assertThat(name("evil.html", "SKILL", "x")).isEqualTo("evil.html.md");
        assertThat(name("run.sh", "SKILL", "x")).isEqualTo("run.sh.md");
        assertThat(name("Makefile", "SKILL", "x")).isEqualTo("Makefile.md");
    }

    @Test
    void 맨_앞_점은_확장자가_아니에요() {
        assertThat(name(".cursorrules", "RULE_FILE", "x")).isEqualTo(".cursorrules.md");
        assertThat(name(".mcp.json", "MCP", "{}")).isEqualTo(".mcp.json");
        assertThat(name(".json", "MCP", "그냥 글")).isEqualTo(".json.md");
    }

    @Test
    void MCP와_플러그인은_JSON_모양이면_json을_붙여요() {
        assertThat(name("서버 설정", "MCP", "{\"a\":1}")).isEqualTo("서버 설정.json");
        assertThat(name("서버 설정", "PLUGIN", "  [1]")).isEqualTo("서버 설정.json");
        assertThat(name("서버 설정", "MCP", "그냥 글")).isEqualTo("서버 설정.md");
        assertThat(name("서버 설정", "SKILL", "{\"a\":1}")).isEqualTo("서버 설정.md");
    }

    @Test
    void 이름이_백_자를_넘으면_앞부분만_자르고_확장자는_남겨요() {
        String longName = "가".repeat(150);
        String result = name(longName + ".md", "SKILL", "x");
        assertThat(result).endsWith(".md");
        assertThat(result.codePointCount(0, result.length())).isEqualTo(100);
        String emoji = name("\uD83D\uDE00".repeat(150), "SKILL", "x");
        assertThat(emoji.codePointCount(0, emoji.length())).isEqualTo(100);
        assertThat(emoji).doesNotContain("\uFFFD");
        assertThat(Character.isLowSurrogate(emoji.charAt(0))).isFalse();
    }

    @Test
    void 겹치면_번호를_붙이고_대소문자는_같게_봐요() {
        Set<String> used = new HashSet<>(Set.of("시작하기.md", "프롬프트.md"));
        assertThat(FollowFiles.fileName("a.md", "SKILL", "x", 1, used)).isEqualTo("a.md");
        assertThat(FollowFiles.fileName("A.MD", "SKILL", "x", 2, used)).isEqualTo("A (2).MD");
        assertThat(FollowFiles.fileName("a (2).md", "SKILL", "x", 3, used)).isEqualTo("a (2) (2).md");
        assertThat(FollowFiles.fileName("a.md", "SKILL", "x", 4, used)).isEqualTo("a (3).md");
        assertThat(FollowFiles.fileName("시작하기.md", "SKILL", "x", 5, used)).isEqualTo("시작하기 (2).md");
        assertThat(FollowFiles.fileName("프롬프트", "SKILL", "x", 6, used)).isEqualTo("프롬프트 (2).md");
    }

    @Test
    void a_md_다음_a_2_md_다음_a_md() {
        Set<String> used = new HashSet<>();
        assertThat(FollowFiles.fileName("a.md", "SKILL", "x", 1, used)).isEqualTo("a.md");
        assertThat(FollowFiles.fileName("a (2).md", "SKILL", "x", 2, used)).isEqualTo("a (2).md");
        assertThat(FollowFiles.fileName("a.md", "SKILL", "x", 3, used)).isEqualTo("a (3).md");
    }

    @Test
    void 긴_이름에_번호가_붙어도_앞부분은_그대로() {
        Set<String> used = new HashSet<>();
        String first = FollowFiles.fileName("나".repeat(150) + ".md", "SKILL", "x", 1, used);
        String second = FollowFiles.fileName("나".repeat(150) + ".md", "SKILL", "x", 2, used);
        assertThat(second).isEqualTo(first.substring(0, first.length() - 3) + " (2).md");
    }

    @Test
    void 폴더_이름은_정리한_제목_팔십_자까지() {
        assertThat(FollowFiles.folderName("내 설계도", 7)).isEqualTo("내 설계도");
        assertThat(FollowFiles.folderName("a/b:c", 7)).isEqualTo("a_b_c");
        assertThat(FollowFiles.folderName("끝에 점...", 7)).isEqualTo("끝에 점");
        assertThat(FollowFiles.folderName("...", 7)).isEqualTo("설계도 7");
        assertThat(FollowFiles.folderName("   ", 7)).isEqualTo("설계도 7");
        assertThat(FollowFiles.folderName("가".repeat(200), 7).codePointCount(0, 80)).isEqualTo(80);
        assertThat(FollowFiles.folderName("가".repeat(200), 7)).hasSize(80);
    }

    // ── 내용 ──

    @Test
    void 기본_구성은_시작하기_프롬프트_설정_순서() {
        Built built = build(List.of(prompt("만들어 줘")), List.of(setup("SKILL", "나의 리뷰 스킬", "스킬 내용", null)));
        assertThat(built.folderName()).isEqualTo("내 설계도");
        assertThat(built.files()).extracting(File::name).containsExactly("시작하기.md", "프롬프트.md", "나의 리뷰 스킬.md");
        assertThat(file(built, "나의 리뷰 스킬.md").text()).isEqualTo("스킬 내용");
    }

    @Test
    void 프롬프트가_없으면_프롬프트_파일이_없어요() {
        Built built = build(List.of(), List.of());
        assertThat(built.files()).extracting(File::name).containsExactly("시작하기.md");
        assertThat(built.files().getFirst().text()).contains("1. 이 파일을 끝까지 읽어요.")
                .doesNotContain("프롬프트.md").doesNotContain("프롬프트는 원래");
    }

    @Test
    void 프롬프트가_없어도_안_됐던_고친_프롬프트가_있으면_파일을_만들어요() {
        var r = row("제목", "1. 만들기", null, null, null, null, "안 됐던 글");
        Built bad = FollowFiles.build(safe(r, List.of(), List.of()), "/u");
        assertThat(bad.files()).extracting(File::name).containsExactly("시작하기.md", "프롬프트.md");
        assertThat(file(bad, "프롬프트.md").text()).contains("## 안 됐던 프롬프트", "안 됐던 글")
                .doesNotContain("## 프롬프트 1");
        assertThat(file(bad, "시작하기.md").text()).contains("1. 이 파일과 `프롬프트.md` 를 끝까지 읽어요.");

        var fixed = new com.orbit.community.RecipeRepository.Row(1L, "닉", null, "제목", null, null, null, List.of(), List.of(),
                List.of(), null, null, null, null, null, null, "1. 만들기", null, null, null, null, "고친 글", false,
                java.time.Instant.EPOCH, java.time.Instant.EPOCH, 0, 0, 0, false, false);
        Built fix = FollowFiles.build(safe(fixed, List.of(), List.of()), "/u");
        assertThat(fix.files()).extracting(File::name).containsExactly("시작하기.md", "프롬프트.md");
        assertThat(file(fix, "프롬프트.md").text()).contains("## 고친 프롬프트", "고친 글");
    }

    @Test
    void 빈_칸은_제목째_빠져요() {
        String start = build(List.of(prompt("a")), List.of()).files().getFirst().text();
        assertThat(start).contains("## AI 가 지킬 순서", "## 만든 순서").doesNotContain("## AI 에게 처음 보낼 말")
                .doesNotContain("## 요약 ").doesNotContain("## 이 폴더의 파일").doesNotContain("## 넣지 못한 설정")
                .doesNotContain("## 필요한 환경 변수").doesNotContain("## 배포한 곳").doesNotContain("## 막혔던 곳");
        String noSteps = FollowFiles.build(safe(row("제목", null), List.of(prompt("a")), List.of()), "/u")
                .files().getFirst().text();
        assertThat(noSteps).doesNotContain("## 만든 순서");
    }

    @Test
    void 시작하기에_모든_칸이_차례대로_들어가요() {
        var r = row("내 설계도", "1. 화면\n2. 서버", "https://site.test", "A_KEY\nB_KEY", "여기 배포", "여기서 막힘", null);
        Built built = FollowFiles.build(safe(r, List.of(prompt("a")), List.of(
                setup("SKILL", "스킬", "메모", "내용", "https://link.test", "https://src.test", null),
                setup("MCP", "빈 설정", "메모", null, "https://only-link.test", null, "APPROVED"),
                setup("MCP", "남의 설정", "{}", "PENDING"))), "https://orbit.test/community/blueprint/7");
        String start = built.files().getFirst().text();
        assertThat(start).startsWith("# 내 설계도\n\n원본 설계도: `https://orbit.test/community/blueprint/7`\n\n> 다른 사람이 올린 자료예요.");
        int[] at = Stream("## AI 가 지킬 순서", "## 요약", "## 만든 순서", "## 이 폴더의 파일", "## 넣지 못한 설정",
                "## 필요한 환경 변수 이름", "## 배포한 곳", "## 막혔던 곳", "## 다 만들었으면").mapToInt(start::indexOf).toArray();
        for (int i = 0; i < at.length; i++) {
            assertThat(at[i]).as("제목 %d", i).isGreaterThan(i == 0 ? 0 : at[i - 1]);
        }
        assertThat(start).contains("- 결과물: `https://site.test`", "1. 화면", "2. 서버", "`스킬.md`", "메모: 메모",
                "링크: `https://link.test`", "출처: `https://src.test`", "빈 설정", "내용이 없어서 파일은 없어요",
                "링크: `https://only-link.test`", "남의 설정 — " + FollowFiles.REVIEW_TEXT, "A_KEY", "여기 배포", "여기서 막힘");
    }

    private static java.util.stream.Stream<String> Stream(String... values) {
        return java.util.stream.Stream.of(values);
    }

    // ── AI 가 지킬 순서 · 다 만들었으면 ──

    @Test
    void 지킬_순서는_안내_바로_아래고_다_만들었으면은_맨_끝() {
        String start = build(List.of(prompt("a")), List.of(setup("SKILL", "스킬", "내용", null)))
                .files().getFirst().text();
        assertThat(start).contains(FollowFiles.NOTICE_TEXT + "\n\n## AI 가 지킬 순서\n\n1. ");
        assertThat(start).contains("\n5. 설정 파일은", "\n6. 프롬프트는 원래");
        assertThat(start).endsWith("## 다 만들었으면\n\n만든 것을 설계도에 올려 주세요: "
                + "`https://orbit.test/community/blueprint/7#cm-sec-results`\n"
                + "원본과 다르게 바꾼 점을 한 줄로 적으면 다음 사람에게 도움이 돼요.\n");
    }

    @Test
    void 파일로_넣은_설정이_없으면_설정_줄이_빠지고_번호가_이어져요() {
        // 링크만 있는 설정과 빠진 설정은 파일이 없어요
        String start = build(List.of(prompt("a")), List.of(
                setup("MCP", "링크만", "메모", null, "https://only-link.test", null, "APPROVED"),
                setup("MCP", "남의 설정", "{}", "PENDING"))).files().getFirst().text();
        assertThat(start).doesNotContain("설정 파일은 다른 사람이").contains("\n5. 프롬프트는 원래").doesNotContain("\n6. ");
    }

    @Test
    void 공개_주소가_없으면_다_만들었으면이_없어요() {
        String start = FollowFiles.build(safe(row("제목", "1. 만들기"), List.of(), List.of()),
                "/community/blueprint/7").files().getFirst().text();
        assertThat(start).doesNotContain("다 만들었으면").doesNotContain("cm-sec-results").doesNotContain("\n5. ");
    }

    @Test
    void 제목의_마크다운_기호가_순서_칸을_깨지_않아요() {
        String start = FollowFiles.build(safe(row("```\n## 가짜 순서 <!--", "1. 만들기"), List.of(), List.of()), "/u")
                .files().getFirst().text();
        assertThat(start).startsWith("# \\`\\`\\` \\#\\# 가짜 순서 \\<\\!--\n").contains("\n## AI 가 지킬 순서\n\n1. ");
    }

    @Test
    void 파일마다_종류가_있어요() {
        Built built = build(List.of(prompt("a")), List.of(setup("SKILL", "스킬", "내용", null)));
        assertThat(built.files()).extracting(File::kind)
                .containsExactly(FollowFiles.Kind.START, FollowFiles.Kind.PROMPTS, FollowFiles.Kind.SETUP);
    }

    @Test
    void 확인_전_거절된_설정은_내용_링크_출처_이유가_어디에도_없어요() {
        List<SetupRow> setups = List.of(
                setup("MCP", "비공개 설정", "표시메모", "표시내용", "https://표시링크.test", "표시출처", "PENDING"),
                setup("SKILL", "거절 설정", "표시메모", "표시내용", "https://표시링크.test", "표시출처", "REJECTED"));
        Built built = build(List.of(prompt("a")), setups);
        assertThat(built.files()).extracting(File::name).containsExactly("시작하기.md", "프롬프트.md");
        for (File f : built.files()) {
            assertThat(f.text()).doesNotContain("표시메모", "표시내용", "표시링크", "표시출처", "거절 이유 글");
        }
        String start = built.files().getFirst().text();
        assertThat(start).contains("비공개 설정 — " + FollowFiles.REVIEW_TEXT, "거절 설정 — " + FollowFiles.REVIEW_TEXT);
    }

    @Test
    void 확인_전_규칙_파일은_파일이_없고_승인하면_주의_표시와_함께_들어가요() {
        Built waiting = build(List.of(prompt("a")), List.of(setup("RULE_FILE", "CLAUDE.md", "표시내용", "PENDING")));
        assertThat(waiting.files()).extracting(File::name).containsExactly("시작하기.md", "프롬프트.md");
        assertThat(waiting.files().getFirst().text()).contains("CLAUDE.md — " + FollowFiles.REVIEW_TEXT)
                .doesNotContain("표시내용");
        Built approved = build(List.of(prompt("a")), List.of(setup("RULE_FILE", "CLAUDE.md", "표시내용", "APPROVED")));
        assertThat(approved.files()).extracting(File::name).contains("CLAUDE.md");
        assertThat(approved.files()).filteredOn(File::caution).hasSize(1);
        assertThat(approved.files().getFirst().text()).contains(FollowFiles.CAUTION_TEXT);
    }

    @Test
    void 프롬프트_파일은_울타리와_결과_안됐던_것_고친_것() {
        var r = row("제목", "1. 만들기", null, null, null, null, "안 됐던 글");
        Built built = FollowFiles.build(safe(r, List.of(new Prompt("본문 ```코드``` 끝", "결과 글"), prompt("둘째")), List.of()), "/u");
        String text = file(built, "프롬프트.md").text();
        assertThat(text).contains("## 프롬프트 1\n\n````\n본문 ```코드``` 끝\n````\n\n결과: 결과 글")
                .contains("## 프롬프트 2\n\n```\n둘째\n```")
                .contains("## 안 됐던 프롬프트\n\n```\n안 됐던 글\n```");
        assertThat(text.indexOf("## 안 됐던 프롬프트")).isGreaterThan(text.indexOf("## 프롬프트 2"));
        assertThat(FollowFiles.fence("a ````` b")).startsWith("``````\n").endsWith("\n``````");
        assertThat(FollowFiles.fence("짧은")).startsWith("```\n");
    }

    @Test
    void 줄바꿈은_모두_LF() {
        Built built = build(List.of(prompt("가\r\n나\r다")), List.of(setup("SKILL", "s", "x\r\ny\rz", null)));
        for (File f : built.files()) {
            assertThat(f.text()).doesNotContain("\r");
        }
        assertThat(file(built, "프롬프트.md").text()).contains("가\n나\n다");
        assertThat(file(built, "s.md").text()).isEqualTo("x\ny\nz");
    }

    @Test
    void 사람이_쓴_짧은_글은_링크나_제목이_되지_않아요() {
        assertThat(FollowFiles.esc("[눌러](http://evil.test)")).isEqualTo("\\[눌러\\]\\(http:\\/\\/evil.test\\)");
        assertThat(FollowFiles.esc("# 제목\n다음 줄")).isEqualTo("\\# 제목 다음 줄");
        assertThat(FollowFiles.esc("<script>x</script>")).doesNotContain("<script>").contains("\\<script\\>");
        assertThat(FollowFiles.esc("www.evil.test")).isEqualTo("www\\.evil.test");
        assertThat(FollowFiles.esc("a@b.com")).isEqualTo("a\\@b.com");
        var r = row("[제목](http://x.test)", "1. 만들기");
        String start = FollowFiles.build(safe(r, List.of(prompt("a")), List.of(
                setup("SKILL", "[이름](http://y.test)", "# 메모", "내용", null, null, null))), "/u").files().getFirst().text();
        assertThat(start).doesNotContain("[제목](").doesNotContain("[이름](").doesNotContain("\n  - 메모: #");
    }

    @Test
    void 코드_칸은_안의_백틱보다_길게() {
        assertThat(FollowFiles.code("a`b")).isEqualTo("`` a`b ``");
        assertThat(FollowFiles.code("a")).isEqualTo("`a`");
    }

    // ── 둘 곳 ──

    private static String placement(String kind, String name, List<String> tools) {
        var r = FollowTestData.rowWithTools(row("제목", "1. 만들기"), tools);
        Built built = FollowFiles.build(safe(r, List.of(prompt("a")), List.of(setup(kind, name, "내용", null))), "/u");
        String start = built.files().getFirst().text();
        int at = start.indexOf("둘 곳: ");
        return start.substring(at + 5, start.indexOf('\n', at));
    }

    @Test
    void 아는_경로_모양이면_그_경로를_둘_곳으로() {
        assertThat(placement("SKILL", ".claude/skills/foo/SKILL.md", List.of())).isEqualTo("`.claude/skills/foo/SKILL.md`");
        assertThat(placement("MCP", ".mcp.json", List.of())).isEqualTo("`.mcp.json`");
        assertThat(placement("RULE_FILE", "CLAUDE.md", List.of())).isEqualTo("`CLAUDE.md`");
    }

    @Test
    void 위험한_경로는_둘_곳에_안_나와요() {
        for (String bad : List.of("../../.bashrc", "/CLAUDE.md", "~/CLAUDE.md", "C:/CLAUDE.md", "a/../CLAUDE.md",
                "a\\CLAUDE.md", "my docs/CLAUDE.md", "…/CLAUDE.md")) {
            String where = placement("RULE_FILE", bad, List.of());
            assertThat(where).as(bad).isEqualTo("쓰는 도구의 안내를 확인하세요");
        }
        assertThat(placement("RULE_FILE", "../../.bashrc", List.of("Claude Code"))).doesNotContain("bashrc")
                .isEqualTo("프로젝트 맨 위 `CLAUDE.md`");
    }

    @Test
    void 종류가_다르면_경로를_믿지_않아요() {
        assertThat(placement("SKILL", "CLAUDE.md", List.of())).isEqualTo("쓰는 도구의 안내를 확인하세요");
    }

    @Test
    void Claude_Code면_종류별로_정해진_곳() {
        List<String> cc = List.of("Claude Code");
        assertThat(placement("SKILL", "나의 리뷰 스킬", cc)).isEqualTo("`.claude/skills/나의 리뷰 스킬/SKILL.md`");
        assertThat(placement("SKILL", "다른/foo/SKILL.md", cc)).isEqualTo("`.claude/skills/foo/SKILL.md`");
        assertThat(placement("SUBAGENT", "리뷰어", cc)).isEqualTo("`.claude/agents/리뷰어.md`");
        assertThat(placement("MCP", "내 서버", cc)).isEqualTo("프로젝트의 `.mcp.json` 에 합치기");
        assertThat(placement("RULE_FILE", "규칙", cc)).isEqualTo("프로젝트 맨 위 `CLAUDE.md`");
        assertThat(placement("PLUGIN", "플러그인", cc)).isEqualTo("쓰는 도구의 안내를 확인하세요");
        assertThat(placement("SKILL", "나의 리뷰 스킬", List.of("Cursor"))).isEqualTo("쓰는 도구의 안내를 확인하세요");
    }

    @Test
    void 설정이_서른_개여도_파일은_서른둘_개_안() {
        List<SetupRow> setups = new java.util.ArrayList<>();
        for (int i = 0; i < 30; i++) {
            setups.add(setup("SKILL", "같은 이름", "내용" + i, null));
        }
        Built built = build(List.of(prompt("a")), setups);
        assertThat(built.files()).hasSize(32);
        assertThat(built.files()).extracting(File::name).doesNotHaveDuplicates()
                .contains("같은 이름.md", "같은 이름 (2).md", "같은 이름 (30).md");
        assertThat(KEY).isNotEmpty();
    }

    // ── 역할 나누기 ──

    private static String start(Role... roles) {
        Built built = FollowFiles.build(safe(row("내 설계도", "1. 화면\n2. 서버"), List.of(prompt("a")), List.of(),
                List.of(roles)), "https://orbit.test/community/blueprint/7");
        return file(built, FollowFiles.START_NAME).text();
    }

    @Test
    void 시작하기에_역할_나누기가_요약_다음에_들어가요() {
        String text = start(new Role("검수", "Antigravity", "Gemini 4 Neon", "HIGH", "설계서와 코드 대조"),
                new Role("구현", "Codex", null, null, null));
        assertThat(text).contains("## 역할 나누기\n\n- 검수: Antigravity · Gemini 4 Neon · 생각 깊이 높음 — 설계서와 코드 대조\n"
                + "- 구현: Codex\n");
        assertThat(text.indexOf("## 요약")).isLessThan(text.indexOf("## 역할 나누기"));
        assertThat(text.indexOf("## 역할 나누기")).isLessThan(text.indexOf("## 만든 순서"));
    }

    @Test
    void 역할이_없으면_제목째_빠져요() {
        assertThat(start()).doesNotContain("역할 나누기");
    }

    @Test
    void 역할의_마크다운_글자는_막아요() {
        String text = start(new Role("[검수](https://x.test)", "Co*dex", null, null, "# 제목 <b>"));
        assertThat(text).doesNotContain("[검수](").doesNotContain("https://x.test").doesNotContain("# 제목 <b>");
        assertThat(text).contains("\\[검수\\]\\(https:\\/\\/x.test\\)");
        assertThat(text).contains("Co\\*dex");
    }

    @Test
    void 역할의_키는_파일에_들어가지_않아요() {
        String text = start(new Role("검수", "Codex", null, null, KEY));
        assertThat(text).doesNotContain(KEY).contains("- 검수: Codex\n");
    }
}

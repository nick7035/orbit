package com.orbit.community;

import java.time.Instant;
import java.util.List;

import com.orbit.community.CommunityDtos.Prompt;
import com.orbit.community.CommunityDtos.Role;
import com.orbit.community.RecipeRepository.Row;
import com.orbit.community.RecipeRepository.SetupRow;

/** 발사 단위 시험이 같이 쓰는 재료. 시험용 키는 코드에서 이어 붙여 만들어요 */
final class FollowTestData {

    /** 영숫자만, 40자 */
    static final String RANDOM = "a1B2c3D4e5".repeat(4);
    /** OpenAI 모양의 가짜 키 */
    static final String KEY = "sk-" + "proj-" + RANDOM;
    static final String ZWSP = "\u200B";

    private FollowTestData() {
    }

    static Row row(String title, String workflow) {
        return row(title, workflow, null, null, null, null, null);
    }

    static Row row(String title, String workflow, String siteUrl, String envNames, String deployNote,
                   String stuckNote, String stuckBad) {
        return new Row(1L, "닉", null, title, null, siteUrl, null, List.of("Claude Code"), List.of("Claude Sonnet"),
                List.of("React"), null, null, null, "3일", null, null, workflow, deployNote, envNames, stuckNote,
                stuckBad, null, false, Instant.EPOCH, Instant.EPOCH, 0, 0, 0, false, false);
    }

    static Row rowWithTools(Row r, List<String> tools) {
        return new Row(r.authorId(), r.nickname(), r.avatar(), r.title(), r.category(), r.siteUrl(), r.repoUrl(), tools, r.models(), r.stacks(),
                r.effort(), r.plan(), r.costNote(), r.durationNote(), r.promptCount(), r.experience(), r.workflow(),
                r.deployNote(), r.envNames(), r.stuckNote(), r.stuckBad(), r.stuckFixed(), false, Instant.EPOCH,
                Instant.EPOCH, 0, 0, 0, false, false);
    }

    static Prompt prompt(String body) {
        return new Prompt(body, null);
    }

    static SetupRow setup(String kind, String name, String content, String review) {
        return new SetupRow(kind, name, null, content, null, null, review, null);
    }

    static SetupRow setup(String kind, String name, String note, String content, String url, String source,
                          String review) {
        return new SetupRow(kind, name, note, content, url, source, review, "거절 이유 글");
    }

    static FollowSafe.Safe safe(Row r, List<Prompt> prompts, List<SetupRow> setups) {
        return safe(r, prompts, setups, List.of());
    }

    static FollowSafe.Safe safe(Row r, List<Prompt> prompts, List<SetupRow> setups, List<Role> roles) {
        return FollowSafe.of(7L, r, prompts, setups, roles);
    }
}

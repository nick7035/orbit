package com.orbit.chat;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ChatDeleteRuleTest {

    private static final long ME = 1;
    private static final long OTHER = 2;

    @Test
    void 내_글은_누구나_지워요() {
        assertThat(ChatDeleteRule.canDelete(ME, "MEMBER", ME, "MEMBER")).isTrue();
        assertThat(ChatDeleteRule.canDelete(ME, null, ME, null)).isTrue();
    }

    @Test
    void 팀원은_남의_글을_못_지워요() {
        assertThat(ChatDeleteRule.canDelete(ME, "MEMBER", OTHER, "MEMBER")).isFalse();
        assertThat(ChatDeleteRule.canDelete(ME, "MEMBER", null, null)).isFalse();
    }

    @Test
    void 팀장은_관리자_팀원_알림을_지워요() {
        assertThat(ChatDeleteRule.canDelete(ME, "LEADER", OTHER, "MANAGER")).isTrue();
        assertThat(ChatDeleteRule.canDelete(ME, "LEADER", OTHER, "MEMBER")).isTrue();
        assertThat(ChatDeleteRule.canDelete(ME, "LEADER", OTHER, null)).isTrue();
        assertThat(ChatDeleteRule.canDelete(ME, "LEADER", null, null)).isTrue();
    }

    @Test
    void 관리자는_팀원과_나간_사람의_글만_지워요() {
        assertThat(ChatDeleteRule.canDelete(ME, "MANAGER", OTHER, "MEMBER")).isTrue();
        assertThat(ChatDeleteRule.canDelete(ME, "MANAGER", OTHER, null)).isTrue();
        assertThat(ChatDeleteRule.canDelete(ME, "MANAGER", OTHER, "MANAGER")).isFalse();
        assertThat(ChatDeleteRule.canDelete(ME, "MANAGER", OTHER, "LEADER")).isFalse();
        assertThat(ChatDeleteRule.canDelete(ME, "MANAGER", null, null)).isFalse();
    }

    @Test
    void 팀을_나간_사람은_남의_글을_못_지워요() {
        assertThat(ChatDeleteRule.canDelete(ME, null, OTHER, "MEMBER")).isFalse();
    }
}

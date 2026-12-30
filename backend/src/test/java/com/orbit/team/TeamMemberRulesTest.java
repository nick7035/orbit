package com.orbit.team;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 역할·내보내기 규칙 (DB 없이 돌아가요) */
class TeamMemberRulesTest {

    static TeamMember member(long userId, String role) {
        TeamMember m = TeamMember.newMember(1L, userId);
        m.changeRole(role);
        return m;
    }

    final TeamMember leader = member(1, TeamMember.LEADER);
    final TeamMember manager = member(2, TeamMember.MANAGER);
    final TeamMember manager2 = member(3, TeamMember.MANAGER);
    final TeamMember memberA = member(4, TeamMember.MEMBER);
    final TeamMember memberB = member(5, TeamMember.MEMBER);

    @Test
    void 팀장은_팀장_외_누구나_내보낼_수_있다() {
        assertThat(leader.canKick(manager)).isTrue();
        assertThat(leader.canKick(memberA)).isTrue();
        assertThat(leader.canKick(leader)).isFalse();
    }

    @Test
    void 관리자는_일반_팀원만_내보낼_수_있다() {
        assertThat(manager.canKick(memberA)).isTrue();
        assertThat(manager.canKick(manager2)).isFalse();
        assertThat(manager.canKick(leader)).isFalse();
        assertThat(manager.canKick(manager)).isFalse();
    }

    @Test
    void 일반_팀원은_아무도_내보낼_수_없다() {
        assertThat(memberA.canKick(memberB)).isFalse();
        assertThat(memberA.canManage()).isFalse();
    }

    @Test
    void 팀장과_관리자는_관리_권한이_있다() {
        assertThat(leader.canManage()).isTrue();
        assertThat(manager.canManage()).isTrue();
    }
}

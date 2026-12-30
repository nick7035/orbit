package com.orbit.team;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.user.UserRepository;

/** 팀 나가기의 잠금 순서 (DB 없이 돌아가요) */
class TeamMemberLeaveTest {

    static final long TEAM = 1L;

    final TeamAccess teamAccess = mock(TeamAccess.class);
    final TeamMemberRepository members = mock(TeamMemberRepository.class);
    final TeamMemberService service = new TeamMemberService(teamAccess, mock(TeamJpaRepository.class), members,
            mock(TeamMemberLogRepository.class), mock(TeamTaskReleaser.class), mock(UserRepository.class),
            mock(org.springframework.context.ApplicationEventPublisher.class), mock(com.orbit.common.TeamLookup.class));

    @Test
    void 팀장이_넘기며_나갈_때는_user_id_가_작은_행부터_잠가요() {
        TeamMember leader = mock(TeamMember.class);
        when(leader.isLeader()).thenReturn(true);
        TeamMember next = mock(TeamMember.class); // 관리자가 아니라서 잠근 뒤에 거절돼요
        when(members.findForUpdate(TEAM, 20L)).thenReturn(Optional.of(leader));
        when(members.findForUpdate(TEAM, 10L)).thenReturn(Optional.of(next));

        assertThatThrownBy(() -> service.leave(TEAM, 20L, 10L, "x"))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.NEW_LEADER_MUST_BE_MANAGER);

        InOrder order = inOrder(members);
        order.verify(members).findForUpdate(TEAM, 10L);
        order.verify(members).findForUpdate(TEAM, 20L);
        verify(teamAccess, never()).lockMember(anyLong(), anyLong());
    }
}

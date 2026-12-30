package com.orbit.invite;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.notification.NotificationService;
import com.orbit.team.Team;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamJpaRepository;
import com.orbit.team.TeamMemberLogRepository;
import com.orbit.team.TeamMemberRepository;
import com.orbit.user.User;
import com.orbit.user.UserRepository;

/** 가입 신청이 승인과 겹치거나 저장에 실패했을 때 (DB 없이 돌아가요) */
class JoinRequestSubmitTest {

    static final long TEAM = 1L;
    static final long USER = 2L;

    final TeamJpaRepository teams = mock(TeamJpaRepository.class);
    final TeamMemberRepository members = mock(TeamMemberRepository.class);
    final TeamJoinRequestRepository requests = mock(TeamJoinRequestRepository.class);
    final UserRepository users = mock(UserRepository.class);
    final JoinRequestService service = new JoinRequestService(mock(TeamAccess.class), teams, members, requests, users,
            mock(TeamMemberLogRepository.class), mock(NotificationService.class), mock(PlatformTransactionManager.class),
            mock(com.orbit.common.TeamLookup.class));

    void teamAndApplicant() {
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(TEAM);
        when(teams.findBySlug(any())).thenReturn(Optional.of(team));
        when(users.findById(USER)).thenReturn(Optional.of(mock(User.class)));
    }

    /** 앞서 낸 신청의 승인이 n 번째 확인 직전에 끝나요. 승인은 "신청 수락"과 "팀원 추가"를 한 번에 커밋해요 */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void 승인이_어느_시점에_끝나도_새_신청이_생기지_않아요(int approvedBefore) {
        teamAndApplicant();
        AtomicInteger checks = new AtomicInteger();
        when(requests.existsByTeamIdAndUserIdAndStatus(TEAM, USER, TeamJoinRequest.Status.PENDING))
                .thenAnswer(inv -> checks.incrementAndGet() < approvedBefore); // 승인 전에는 대기 중
        when(members.existsByTeamIdAndUserId(TEAM, USER))
                .thenAnswer(inv -> checks.incrementAndGet() >= approvedBefore); // 승인 뒤에는 팀원

        assertThatThrownBy(() -> service.submit("team", USER)).isInstanceOf(BusinessException.class);

        verify(requests, never()).saveAndFlush(any());
    }

    private DataIntegrityViolationException saveFails(String sqlState) {
        teamAndApplicant();
        var failure = new DataIntegrityViolationException("저장 실패", new SQLException("실패", sqlState));
        when(requests.saveAndFlush(any())).thenThrow(failure);
        return failure;
    }

    @Test
    void 대기_중_신청이_겹치면_이미_신청했다고_해요() {
        saveFails("23505");

        assertThatThrownBy(() -> service.submit("team", USER))
                .extracting("errorCode").isEqualTo(ErrorCode.JOIN_REQUEST_ALREADY_PENDING);
    }

    @Test
    void 그사이_팀이_지워졌으면_없는_팀이라고_해요() {
        saveFails("23503");

        assertThatThrownBy(() -> service.submit("team", USER))
                .extracting("errorCode").isEqualTo(ErrorCode.TEAM_NOT_FOUND);
    }

    @Test
    void 그_밖의_저장_실패는_그대로_던져요() {
        var failure = saveFails("23514");

        assertThatThrownBy(() -> service.submit("team", USER)).isSameAs(failure);
    }
}

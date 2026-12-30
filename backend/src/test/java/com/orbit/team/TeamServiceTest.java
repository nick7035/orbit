package com.orbit.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.orbit.cloud.preview.DocumentPreviewService;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.template.StarterCards;

/** 팀 만들기·보기·삭제 권한 (DB 없이 돌아가요) */
class TeamServiceTest {

    static final long TEAM = 1L, USER = 10L;

    TeamRepository repo;
    TeamAccess teamAccess;
    TeamService service;

    @BeforeEach
    void setUp() {
        repo = mock(TeamRepository.class);
        teamAccess = mock(TeamAccess.class);
        service = new TeamService(repo, teamAccess, mock(TeamMenuRepository.class), mock(StorageService.class),
                mock(DocumentPreviewService.class), mock(com.orbit.common.auth.ActiveUsers.class));
    }

    @Test
    void 팀을_만든_로그인_회원이_리더가_된다() {
        TeamDto.CreateRequest req = new TeamDto.CreateRequest("캡스톤 7조", null, "DEV", null);
        when(repo.templateExists("DEV")).thenReturn(true);
        when(repo.userExists(USER)).thenReturn(true);
        when(repo.insertTeam(eq(req), eq(USER), anyString())).thenReturn(TEAM);
        when(repo.findTeam(TEAM)).thenReturn(List.of(
                new TeamDto.TeamRow(TEAM, "캡스톤 7조", null, "DEV", null, 7, 1, USER, null)));

        service.create(req, USER);

        verify(repo).insertMember(TEAM, USER, "LEADER");
        verify(repo).copyTemplateColumns(TEAM, "DEV");
    }

    @Test
    void 공모전_템플릿으로는_새_팀을_만들_수_없다() {
        when(repo.templateExists("CONTEST")).thenReturn(true); // 행은 남아 있어요 (이미 만든 팀용)

        assertThatThrownBy(() -> service.create(new TeamDto.CreateRequest("공모전 팀", null, "CONTEST", null), USER))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.TEMPLATE_NOT_FOUND);
        verify(repo, never()).insertTeam(org.mockito.ArgumentMatchers.any(), anyLong(), anyString());
    }

    @Test
    void 혼자_쓰기_템플릿으로는_새_팀을_만들_수_없다() {
        when(repo.templateExists("SOLO")).thenReturn(true);

        assertThatThrownBy(() -> service.create(new TeamDto.CreateRequest("혼자 쓰기 팀", null, "SOLO", null), USER))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.TEMPLATE_NOT_FOUND);
        verify(repo, never()).insertTeam(org.mockito.ArgumentMatchers.any(), anyLong(), anyString());
    }

    @Test
    void 팀원이_아니면_팀을_볼_수_없다() {
        doThrow(new BusinessException(ErrorCode.NOT_TEAM_MEMBER)).when(teamAccess).requireMember(TEAM, USER);

        assertThatThrownBy(() -> service.detail(TEAM, USER))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_TEAM_MEMBER);
        verify(repo, never()).findTeam(anyLong());
    }

    @Test
    void 리더가_아니면_팀을_지울_수_없다() {
        when(repo.lockMembers(TEAM)).thenReturn(java.util.Map.of(USER, TeamMember.MANAGER));

        assertThatThrownBy(() -> service.delete(TEAM, USER))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.LEADER_ONLY);
        verify(repo, never()).deleteTeam(anyLong());
    }

    @Test
    void 다른_팀원이_있으면_팀장도_팀을_지울_수_없다() {
        when(repo.lockMembers(TEAM)).thenReturn(java.util.Map.of(USER, TeamMember.LEADER, 11L, TeamMember.MEMBER));

        assertThatThrownBy(() -> service.delete(TEAM, USER))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.TEAM_HAS_MEMBERS);
        verify(repo, never()).deleteTeam(anyLong());
    }

    @Test
    void 지우려는_사이에_팀원이_들어와도_지우지_않는다() {
        when(repo.lockMembers(TEAM)).thenReturn(java.util.Map.of(USER, TeamMember.LEADER),
                java.util.Map.of(USER, TeamMember.LEADER, 11L, TeamMember.MEMBER));

        assertThatThrownBy(() -> service.delete(TEAM, USER))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.TEAM_HAS_MEMBERS);
        verify(repo, never()).deleteTeam(anyLong());
    }

    @Test
    void 혼자_남은_팀은_팀장이_지울_수_있다() {
        when(repo.lockMembers(TEAM)).thenReturn(java.util.Map.of(USER, TeamMember.LEADER));

        service.delete(TEAM, USER);

        verify(repo).deleteTeam(TEAM);
    }

    @Test
    void 개발_템플릿만_시작_할_일이_있고_안에서_만드는_팀에는_넣지_않는다() {
        assertThat(StarterCards.of("DEV")).hasSize(5);
        assertThat(StarterCards.of("BLANK")).isEmpty();
        TeamDto.CreateRequest req = new TeamDto.CreateRequest("캡스톤 7조", null, "DEV", null);
        when(repo.templateExists("DEV")).thenReturn(true);
        when(repo.userExists(USER)).thenReturn(true);
        when(repo.insertTeam(eq(req), eq(USER), anyString())).thenReturn(TEAM);
        when(repo.findTeam(TEAM)).thenReturn(List.of(
                new TeamDto.TeamRow(TEAM, "캡스톤 7조", null, "DEV", null, 7, 1, USER, null)));

        service.create(req, USER); // 외주 크루 등
        verify(repo, never()).insertStarterCards(anyLong(), org.mockito.ArgumentMatchers.any());

        service.createWithStarter(req, USER); // 새 팀 만들기 화면
        verify(repo).insertStarterCards(TEAM, StarterCards.of("DEV"));
    }

    @Test
    void 팀_목록은_내가_속한_팀만() {
        service.list(USER);

        verify(repo).findByMember(USER);
    }
}

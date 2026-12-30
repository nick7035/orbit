package com.orbit.market.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.service.ShopRepository;
import com.orbit.team.TeamAccess;

/** 마켓 프로필·포트폴리오 규칙 (DB 없이 돌아가요) */
class ProfileServiceTest {

    static final long ME = 10L, OTHER = 20L, TEAM = 5L;
    static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-27T10:00:00+09:00");

    ProfileRepository repo;
    ShopRepository shop;
    TeamAccess teamAccess;
    ProfileService service;

    @BeforeEach
    void setUp() {
        repo = mock(ProfileRepository.class);
        shop = mock(ShopRepository.class);
        teamAccess = mock(TeamAccess.class);
        service = new ProfileService(repo, shop, teamAccess, mock(com.orbit.team.TeamService.class));
    }

    static ProfileDtos.Profile personal(long id, long userId, boolean isPublic) {
        return new ProfileDtos.Profile(id, "USER", userId, null, "나", null, null, List.of(), List.of(), true, isPublic, null, null);
    }

    static ProfileDtos.Profile team(long id) {
        return new ProfileDtos.Profile(id, "TEAM", null, TEAM, "오르빗팀", null, null, List.of(), List.of(), true, true, null, null);
    }

    static ProfileDtos.PortfolioForm form(Boolean isPublic, Boolean consent, Boolean assignment) {
        return new ProfileDtos.PortfolioForm("제목", "설명", "RESULT", assignment, isPublic, consent, 0, null);
    }

    // ── 포트폴리오 공개 동의 ────────────────────────────

    @Test
    void 동의_없이_공개하면_막힌다() {
        assertThatThrownBy(() -> ProfileService.portfolioFields(form(true, null, false), null, ME, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("동의");
    }

    @Test
    void 학교_과제는_동의_없이_공개하면_과제용_안내가_나온다() {
        assertThatThrownBy(() -> ProfileService.portfolioFields(form(true, false, true), null, ME, NOW))
                .hasMessageContaining("학교 과제");
    }

    @Test
    void 동의하면_시각과_동의한_사람이_남고_공개할_수_있다() {
        ProfileRepository.PortfolioFields f = ProfileService.portfolioFields(form(true, true, false), null, ME, NOW);

        assertThat(f.isPublic()).isTrue();
        assertThat(f.consentAt()).isEqualTo(NOW);
        assertThat(f.consentBy()).isEqualTo(ME);
    }

    @Test
    void 전에_한_동의는_그대로_쓰고_철회하면_공개할_수_없다() {
        var before = new ProfileRepository.ExistingPortfolio(NOW.minusDays(3), OTHER, null);

        ProfileRepository.PortfolioFields kept = ProfileService.portfolioFields(form(true, null, false), before, ME, NOW);
        assertThat(kept.consentAt()).isEqualTo(NOW.minusDays(3));
        assertThat(kept.consentBy()).isEqualTo(OTHER);

        assertThatThrownBy(() -> ProfileService.portfolioFields(form(true, false, false), before, ME, NOW))
                .hasMessageContaining("동의");
        ProfileRepository.PortfolioFields revoked = ProfileService.portfolioFields(form(false, false, false), before, ME, NOW);
        assertThat(revoked.consentAt()).isNull();
        assertThat(revoked.isPublic()).isFalse();
    }

    @Test
    void 표지_사진은_안_보내면_그대로이고_빈_글자면_빠지고_다른_사이트_사진은_막힌다() {
        String mine = "/api/market/images/0123456789abcdef0123456789abcdef";
        var before = new ProfileRepository.ExistingPortfolio(null, null, mine);
        var noCover = new ProfileDtos.PortfolioForm("제목", "설명", "RESULT", false, false, null, 2, null);
        var clear = new ProfileDtos.PortfolioForm("제목", "설명", "RESULT", false, false, null, 2, "");
        var outside = new ProfileDtos.PortfolioForm("제목", "설명", "RESULT", false, false, null, 2, "https://evil.example/a.png");

        assertThat(ProfileService.portfolioFields(noCover, before, ME, NOW).coverUrl()).isEqualTo(mine);
        assertThat(ProfileService.portfolioFields(clear, before, ME, NOW).coverUrl()).isNull();
        assertThatThrownBy(() -> ProfileService.portfolioFields(outside, before, ME, NOW))
                .hasMessageContaining("표지 사진");
    }

    @Test
    void 학교_과제는_기본_비공개이고_공개_범위는_두_가지뿐이다() {
        assertThat(ProfileService.portfolioFields(form(null, null, true), null, ME, NOW).isPublic()).isFalse();
        assertThatThrownBy(() -> ProfileService.portfolioFields(
                new ProfileDtos.PortfolioForm(null, null, "ALL", false, false, null, 0, null), null, ME, NOW))
                .hasMessageContaining("공개 범위");
    }

    @Test
    void 개인_프로필에는_내가_속한_팀_프로젝트만_담을_수_있다() {
        when(repo.find(1L)).thenReturn(Optional.of(personal(1L, ME, true)));
        doThrow(new BusinessException(ErrorCode.NOT_TEAM_MEMBER)).when(teamAccess).requireMember(99L, ME);

        assertThatThrownBy(() -> service.savePortfolio(1L, 99L, ME, form(false, null, false)))
                .isInstanceOf(BusinessException.class);
        verify(repo, never()).upsertPortfolio(anyLong(), anyLong(), any());
    }

    @Test
    void 팀_프로필에는_그_팀_프로젝트만_담을_수_있다() {
        when(repo.find(2L)).thenReturn(Optional.of(team(2L)));

        assertThatThrownBy(() -> service.savePortfolio(2L, 77L, ME, form(false, null, false)))
                .hasMessageContaining("그 팀의 프로젝트만");
    }

    // ── 누가 고칠 수 있나 ────────────────────────────────

    @Test
    void 남의_개인_프로필은_고칠_수_없다_403() {
        when(repo.find(1L)).thenReturn(Optional.of(personal(1L, OTHER, true)));

        assertThatThrownBy(() -> service.requireOwner(1L, ME))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void 팀_프로필은_팀장_관리자만_고친다() {
        when(repo.find(2L)).thenReturn(Optional.of(team(2L)));
        doThrow(new BusinessException(ErrorCode.MANAGER_ONLY)).when(teamAccess).requireManager(TEAM, ME);

        assertThatThrownBy(() -> service.requireOwner(2L, ME)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.saveTeam(TEAM, ME, new ProfileDtos.ProfileForm(null, null, null, null, null, null, null)))
                .isInstanceOf(BusinessException.class);
        verify(repo, never()).insert(any(), any(), eq(TEAM), any());
    }

    @Test
    void 프로필_값을_정리한다_없는_분야는_막고_기술은_중복을_뺀다() {
        ProfileRepository.Fields f = ProfileService.fields(new ProfileDtos.ProfileForm(" 앱 만드는 팀 ", null,
                List.of("DEV_APP", "DEV_APP"), List.of("React", " React ", ""), null, null, null));
        assertThat(f.headline()).isEqualTo("앱 만드는 팀");
        assertThat(f.categories()).containsExactly("DEV_APP");
        assertThat(f.skills()).containsExactly("React");
        assertThat(f.available()).isTrue();
        assertThat(f.isPublic()).isFalse();

        assertThatThrownBy(() -> ProfileService.fields(new ProfileDtos.ProfileForm(null, null, List.of("COOK"), null, null, null, null)))
                .hasMessageContaining("분야");
    }

    // ── 팀 프로필 화면 ──────────────────────────────────

    @Test
    void 공개하지_않고_판매_중인_서비스도_없는_프로필은_남에게_안_보인다() {
        when(repo.find(1L)).thenReturn(Optional.of(personal(1L, OTHER, false)));
        when(shop.cardsOfProfile(1L, true)).thenReturn(List.of());

        assertThatThrownBy(() -> service.page(1L, ME))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    void 남에게는_공개한_포트폴리오와_판매_중인_서비스만_보여_준다() {
        when(repo.find(1L)).thenReturn(Optional.of(personal(1L, OTHER, true)));
        when(repo.stats(1L)).thenReturn(ProfileDtos.Stats.EMPTY);

        ProfileDtos.ProfilePage page = service.page(1L, ME);

        assertThat(page.mine()).isFalse();
        verify(repo).portfolios(1L, true);
        verify(shop).cardsOfProfile(1L, true);
    }
}

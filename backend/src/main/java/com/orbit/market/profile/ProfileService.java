package com.orbit.market.profile;

import static com.orbit.market.profile.MarketRules.bad;
import static com.orbit.market.profile.MarketRules.forbidden;
import static com.orbit.market.profile.MarketRules.notFound;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.market.service.ShopRepository;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamDto;
import com.orbit.team.TeamService;

/**
 * 마켓 프로필 · 포트폴리오 · 팀 프로필 화면 (A 담당).
 *   개인 프로필: 1인 1개, 본인만 고쳐요.
 *   팀 프로필: 팀당 1개, 팀장·관리자만 고쳐요.
 *   포트폴리오: 내 팀 프로젝트 중에서 골라요. 공개하려면 동의(consent_at)가 꼭 있어야 해요.
 */
@Service
public class ProfileService {

    private final ProfileRepository repository;
    private final ShopRepository shopRepository;
    private final TeamAccess teamAccess;
    private final TeamService teamService;

    public ProfileService(ProfileRepository repository, ShopRepository shopRepository, TeamAccess teamAccess,
                          TeamService teamService) {
        this.repository = repository;
        this.shopRepository = shopRepository;
        this.teamAccess = teamAccess;
        this.teamService = teamService;
    }

    // ── 누가 고칠 수 있나 ────────────────────────────────

    /** 이 프로필을 고칠 수 있는 사람이어야 해요 (개인: 본인, 팀: 팀장·관리자) */
    @Transactional(readOnly = true)
    public ProfileDtos.Profile requireOwner(Long profileId, Long userId) {
        ProfileDtos.Profile p = repository.find(profileId).orElseThrow(() -> notFound("마켓 프로필을 찾을 수 없어요"));
        if (isTeam(p)) {
            teamAccess.requireManager(p.teamId(), userId);
        } else if (!Objects.equals(p.userId(), userId)) {
            throw forbidden("내 프로필만 고칠 수 있어요");
        }
        return p;
    }

    /** 고칠 수 있는지 (예외 없이) */
    public boolean canManage(ProfileDtos.Profile p, Long userId) {
        if (userId == null) {
            return false;
        }
        if (!isTeam(p)) {
            return Objects.equals(p.userId(), userId);
        }
        return repository.myTeams(userId).stream()
                .anyMatch(t -> t.teamId().equals(p.teamId()) && t.canManage());
    }

    // ── 프로필 ──────────────────────────────────────────

    @Transactional(readOnly = true)
    public ProfileDtos.MyProfiles mine(Long userId) {
        ProfileDtos.Profile personal = repository.findByUser(userId).orElse(null);
        List<ProfileDtos.TeamSlot> teams = repository.myTeams(userId).stream()
                .map(t -> new ProfileDtos.TeamSlot(t.teamId(), t.teamName(), t.role(), t.canManage(),
                        repository.findByTeam(t.teamId()).orElse(null)))
                .toList();
        return new ProfileDtos.MyProfiles(personal, teams);
    }

    /** 개인 프로필: 없으면 만들고 있으면 고쳐요 */
    @Transactional
    public ProfileDtos.Profile savePersonal(Long userId, ProfileDtos.ProfileForm form) {
        ProfileRepository.Fields f = fields(form);
        Long id = repository.findByUser(userId)
                .map(p -> {
                    repository.update(p.id(), f);
                    return p.id();
                })
                .orElseGet(() -> repository.insert("USER", userId, null, f));
        return repository.find(id).orElseThrow();
    }

    /** 팀 프로필 고치기: 팀장·관리자만. 쓰던 Orbit 팀에 새로 붙일 수는 없어요 (작업팀은 createCrew 로 새로 만들어요) */
    @Transactional
    public ProfileDtos.Profile saveTeam(Long teamId, Long userId, ProfileDtos.ProfileForm form) {
        teamAccess.requireManager(teamId, userId);
        if (repository.isContractWorkspace(teamId)) {
            throw new com.orbit.common.error.BusinessException(com.orbit.common.error.ErrorCode.INVALID_INPUT,
                    "외주 진행용 팀 공간에는 공개 프로필을 만들 수 없어요. 원래 팀이나 내 프로필로 활동해 주세요");
        }
        Long id = repository.findByTeam(teamId)
                .orElseThrow(() -> bad("마켓에서 쓸 팀은 새로 만들어 주세요. 쓰던 Orbit 팀은 그대로 쓸 수 없어요")).id();
        repository.update(id, fields(form));
        return repository.find(id).orElseThrow();
    }

    /**
     * 마켓 웹에서 처음 온 사람도 Orbit 에 다녀오지 않고 크루를 만들 수 있게:
     * Orbit 팀 만들기(TeamService.create)를 그대로 불러서 팀을 만들고(만든 사람이 팀장) 크루 프로필을 저장해요.
     * 개발 분야가 있으면 개발 템플릿(보드 칸·메뉴), 아니면 빈 템플릿. 한 트랜잭션이라 하나라도 실패하면 팀도 안 생겨요.
     */
    @Transactional
    public ProfileDtos.Crew createCrew(Long userId, ProfileDtos.CrewForm form) {
        if (form == null || form.name() == null || form.name().isBlank()) {
            throw bad("팀 이름을 입력해 주세요");
        }
        String name = form.name().strip();
        if (name.length() > 100) {
            throw bad("팀 이름은 100자까지예요");
        }
        ProfileRepository.Fields f = fields(new ProfileDtos.ProfileForm(form.headline(), form.bio(), form.categories(),
                form.skills(), true, form.isPublic() == null || form.isPublic(), form.avatarUrl()));
        boolean dev = f.categories().stream().anyMatch(c -> c.startsWith("DEV"));
        TeamDto.Detail team = teamService.create(new TeamDto.CreateRequest(name, name, dev ? "DEV" : "BLANK", null,
                f.headline(), null, null), userId);
        Long teamId = team.team().id();
        Long id = repository.insert("TEAM", null, teamId, f);
        return new ProfileDtos.Crew(teamId, team.team().name(), team.team().slug(), repository.find(id).orElseThrow());
    }

    static ProfileRepository.Fields fields(ProfileDtos.ProfileForm form) {
        if (form == null) {
            throw bad("프로필 내용을 보내 주세요");
        }
        return new ProfileRepository.Fields(
                MarketRules.text(form.headline(), 200, "한 줄 소개"),
                MarketRules.text(form.bio(), 3000, "소개"),
                MarketRules.categories(form.categories()),
                MarketRules.words(form.skills(), 20, 50, "기술 스택"),
                form.available() == null || form.available(),
                Boolean.TRUE.equals(form.isPublic()),
                com.orbit.market.common.MarketImages.check(form.avatarUrl(), "프로필 사진"));
    }

    // ── 포트폴리오 ──────────────────────────────────────

    /** 포트폴리오로 고를 수 있는 프로젝트 (개인: 내가 속한 팀 전부, 팀: 그 팀) + 이미 고른 것 */
    @Transactional(readOnly = true)
    public List<ProfileDtos.Candidate> candidates(Long profileId, Long userId) {
        ProfileDtos.Profile p = requireOwner(profileId, userId);
        List<Long> teamIds = isTeam(p)
                ? List.of(p.teamId())
                : repository.allMyTeams(userId).stream().map(ProfileRepository.MyTeam::teamId).toList();
        Map<Long, ProfileDtos.Portfolio> chosen = repository.portfolios(profileId, false).stream()
                .collect(Collectors.toMap(ProfileDtos.Portfolio::teamId, Function.identity()));
        return repository.projects(teamIds).stream()
                .map(r -> new ProfileDtos.Candidate(r.teamId(), r.teamName(), r.facts(), chosen.get(r.teamId())))
                .toList();
    }

    /** 이 프로젝트(팀)를 포트폴리오로 담거나 고쳐요 */
    @Transactional
    public ProfileDtos.Portfolio savePortfolio(Long profileId, Long teamId, Long userId, ProfileDtos.PortfolioForm form) {
        ProfileDtos.Profile p = requireOwner(profileId, userId);
        if (isTeam(p)) {
            if (!p.teamId().equals(teamId)) {
                throw bad("팀 프로필에는 그 팀의 프로젝트만 담을 수 있어요");
            }
        } else {
            teamAccess.requireMember(teamId, userId);
        }
        ProfileRepository.ExistingPortfolio before = repository.existingPortfolio(profileId, teamId).orElse(null);
        ProfileRepository.PortfolioFields f = portfolioFields(form, before, userId, OffsetDateTime.now());
        Long id = repository.upsertPortfolio(profileId, teamId, f);
        return repository.portfolio(id).orElseThrow();
    }

    /**
     * 포트폴리오 값 검사.
     * 동의: consent=true 면 지금 동의, false 면 동의 철회(그러면 비공개). 비우면 전에 한 동의를 그대로 써요.
     * 공개하려면 동의가 꼭 있어야 해요. 학교 과제는 처음 담을 때 비공개가 기본이에요.
     */
    static ProfileRepository.PortfolioFields portfolioFields(ProfileDtos.PortfolioForm form,
                                                             ProfileRepository.ExistingPortfolio before,
                                                             Long userId, OffsetDateTime now) {
        if (form == null) {
            throw bad("포트폴리오 내용을 보내 주세요");
        }
        String visibility = form.visibility() == null ? "RESULT" : form.visibility();
        if (!visibility.equals("RESULT") && !visibility.equals("PROCESS")) {
            throw bad("공개 범위는 RESULT(작업물만) 또는 PROCESS(과정까지) 중에서 골라 주세요");
        }
        boolean assignment = Boolean.TRUE.equals(form.isAssignment());
        boolean wantPublic = Boolean.TRUE.equals(form.isPublic());

        OffsetDateTime consentAt = before == null ? null : before.consentAt();
        Long consentBy = before == null ? null : before.consentBy();
        if (Boolean.TRUE.equals(form.consent()) && consentAt == null) {
            consentAt = now;
            consentBy = userId;
        } else if (Boolean.FALSE.equals(form.consent())) {
            consentAt = null;
            consentBy = null;
        }
        if (wantPublic && consentAt == null) {
            throw bad(assignment
                    ? "학교 과제는 팀원·학교 규정을 확인하고 공개에 동의해야 공개할 수 있어요"
                    : "공개하려면 먼저 공개에 동의해 주세요");
        }
        int sortOrder = form.sortOrder() == null ? 0 : Math.max(0, form.sortOrder());
        // 표지 사진: 안 보내면(null) 전 사진 그대로 (순서만 바꿀 때 사진이 지워지지 않게), "" 면 빼기
        String coverUrl = form.coverUrl() == null
                ? (before == null ? null : before.coverUrl())
                : com.orbit.market.common.MarketImages.check(form.coverUrl(), "포트폴리오 표지 사진");
        return new ProfileRepository.PortfolioFields(
                MarketRules.text(form.title(), 200, "포트폴리오 제목"),
                MarketRules.text(form.summary(), 2000, "포트폴리오 설명"),
                visibility, assignment, wantPublic, consentAt, consentBy, sortOrder, coverUrl);
    }

    @Transactional
    public void deletePortfolio(Long profileId, Long portfolioId, Long userId) {
        requireOwner(profileId, userId);
        ProfileDtos.Portfolio f = repository.portfolio(portfolioId)
                .filter(x -> x.profileId().equals(profileId))
                .orElseThrow(() -> notFound("포트폴리오를 찾을 수 없어요"));
        repository.deletePortfolio(f.id());
    }

    // ── 팀(작업자) 프로필 화면 ──────────────────────────

    /**
     * 누구나 볼 수 있어요. 공개 안 한 프로필은 주인만 보지만, 판매 중인 서비스가 있으면 구매자도 볼 수 있어요.
     * 남에게는 공개한 포트폴리오와 판매 중인 서비스만 보여요.
     */
    @Transactional(readOnly = true)
    public ProfileDtos.ProfilePage page(Long profileId, Long userId) {
        ProfileDtos.Profile p = repository.find(profileId).orElseThrow(() -> notFound("마켓 프로필을 찾을 수 없어요"));
        boolean mine = canManage(p, userId);
        var services = shopRepository.cardsOfProfile(profileId, !mine);
        if (!p.isPublic() && !mine && services.isEmpty()) {
            throw notFound("마켓 프로필을 찾을 수 없어요");
        }
        return new ProfileDtos.ProfilePage(p, mine, repository.stats(profileId),
                repository.portfolios(profileId, !mine), services, repository.reviews(profileId),
                isTeam(p) ? repository.crewMembers(p.teamId()) : List.of());
    }

    private static boolean isTeam(ProfileDtos.Profile p) {
        return "TEAM".equals(p.ownerType());
    }
}

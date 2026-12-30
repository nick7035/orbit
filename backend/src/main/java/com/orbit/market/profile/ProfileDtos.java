package com.orbit.market.profile;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.orbit.market.service.ShopDtos;

/** 마켓 프로필 · 포트폴리오 · 팀 프로필 화면에서 주고받는 모양 */
public final class ProfileDtos {

    private ProfileDtos() {
    }

    /** ownerType: USER(개인) / TEAM(팀). name 은 개인이면 회원 이름, 팀이면 팀 이름 */
    /** avatarUrl: 프로필 사진 (/api/market/images/…, 없으면 null) */
    public record Profile(Long id, String ownerType, Long userId, Long teamId, String name, String headline, String bio,
                          List<String> categories, List<String> skills, boolean available, boolean isPublic,
                          OffsetDateTime createdAt, String avatarUrl) {}

    /** 내 프로필 한눈에: 개인 프로필 + 내가 속한 팀마다 팀 프로필 */
    public record MyProfiles(Profile personal, List<TeamSlot> teams) {}

    public record TeamSlot(Long teamId, String teamName, String myRole, boolean canManage, Profile profile) {}

    /** 만들기·고치기. 빈 칸(null)이면 기본값 (available=true, isPublic=false) */
    public record ProfileForm(String headline, String bio, List<String> categories, List<String> skills,
                              Boolean available, Boolean isPublic, String avatarUrl) {}

    /**
     * 마켓에서 바로 크루 만들기. 뒤에서 Orbit 팀이 같이 만들어지고 만든 사람이 크루장(팀장)이 돼요.
     * name 은 크루(팀) 이름, 나머지는 크루 프로필과 같아요. 공개 여부를 비우면 바로 공개해요
     */
    public record CrewForm(String name, String headline, String bio, List<String> categories, List<String> skills,
                           Boolean isPublic, String avatarUrl) {}

    /** 만든 크루: Orbit 팀 번호 · 가입 주소(크루원 초대용) · 크루 프로필 */
    public record Crew(Long teamId, String teamName, String slug, Profile profile) {}

    /** visibility: RESULT(결과물만) / PROCESS(과정까지). 프로젝트 숫자는 팀 보드에서 바로 세요 */
    public record Portfolio(Long id, Long profileId, Long teamId, String teamName, String title, String summary,
                            String visibility, boolean isAssignment, boolean isPublic, OffsetDateTime consentAt,
                            int sortOrder, String coverUrl, ProjectFacts facts) {}

    public record ProjectFacts(String projectName, int memberCount, int doneTasks, int totalTasks, int files,
                               LocalDate finalDeadline, OffsetDateTime startedAt) {}

    /** 포트폴리오로 고를 수 있는 내 프로젝트(팀). 이미 골랐으면 portfolio 가 있어요 */
    public record Candidate(Long teamId, String teamName, ProjectFacts facts, Portfolio portfolio) {}

    /**
     * consent: true 면 지금 동의, false 면 동의 철회(비공개로). 공개(isPublic)하려면 동의가 있어야 해요.
     * coverUrl: 표지 사진. 비우면(null) 전 사진을 그대로, 빈 글자("")면 사진을 빼고 자동 표지로 돌아가요
     */
    public record PortfolioForm(String title, String summary, String visibility, Boolean isAssignment,
                                Boolean isPublic, Boolean consent, Integer sortOrder, String coverUrl) {}

    /** 인증 지표 (market_profile_stats 뷰, 사용자가 고칠 수 없는 숫자) */
    public record Stats(int verifiedProjects, int completedContracts, int approvedMilestones, int onTimeMilestones,
                        int revisionRequests, int repeatClients, int reviewCount, Double avgRating,
                        Double firstReplyMinutes) {
        public static final Stats EMPTY = new Stats(0, 0, 0, 0, 0, 0, 0, null, null);
    }

    public record Review(Long id, String clientName, int rating, String content, String reply,
                         OffsetDateTime createdAt, OffsetDateTime repliedAt) {}

    /** 팀(작업자) 프로필 화면. mine 이면 비공개 포트폴리오·판매 중이 아닌 서비스도 보여요 */
    public record ProfilePage(Profile profile, boolean mine, Stats stats, List<Portfolio> portfolios,
                              List<ShopDtos.ServiceCard> services, List<Review> reviews, List<Member> members) {}

    /** 크루원 (크루 프로필에만, 개인이면 빈 목록). role: LEADER(크루장) / MANAGER / MEMBER */
    public record Member(Long userId, String name, String avatarUrl, String role) {}
}

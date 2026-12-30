package com.orbit.market.service;

import java.time.OffsetDateTime;
import java.util.List;

import com.orbit.market.common.MilestonePlan;

/** 서비스 판매 · 마켓 목록 · 구매에서 주고받는 모양 (A) */
public final class ShopDtos {

    private ShopDtos() {
    }

    /** 패키지 한 단. tier: BASIC / STANDARD / PREMIUM. name 이 비면 베이직/스탠다드/프리미엄 */
    /** milestones: 단계 [{title, ratioPct}] (비율 합 100). 비우면 "작업 100%" 한 단계. days 는 보지 않아요 (작업 기간을 비율대로 나눠요) */
    public record PackageForm(String tier, String name, Integer price, Integer days, Integer revisions,
                              String description, List<String> includes, List<MilestonePlan.Step> milestones) {
        public PackageForm(String tier, String name, Integer price, Integer days, Integer revisions,
                           String description, List<String> includes) {
            this(tier, name, price, days, revisions, description, includes, null);
        }
    }

    /** 추가 옵션. extraDays 는 빠른 작업이면 음수 */
    public record OptionForm(String title, Integer price, Integer extraDays) {}

    /** 서비스 만들기·고치기. profileId 는 만들 때만 봐요 (어느 프로필로 팔지) */
    public record ServiceForm(Long profileId, String title, String category, String description, String thumbnailUrl,
                              List<PackageForm> packages, List<OptionForm> options, List<Long> portfolioIds) {}

    /** status: PUBLISHED(판매 중) / PAUSED(잠시 멈춤) */
    public record StatusForm(String status) {}

    /** milestones: 정해 둔 단계 (비었으면 주문 때 "작업 100%" 한 단계) */
    public record Package(Long id, String tier, String name, int price, int days, int revisions, String description,
                          List<String> includes, List<MilestonePlan.Step> milestones) {
        public Package(Long id, String tier, String name, int price, int days, int revisions, String description,
                       List<String> includes) {
            this(id, tier, name, price, days, revisions, description, includes, List.of());
        }
    }

    public record Option(Long id, String title, int price, int extraDays) {}

    /**
     * 목록 카드. minPrice = 가장 싼 패키지 ("○○원부터"), orders = 취소 안 된 구매 수.
     * firstReplyMinutes = 첫 답변까지 걸린 시간 중간값(분, 없으면 null), repeatClients = 두 번 이상 맡긴 의뢰인 수
     */
    public record ServiceCard(Long id, String title, String category, String thumbnailUrl, String status,
                              Integer minPrice, Long profileId, String profileName, String ownerType,
                              int verifiedProjects, int reviewCount, Double avgRating, int orders,
                              OffsetDateTime createdAt, Double firstReplyMinutes, int repeatClients,
                              String profileAvatarUrl, boolean isNew, double popularity, long viewCount) {
        /** orders: 결제된 외주 수 (결제 대기·취소 빼고). isNew: 올린 지 14일 안. popularity: 인기 점수 (인기순). viewCount: 누적 조회수 */
        public ServiceCard(Long id, String title, String category, String thumbnailUrl, String status,
                           Integer minPrice, Long profileId, String profileName, String ownerType,
                           int verifiedProjects, int reviewCount, Double avgRating, int orders,
                           OffsetDateTime createdAt, Double firstReplyMinutes, int repeatClients, String profileAvatarUrl) {
            this(id, title, category, thumbnailUrl, status, minPrice, profileId, profileName, ownerType, verifiedProjects,
                    reviewCount, avgRating, orders, createdAt, firstReplyMinutes, repeatClients, profileAvatarUrl, false, 0, 0);
        }
    }

    /**
     * 프로필 카드의 대표 작업 (최대 3개).
     *
     * @param kind     ORBIT(Orbit 팀 프로젝트, "✓ 인증") / WORK(직접 등록 작업물)
     * @param coverUrl 직접 등록 작업물의 첫 이미지 (서명 주소, 없으면 null)
     */
    public record Showcase(String kind, Long id, String title, String coverUrl) {}

    /** 맡길 사람 찾기의 프로필 카드 (왼쪽 프로필 + 오른쪽 대표 작업) */
    public record ProfileCard(Long id, String ownerType, String name, String headline, List<String> categories,
                              List<String> skills, boolean available, int verifiedProjects, int completedContracts,
                              int reviewCount, Double avgRating, Integer minPrice, int serviceCount,
                              Double firstReplyMinutes, int repeatClients, List<Showcase> showcase,
                              String avatarUrl, boolean isNew, double popularity) {
        public ProfileCard withShowcase(List<Showcase> items) {
            return new ProfileCard(id, ownerType, name, headline, categories, skills, available, verifiedProjects,
                    completedContracts, reviewCount, avgRating, minPrice, serviceCount, firstReplyMinutes,
                    repeatClients, items, avatarUrl, isNew, popularity);
        }
    }

    /** 분야 거르기에서 "분야를 고르지 않은 것(미지정)" 을 뜻하는 값 */
    public static final String NO_CATEGORY = "NONE";

    /**
     * 마켓 목록 거르기.
     *
     * @param category 분야 하나, NO_CATEGORY(NONE) 면 분야 없는 것만, null 이면 전부
     * @param sort     latest(최신) / popular(인기) / rating(평점) / reviews(후기 많은 순)
     * @param q        검색어 (서비스: 제목·설명, 프로필: 이름·소개·기술). 비면 전부
     * @param minPrice "○○원부터" 가 이 금액 이상 (null 이면 제한 없음)
     * @param maxPrice "○○원부터" 가 이 금액 이하
     */
    public record ListFilter(String category, String ownerType, boolean verifiedOnly, String sort, String q,
                             Integer minPrice, Integer maxPrice) {}

    /** 서비스 상세의 판매자 요약 */
    public record Seller(Long id, String ownerType, String name, String headline, boolean available,
                         int verifiedProjects, int completedContracts, int reviewCount, Double avgRating,
                         String avatarUrl) {}

    public record PortfolioBrief(Long id, Long teamId, String title, String summary, String visibility,
                                 boolean isPublic) {}

    /** 서비스 상세. mine 이면 고칠 수 있어요 */
    public record ServiceDetail(Long id, String title, String category, String description, String thumbnailUrl,
                                String status, boolean mine, Seller seller, List<Package> packages,
                                List<Option> options, List<PortfolioBrief> portfolios, int orders,
                                OffsetDateTime createdAt, long viewCount) {}

    /** 구매하기: 패키지 하나 + 고른 옵션 */
    public record PurchaseForm(Long packageId, List<Long> optionIds) {}

    /** 금액·기간 계산 결과 */
    public record Price(int amount, int days) {}

    /** 구매 결과. orderId 로 계약금 보내기(C) 화면 /market/pay/{orderId} 를 열어요 */
    public record PurchaseResult(long contractId, String orderId, int amount, int days) {}
}

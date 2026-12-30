package com.orbit.market.service;

import static com.orbit.market.profile.MarketRules.bad;
import static com.orbit.market.profile.MarketRules.notFound;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.market.common.MilestonePlan;
import com.orbit.market.contract.ContractDtos;
import com.orbit.market.admin.MarketAdminActions;
import com.orbit.market.contract.ContractService;
import com.orbit.market.profile.MarketRules;
import com.orbit.market.profile.ProfileDtos;
import com.orbit.market.profile.ProfileRepository;
import com.orbit.market.profile.ProfileService;

/**
 * 서비스 판매 · 마켓 목록 · 구매하기 (A 담당).
 *   서비스 상태: DRAFT(작성 중) → PUBLISHED(판매 중) ↔ PAUSED(잠시 멈춤). 판매 중인 것만 목록에 보여요.
 *   패키지: BASIC 은 꼭, STANDARD·PREMIUM 은 골라서 (최대 3단).
 *   구매: 금액 = 패키지 가격 + 고른 옵션 합, 기간 = 패키지 기간 + 옵션 extra_days → C 의 계약 만들기를 불러요.
 */
@Service
public class ShopService {

    static final List<String> TIERS = List.of("BASIC", "STANDARD", "PREMIUM");
    static final Map<String, String> TIER_NAMES = Map.of("BASIC", "베이직", "STANDARD", "스탠다드", "PREMIUM", "프리미엄");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final ShopRepository repository;
    private final ProfileRepository profileRepository;
    private final ProfileService profileService;
    private final ContractService contractService;
    private final MarketAdminActions adminActions;
    private final Supplier<LocalDate> today;

    @Autowired
    public ShopService(ShopRepository repository, ProfileRepository profileRepository, ProfileService profileService,
                       ContractService contractService, MarketAdminActions adminActions) {
        this(repository, profileRepository, profileService, contractService, adminActions, () -> LocalDate.now(SEOUL));
    }

    /** 테스트에서 오늘 날짜를 정해 쓰려고 */
    ShopService(ShopRepository repository, ProfileRepository profileRepository, ProfileService profileService,
                ContractService contractService, MarketAdminActions adminActions, Supplier<LocalDate> today) {
        this.repository = repository;
        this.profileRepository = profileRepository;
        this.profileService = profileService;
        this.contractService = contractService;
        this.adminActions = adminActions;
        this.today = today;
    }

    // ── 목록 ────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<ShopDtos.ServiceCard> services(String category, String owner, boolean verifiedOnly, String sort) {
        return services(category, owner, verifiedOnly, sort, null, null, null);
    }

    /** 검색어(q)·가격대(○○원부터)까지 거르기 */
    @Transactional(readOnly = true)
    public List<ShopDtos.ServiceCard> services(String category, String owner, boolean verifiedOnly, String sort,
                                               String q, Integer minPrice, Integer maxPrice) {
        return repository.publishedCards(filter(category, owner, verifiedOnly, sort, q, minPrice, maxPrice));
    }

    @Transactional(readOnly = true)
    public List<ShopDtos.ProfileCard> profiles(String category, String owner, boolean verifiedOnly, String sort) {
        return profiles(category, owner, verifiedOnly, sort, null, null, null);
    }

    @Transactional(readOnly = true)
    public List<ShopDtos.ProfileCard> profiles(String category, String owner, boolean verifiedOnly, String sort,
                                               String q, Integer minPrice, Integer maxPrice) {
        return repository.publicProfiles(filter(category, owner, verifiedOnly, sort, q, minPrice, maxPrice));
    }

    /** 한 페이지 크기 상한 */
    public static final int MAX_PAGE_SIZE = 60;

    /** 서비스 한 페이지 (page 는 0부터) */
    @Transactional(readOnly = true)
    public List<ShopDtos.ServiceCard> services(String category, String owner, boolean verifiedOnly, String sort,
                                               String q, Integer minPrice, Integer maxPrice, int page, int size) {
        return repository.publishedCards(filter(category, owner, verifiedOnly, sort, q, minPrice, maxPrice),
                pageSize(size), offset(page, size));
    }

    @Transactional(readOnly = true)
    public long countServices(String category, String owner, boolean verifiedOnly, String q,
                              Integer minPrice, Integer maxPrice) {
        return repository.countPublished(filter(category, owner, verifiedOnly, "latest", q, minPrice, maxPrice));
    }

    /** 프로필 한 페이지 (page 는 0부터) */
    @Transactional(readOnly = true)
    public List<ShopDtos.ProfileCard> profiles(String category, String owner, boolean verifiedOnly, String sort,
                                               String q, Integer minPrice, Integer maxPrice, int page, int size) {
        return repository.publicProfiles(filter(category, owner, verifiedOnly, sort, q, minPrice, maxPrice),
                pageSize(size), offset(page, size));
    }

    @Transactional(readOnly = true)
    public long countProfiles(String category, String owner, boolean verifiedOnly, String q,
                              Integer minPrice, Integer maxPrice) {
        return repository.countProfiles(filter(category, owner, verifiedOnly, "latest", q, minPrice, maxPrice));
    }

    static int pageSize(int size) {
        return Math.max(1, Math.min(size, MAX_PAGE_SIZE));
    }

    static int offset(int page, int size) {
        if (page < 0 || page > 10_000) {
            throw bad("페이지 번호가 올바르지 않아요");
        }
        return page * pageSize(size);
    }

    /** 거르기 값 검사 (분야·개인/팀·정렬·검색어·가격대) */
    static ShopDtos.ListFilter filter(String category, String owner, boolean verifiedOnly, String sort, String q,
                                      Integer minPrice, Integer maxPrice) {
        String query = q == null || q.isBlank() ? null : q.strip();
        if (query != null && query.length() > 100) {
            throw bad("검색어는 100자까지예요");
        }
        if ((minPrice != null && minPrice < 0) || (maxPrice != null && maxPrice < 0)) {
            throw bad("가격은 0원 이상으로 골라 주세요");
        }
        if (minPrice != null && maxPrice != null && minPrice > maxPrice) {
            throw bad("최소 가격이 최대 가격보다 클 수 없어요");
        }
        // NONE = 분야를 고르지 않은 것(미지정)만
        String cat = ShopDtos.NO_CATEGORY.equals(category) ? ShopDtos.NO_CATEGORY : MarketRules.category(category);
        return new ShopDtos.ListFilter(cat, ownerType(owner), verifiedOnly, sort(sort),
                query, minPrice, maxPrice);
    }

    /** 내가 고칠 수 있는 프로필(개인 + 내가 관리하는 팀)의 서비스 전부 (작성 중·멈춤 포함) */
    @Transactional(readOnly = true)
    public List<ShopDtos.ServiceCard> mine(Long userId) {
        ProfileDtos.MyProfiles my = profileService.mine(userId);
        List<ShopDtos.ServiceCard> out = new ArrayList<>();
        if (my.personal() != null) {
            out.addAll(repository.cardsOfProfile(my.personal().id(), false));
        }
        my.teams().stream()
                .filter(t -> t.canManage() && t.profile() != null)
                .forEach(t -> out.addAll(repository.cardsOfProfile(t.profile().id(), false)));
        return out;
    }

    static String ownerType(String owner) {
        if (owner == null || owner.isBlank()) {
            return null;
        }
        if (!owner.equals("USER") && !owner.equals("TEAM")) {
            throw bad("개인(USER) 또는 팀(TEAM) 중에서 골라 주세요");
        }
        return owner;
    }

    /** 정렬: latest(최신) / popular(인기) / rating(평점) / reviews(후기 많은 순). 비면 최신 */
    static String sort(String sort) {
        if (sort == null || sort.isBlank()) {
            return "latest";
        }
        if (List.of("latest", "popular", "rating", "reviews").contains(sort)) {
            return sort;
        }
        throw bad("정렬은 latest(최신) / popular(인기) / rating(평점) / reviews(리뷰 많은 순) 중에서 골라 주세요");
    }

    // ── 상세 ────────────────────────────────────────────

    /** 판매 중이 아닌 서비스는 주인만 볼 수 있어요 (남에게는 없는 것처럼) */
    @Transactional(readOnly = true)
    public ShopDtos.ServiceDetail detail(Long serviceId, Long userId) {
        ShopRepository.ServiceRow s = repository.find(serviceId).orElseThrow(ShopService::serviceNotFound);
        ProfileDtos.Profile p = profileRepository.find(s.profileId()).orElseThrow(ShopService::serviceNotFound);
        boolean mine = profileService.canManage(p, userId);
        if (!mine && !"PUBLISHED".equals(s.status())) {
            throw serviceNotFound();
        }
        ProfileDtos.Stats st = profileRepository.stats(p.id());
        ShopDtos.Seller seller = new ShopDtos.Seller(p.id(), p.ownerType(), p.name(), p.headline(), p.available(),
                st.verifiedProjects(), st.completedContracts(), st.reviewCount(), st.avgRating(), p.avatarUrl());
        ShopDtos.ServiceCard card = repository.card(serviceId).orElseThrow(ShopService::serviceNotFound);
        return new ShopDtos.ServiceDetail(s.id(), s.title(), s.category(), s.description(), s.thumbnailUrl(),
                s.status(), mine, seller, repository.packages(serviceId), repository.options(serviceId),
                repository.portfolios(serviceId, !mine), card.orders(), card.createdAt(), card.viewCount());
    }

    // ── 만들기 · 고치기 · 상태 ──────────────────────────

    @Transactional
    public ShopDtos.ServiceDetail create(ShopDtos.ServiceForm form, Long userId) {
        if (form == null || form.profileId() == null) {
            throw bad("어느 프로필로 팔지 골라 주세요");
        }
        ProfileDtos.Profile p = profileService.requireOwner(form.profileId(), userId);
        Valid v = validate(form, repository.portfolioIdsOf(p.id()));
        Long id = repository.insert(p.id(), v.fields());
        save(id, v);
        return detail(id, userId);
    }

    @Transactional
    public ShopDtos.ServiceDetail update(Long serviceId, ShopDtos.ServiceForm form, Long userId) {
        ShopRepository.ServiceRow s = requireMine(serviceId, userId);
        Valid v = validate(form, repository.portfolioIdsOf(s.profileId()));
        List<String> keep = v.packages().stream().map(ShopDtos.Package::tier).toList();
        for (String tier : repository.tiersInUse(serviceId)) {
            if (!keep.contains(tier)) {
                throw bad("이미 구매한 사람이 있는 " + TIER_NAMES.get(tier)
                        + " 패키지는 뺄 수 없어요. 그만 팔려면 서비스를 '잠시 멈춤'으로 바꿔 주세요");
            }
        }
        repository.update(serviceId, v.fields());
        save(serviceId, v);
        return detail(serviceId, userId);
    }

    private void save(Long serviceId, Valid v) {
        repository.replacePackages(serviceId, v.packages());
        repository.replaceOptions(serviceId, v.options());
        repository.replacePortfolios(serviceId, v.portfolioIds());
    }

    /** DRAFT → PUBLISHED, PUBLISHED ↔ PAUSED. 작성 중으로 되돌리기는 없어요 */
    @Transactional
    public ShopDtos.ServiceDetail changeStatus(Long serviceId, ShopDtos.StatusForm form, Long userId) {
        ShopRepository.ServiceRow s = requireMine(serviceId, userId);
        String next = form == null ? null : form.status();
        if (!canMove(s.status(), next)) {
            throw bad("'" + s.status() + "' 에서 '" + next + "' 로는 바꿀 수 없어요");
        }
        if ("PUBLISHED".equals(next) && adminActions.stopped(MarketAdminActions.Target.SERVICE, serviceId)) {
            throw bad("관리자가 판매를 멈춘 서비스예요. 알림에서 이유를 확인해 주세요");
        }
        if ("PUBLISHED".equals(next) && repository.packages(serviceId).isEmpty()) {
            throw bad("패키지가 하나도 없으면 판매할 수 없어요");
        }
        repository.setStatus(serviceId, next);
        return detail(serviceId, userId);
    }

    /**
     * 내 서비스 지우기. 되돌릴 수 없어요. 이미 시작한 외주·리뷰가 가리키고 있어서 줄은 남기고 DELETED 로만 바꿔요
     * (관리자가 지울 때와 같은 상태라 내 서비스·마켓 목록·상세 어디에도 안 나와요).
     */
    @Transactional
    public void delete(Long serviceId, Long userId) {
        requireMine(serviceId, userId);
        repository.setStatus(serviceId, "DELETED");
    }

    static boolean canMove(String from, String to) {
        if (to == null || from.equals(to)) {
            return false;
        }
        return switch (from) {
            case "DRAFT" -> to.equals("PUBLISHED");
            case "PUBLISHED" -> to.equals("PAUSED");
            case "PAUSED" -> to.equals("PUBLISHED");
            default -> false;
        };
    }

    private ShopRepository.ServiceRow requireMine(Long serviceId, Long userId) {
        ShopRepository.ServiceRow s = repository.find(serviceId).orElseThrow(ShopService::serviceNotFound);
        profileService.requireOwner(s.profileId(), userId);
        return s;
    }

    /** 검사를 마친 서비스 값 */
    record Valid(ShopRepository.Fields fields, List<ShopDtos.Package> packages, List<ShopDtos.Option> options,
                 List<Long> portfolioIds) {}

    static Valid validate(ShopDtos.ServiceForm form, List<Long> myPortfolioIds) {
        if (form == null) {
            throw bad("서비스 내용을 보내 주세요");
        }
        String title = MarketRules.text(form.title(), 200, "서비스 제목");
        if (title == null) {
            throw bad("서비스 제목을 입력해 주세요");
        }
        // 올린 사진(/api/market/images/…) 이나, 예전에 주소로 넣어 둔 http(s) 썸네일(수정할 때 막히지 않게)
        String thumbnail = MarketRules.text(form.thumbnailUrl(), 500, "썸네일 주소");
        if (thumbnail != null && !thumbnail.startsWith("https://") && !thumbnail.startsWith("http://")) {
            thumbnail = com.orbit.market.common.MarketImages.check(thumbnail, "썸네일");
        }
        ShopRepository.Fields fields = new ShopRepository.Fields(title, MarketRules.category(form.category()),
                MarketRules.text(form.description(), 10000, "서비스 설명"), thumbnail);

        List<ShopDtos.PackageForm> pf = form.packages() == null ? List.of() : form.packages();
        if (pf.isEmpty() || pf.size() > 3) {
            throw bad("패키지는 1~3개예요 (베이직은 꼭 있어야 해요)");
        }
        Map<String, ShopDtos.Package> byTier = new LinkedHashMap<>();
        for (ShopDtos.PackageForm k : pf) {
            if (k == null || k.tier() == null || !TIERS.contains(k.tier())) {
                throw bad("패키지 단은 BASIC·STANDARD·PREMIUM 중에서 골라 주세요");
            }
            if (byTier.containsKey(k.tier())) {
                throw bad("같은 단의 패키지가 두 개예요: " + TIER_NAMES.get(k.tier()));
            }
            String label = TIER_NAMES.get(k.tier());
            int price = need(k.price(), label + " 가격");
            int days = need(k.days(), label + " 작업 기간");
            int revisions = k.revisions() == null ? 0 : k.revisions();
            if (price < ContractService.MIN_AMOUNT || price > ContractService.MAX_AMOUNT) {
                throw bad(label + " 가격은 1,000원 ~ 10억 원 사이로 정해 주세요");
            }
            if (days < 1 || days > 3650) {
                throw bad(label + " 작업 기간은 1일 ~ 3650일 사이로 정해 주세요");
            }
            if (revisions < 0) {
                throw bad(label + " 무료 수정 횟수는 0 이상이에요");
            }
            byTier.put(k.tier(), new ShopDtos.Package(null, k.tier(), MarketRules.text(k.name(), 100, label + " 이름"),
                    price, days, revisions, MarketRules.text(k.description(), 2000, label + " 설명"),
                    MarketRules.words(k.includes(), 20, 200, label + " 포함 내용"), packageSteps(k.milestones(), days, label)));
        }
        if (!byTier.containsKey("BASIC")) {
            throw bad("베이직 패키지는 꼭 있어야 해요");
        }
        List<ShopDtos.Package> packages = TIERS.stream().filter(byTier::containsKey).map(byTier::get).toList();

        List<ShopDtos.Option> options = new ArrayList<>();
        for (ShopDtos.OptionForm o : form.options() == null ? List.<ShopDtos.OptionForm>of() : form.options()) {
            String t = o == null ? null : MarketRules.text(o.title(), 200, "옵션 이름");
            if (t == null) {
                throw bad("옵션 이름을 입력해 주세요");
            }
            int price = need(o.price(), "'" + t + "' 옵션 가격");
            if (price < 0 || price > ContractService.MAX_AMOUNT) {
                throw bad("'" + t + "' 옵션 가격은 0원 ~ 10억 원 사이로 정해 주세요");
            }
            int extra = o.extraDays() == null ? 0 : o.extraDays();
            if (extra < -365 || extra > 365) {
                throw bad("'" + t + "' 옵션의 추가 기간을 다시 확인해 주세요");
            }
            options.add(new ShopDtos.Option(null, t, price, extra));
        }
        if (options.size() > 20) {
            throw bad("옵션은 20개까지예요");
        }

        Set<Long> allowed = new HashSet<>(myPortfolioIds);
        List<Long> portfolioIds = new ArrayList<>();
        for (Long id : form.portfolioIds() == null ? List.<Long>of() : form.portfolioIds()) {
            if (id == null || portfolioIds.contains(id)) {
                continue;
            }
            if (!allowed.contains(id)) {
                throw bad("이 프로필의 포트폴리오만 서비스에 붙일 수 있어요");
            }
            portfolioIds.add(id);
        }
        return new Valid(fields, packages, options, portfolioIds);
    }

    private static int need(Integer value, String what) {
        if (value == null) {
            throw bad(what + "을(를) 입력해 주세요");
        }
        return value;
    }

    // ── 구매하기 ────────────────────────────────────────

    /** 계약 제목은 200자까지라, 긴 서비스 제목은 줄여서 "제목 · 단 이름" 으로 */
    static String contractTitle(String title, String tierName) {
        String tail = " · " + tierName;
        int room = 200 - tail.length();
        return (title.length() <= room ? title : title.substring(0, room - 1) + "…") + tail;
    }

    /** 패키지 + 고른 옵션으로 금액·기간 계산. 기간은 최소 1일 */
    static ShopDtos.Price price(ShopDtos.Package pkg, List<ShopDtos.Option> chosen) {
        long sum = (long) pkg.price() + chosen.stream().mapToLong(ShopDtos.Option::price).sum();
        if (sum > ContractService.MAX_AMOUNT) {
            throw bad("패키지와 옵션을 더한 금액이 10억 원을 넘어요");
        }
        int amount = (int) sum;
        // 옵션 기간을 더해도 1일 ~ 10년 안으로 (날짜 계산이 넘치지 않게)
        long extra = chosen.stream().mapToLong(ShopDtos.Option::extraDays).sum();
        int days = (int) Math.max(1, Math.min(3650, pkg.days() + extra));
        return new ShopDtos.Price(amount, days);
    }

    @Transactional
    public ShopDtos.PurchaseResult purchase(Long serviceId, ShopDtos.PurchaseForm form, Long userId) {
        ShopRepository.ServiceRow s = repository.find(serviceId).orElseThrow(ShopService::serviceNotFound);
        if (!"PUBLISHED".equals(s.status())) {
            throw bad("지금은 판매하지 않는 서비스예요");
        }
        ProfileDtos.Profile seller = profileRepository.find(s.profileId()).orElseThrow(ShopService::serviceNotFound);
        if (profileService.canManage(seller, userId)) {
            throw bad("내 서비스는 구매할 수 없어요");
        }
        if (!seller.available()) {
            throw bad("이 전문가는 지금 의뢰를 받지 않아요");
        }
        if (form == null || form.packageId() == null) {
            throw bad("패키지를 골라 주세요");
        }
        ShopDtos.Package pkg = repository.packages(serviceId).stream()
                .filter(k -> k.id().equals(form.packageId())).findFirst()
                .orElseThrow(() -> bad("이 서비스의 패키지가 아니에요"));
        Map<Long, ShopDtos.Option> all = new LinkedHashMap<>();
        repository.options(serviceId).forEach(o -> all.put(o.id(), o));
        List<ShopDtos.Option> chosen = new ArrayList<>();
        for (Long id : form.optionIds() == null ? List.<Long>of() : form.optionIds()) {
            ShopDtos.Option o = all.get(id);
            if (o == null) {
                throw bad("이 서비스의 옵션이 아니에요");
            }
            if (!chosen.contains(o)) {
                chosen.add(o);
            }
        }
        ShopDtos.Price price = price(pkg, chosen);
        if (price.amount() <= 0) {
            throw bad("금액이 0원이에요. 전문가에게 문의해 주세요");
        }

        String tierName = pkg.name() != null ? pkg.name() : TIER_NAMES.get(pkg.tier());
        List<Map<String, Object>> options = chosen.stream()
                .map(o -> Map.<String, Object>of("optionId", o.id(), "title", o.title(), "price", o.price(),
                        "extraDays", o.extraDays()))
                .toList();
        // 패키지에 정해 둔 단계대로 (없으면 "작업 100%" 하나). 마감일은 작업 기간(옵션 포함)을 비율대로 나눠요
        List<ContractDtos.MilestoneDraft> milestones = MilestonePlan.spread(pkg.milestones(), today.get(), price.days());
        ContractDtos.ContractStarted started = contractService.start(new ContractDtos.ContractDraft(
                ContractDtos.Source.PACKAGE, userId, seller.id(), contractTitle(s.title(), tierName), price.amount(),
                pkg.revisions(), milestones, pkg.id(), null, null, null, options));
        return new ShopDtos.PurchaseResult(started.contractId(), started.orderId(), price.amount(), price.days());
    }

    /**
     * 패키지 단계 검사. 비우거나 "작업 100%" 하나면 빈 목록으로 저장해요 (= 한 단계).
     * 단계마다 하루는 있어야 해서 단계 수는 작업 기간(일)을 넘을 수 없어요. 일수는 저장하지 않아요 (주문 때 비율로 나눠요)
     */
    static List<MilestonePlan.Step> packageSteps(List<MilestonePlan.Step> raw, int days, String label) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<MilestonePlan.Step> steps;
        try {
            steps = MilestonePlan.check(raw);
        } catch (RuntimeException e) {
            throw bad(label + " 단계: " + e.getMessage());
        }
        if (steps.size() > 10) {
            throw bad(label + " 단계는 10개까지 나눌 수 있어요");
        }
        if (steps.size() > days) {
            throw bad(label + " 단계가 작업 기간(" + days + "일)보다 많아요. 단계를 줄이거나 기간을 늘려 주세요");
        }
        if (steps.size() == 1) {
            return List.of();
        }
        return steps.stream().map(st -> new MilestonePlan.Step(st.title(), st.ratioPct(), null)).toList();
    }

    private static RuntimeException serviceNotFound() {
        return notFound("서비스를 찾을 수 없어요");
    }
}

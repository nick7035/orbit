package com.orbit.market.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.common.MilestonePlan;
import com.orbit.market.contract.ContractDtos;
import com.orbit.market.contract.ContractService;
import com.orbit.market.profile.ProfileDtos;
import com.orbit.market.profile.ProfileRepository;
import com.orbit.market.profile.ProfileService;

/** 서비스 판매·구매 규칙 (DB 없이 돌아가요) */
class ShopServiceTest {

    static final long SELLER = 10L, BUYER = 20L, PROFILE = 1L, SERVICE = 100L;
    static final LocalDate TODAY = LocalDate.of(2026, 11, 27);

    ShopRepository repo;
    ProfileRepository profiles;
    ProfileService profileService;
    ContractService contracts;
    ShopService service;
    ProfileDtos.Profile seller;

    @BeforeEach
    void setUp() {
        repo = mock(ShopRepository.class);
        profiles = mock(ProfileRepository.class);
        profileService = mock(ProfileService.class);
        contracts = mock(ContractService.class);
        service = new ShopService(repo, profiles, profileService, contracts,
                mock(com.orbit.market.admin.MarketAdminActions.class), () -> TODAY);
        seller = profile(true);
        when(profiles.find(PROFILE)).thenReturn(Optional.of(seller));
        when(profileService.canManage(seller, SELLER)).thenReturn(true);
        when(profileService.canManage(seller, BUYER)).thenReturn(false);
        when(profiles.stats(PROFILE)).thenReturn(ProfileDtos.Stats.EMPTY);
    }

    static ProfileDtos.Profile profile(boolean available) {
        return new ProfileDtos.Profile(PROFILE, "TEAM", null, 5L, "오르빗팀", null, null, List.of(), List.of(),
                available, true, null, null);
    }

    void serviceIs(String status) {
        when(repo.find(SERVICE)).thenReturn(Optional.of(
                new ShopRepository.ServiceRow(SERVICE, PROFILE, "앱 개발", "DEV_APP", null, null, status)));
        when(repo.card(SERVICE)).thenReturn(Optional.of(new ShopDtos.ServiceCard(SERVICE, "앱 개발", "DEV_APP", null,
                status, 500000, PROFILE, "오르빗팀", "TEAM", 0, 0, null, 0, null, null, 0, null)));
    }

    static ShopDtos.PackageForm pkg(String tier, int price, int days) {
        return new ShopDtos.PackageForm(tier, null, price, days, 2, null, List.of("기획", "디자인"));
    }

    static ShopDtos.ServiceForm form(List<ShopDtos.PackageForm> packages, List<Long> portfolios) {
        return new ShopDtos.ServiceForm(PROFILE, "앱 개발", "DEV_APP", "설명", null, packages,
                List.of(new ShopDtos.OptionForm("관리자 웹", 200000, 5)), portfolios);
    }

    // ── 목록·상세 ───────────────────────────────────────

    @Test
    void 판매_중이_아닌_서비스는_남에게_없는_것처럼_보인다() {
        serviceIs("DRAFT");

        assertThatThrownBy(() -> service.detail(SERVICE, BUYER))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(service.detail(SERVICE, SELLER).mine()).isTrue();
    }

    @Test
    void 잠시_멈춘_서비스도_남에게는_안_보인다() {
        serviceIs("PAUSED");

        assertThatThrownBy(() -> service.detail(SERVICE, null)).isInstanceOf(BusinessException.class);
    }

    @Test
    void 목록은_판매_중인_것만_가져오고_필터_값을_검사한다() {
        service.services("DESIGN", "TEAM", true, "popular");
        verify(repo).publishedCards(new ShopDtos.ListFilter("DESIGN", "TEAM", true, "popular", null, null, null));

        service.services(null, null, false, "rating", "  로고 ", 10000, 50000);
        verify(repo).publishedCards(new ShopDtos.ListFilter(null, null, false, "rating", "로고", 10000, 50000));

        assertThatThrownBy(() -> service.services("FOOD", null, false, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.services(null, "COMPANY", false, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.services(null, null, false, "cheap")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.services(null, null, false, null, null, 50000, 10000))
                .isInstanceOf(BusinessException.class);
    }

    // ── 만들기·고치기 ───────────────────────────────────

    @Test
    void 패키지는_베이직이_꼭_있어야_하고_단이_겹치면_안_된다() {
        assertThatThrownBy(() -> ShopService.validate(form(List.of(pkg("STANDARD", 1000, 3)), List.of()), List.of()))
                .hasMessageContaining("베이직");
        assertThatThrownBy(() -> ShopService.validate(
                form(List.of(pkg("BASIC", 1000, 3), pkg("BASIC", 2000, 3)), List.of()), List.of()))
                .hasMessageContaining("두 개");
        assertThatThrownBy(() -> ShopService.validate(form(List.of(), List.of()), List.of()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ShopService.validate(form(List.of(pkg("BASIC", 1000, 0)), List.of()), List.of()))
                .hasMessageContaining("1일 ~ 3650일");
    }

    @Test
    void 썸네일은_올린_사진_주소와_예전_http_주소만_받는다() {
        String ok = "/api/market/images/0123456789abcdef0123456789abcdef";
        ShopDtos.ServiceForm base = form(List.of(pkg("BASIC", 1000, 3)), List.of());
        for (String url : List.of(ok, "https://example.com/a.png", " ")) {
            ShopDtos.ServiceForm f = new ShopDtos.ServiceForm(base.profileId(), base.title(), base.category(),
                    base.description(), url, base.packages(), base.options(), base.portfolioIds());
            ShopService.validate(f, List.of());
        }
        ShopDtos.ServiceForm bad = new ShopDtos.ServiceForm(base.profileId(), base.title(), base.category(),
                base.description(), "/etc/passwd", base.packages(), base.options(), base.portfolioIds());
        assertThatThrownBy(() -> ShopService.validate(bad, List.of())).isInstanceOf(BusinessException.class);
    }

    @Test
    void 패키지는_베이직_스탠다드_프리미엄_순으로_정리된다() {
        ShopService.Valid v = ShopService.validate(form(List.of(pkg("PREMIUM", 9000, 9), pkg("BASIC", 1000, 3)),
                List.of()), List.of());

        assertThat(v.packages()).extracting(ShopDtos.Package::tier).containsExactly("BASIC", "PREMIUM");
        assertThat(v.options()).hasSize(1);
    }

    @Test
    void 다른_프로필의_포트폴리오는_서비스에_붙일_수_없다() {
        assertThatThrownBy(() -> ShopService.validate(form(List.of(pkg("BASIC", 1000, 3)), List.of(7L)), List.of(8L)))
                .hasMessageContaining("포트폴리오");
        assertThat(ShopService.validate(form(List.of(pkg("BASIC", 1000, 3)), List.of(8L, 8L)), List.of(8L))
                .portfolioIds()).containsExactly(8L);
    }

    @Test
    void 다른_사람_서비스는_고칠_수_없다_403() {
        serviceIs("PUBLISHED");
        doThrow(new BusinessException(ErrorCode.MANAGER_ONLY)).when(profileService).requireOwner(PROFILE, BUYER);

        assertThatThrownBy(() -> service.update(SERVICE, form(List.of(pkg("BASIC", 1000, 3)), List.of()), BUYER))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode().status().value()).isEqualTo(403);
        verify(repo, never()).update(anyLong(), any());
    }

    @Test
    void 상태는_작성중에서_판매중_판매중과_멈춤_사이로만_바뀐다() {
        assertThat(ShopService.canMove("DRAFT", "PUBLISHED")).isTrue();
        assertThat(ShopService.canMove("PUBLISHED", "PAUSED")).isTrue();
        assertThat(ShopService.canMove("PAUSED", "PUBLISHED")).isTrue();
        assertThat(ShopService.canMove("DRAFT", "PAUSED")).isFalse();
        assertThat(ShopService.canMove("PUBLISHED", "DRAFT")).isFalse();
        assertThat(ShopService.canMove("PUBLISHED", "PUBLISHED")).isFalse();
    }

    // ── 구매하기 ────────────────────────────────────────

    @Test
    void 금액은_패키지_가격과_옵션_합이고_기간은_옵션_추가일을_더한다() {
        ShopDtos.Package p = new ShopDtos.Package(1L, "BASIC", null, 500000, 10, 2, null, List.of());
        ShopDtos.Price price = ShopService.price(p, List.of(
                new ShopDtos.Option(1L, "관리자 웹", 200000, 5), new ShopDtos.Option(2L, "빠른 작업", 50000, -20)));

        assertThat(price.amount()).isEqualTo(750000);
        assertThat(price.days()).isEqualTo(1); // 10 + 5 - 20 이 1일보다 짧아지면 1일
    }

    @Test
    void 패키지에_단계를_정해_두면_주문할_때_그_단계대로_기간을_비율로_나눈다() {
        serviceIs("PUBLISHED");
        List<MilestonePlan.Step> steps = List.of(new MilestonePlan.Step("시안", 40, null), new MilestonePlan.Step("최종", 60, null));
        when(repo.packages(SERVICE)).thenReturn(List.of(
                new ShopDtos.Package(11L, "STANDARD", null, 500000, 10, 3, null, List.of(), steps)));
        when(repo.options(SERVICE)).thenReturn(List.of(new ShopDtos.Option(21L, "관리자 웹", 200000, 5)));
        when(contracts.start(any())).thenReturn(new ContractDtos.ContractStarted(77L, "ORD-1"));

        service.purchase(SERVICE, new ShopDtos.PurchaseForm(11L, List.of(21L)), BUYER);

        ArgumentCaptor<ContractDtos.ContractDraft> draft = ArgumentCaptor.forClass(ContractDtos.ContractDraft.class);
        verify(contracts).start(draft.capture());
        // 작업 기간 10 + 옵션 5 = 15일 → 시안 40% = 6일째, 최종 = 15일째
        assertThat(draft.getValue().milestones()).extracting(ContractDtos.MilestoneDraft::title, ContractDtos.MilestoneDraft::ratioPct,
                ContractDtos.MilestoneDraft::dueDate).containsExactly(
                tuple("시안", 40, TODAY.plusDays(6)), tuple("최종", 60, TODAY.plusDays(15)));
    }

    @Test
    void 패키지_단계는_비율_합이_100이고_작업_기간보다_많을_수_없고_하나면_비워서_저장한다() {
        List<MilestonePlan.Step> bad = List.of(new MilestonePlan.Step("시안", 40, null), new MilestonePlan.Step("최종", 50, null));
        assertThatThrownBy(() -> ShopService.packageSteps(bad, 10, "베이직")).hasMessageContaining("베이직 단계").hasMessageContaining("100");

        List<MilestonePlan.Step> three = List.of(new MilestonePlan.Step("a", 30, null), new MilestonePlan.Step("b", 30, null),
                new MilestonePlan.Step("c", 40, null));
        assertThatThrownBy(() -> ShopService.packageSteps(three, 2, "베이직")).hasMessageContaining("작업 기간(2일)");

        assertThat(ShopService.packageSteps(List.of(new MilestonePlan.Step("작업", 100, 3)), 5, "베이직")).isEmpty();
        assertThat(ShopService.packageSteps(null, 5, "베이직")).isEmpty();
        assertThat(ShopService.packageSteps(List.of(new MilestonePlan.Step(" 시안 ", 50, 3), new MilestonePlan.Step("최종", 50, null)), 5, "베이직"))
                .containsExactly(new MilestonePlan.Step("시안", 50, null), new MilestonePlan.Step("최종", 50, null));
    }

    @Test
    void 구매하면_계약을_PACKAGE_로_만들고_단계는_작업_100퍼센트_하나다() {
        serviceIs("PUBLISHED");
        when(repo.packages(SERVICE)).thenReturn(List.of(new ShopDtos.Package(11L, "STANDARD", null, 500000, 10, 3, null, List.of())));
        when(repo.options(SERVICE)).thenReturn(List.of(new ShopDtos.Option(21L, "관리자 웹", 200000, 5)));
        when(contracts.start(any())).thenReturn(new ContractDtos.ContractStarted(77L, "ORD-1"));

        ShopDtos.PurchaseResult r = service.purchase(SERVICE, new ShopDtos.PurchaseForm(11L, List.of(21L)), BUYER);

        ArgumentCaptor<ContractDtos.ContractDraft> draft = ArgumentCaptor.forClass(ContractDtos.ContractDraft.class);
        verify(contracts).start(draft.capture());
        ContractDtos.ContractDraft d = draft.getValue();
        assertThat(d.source()).isEqualTo(ContractDtos.Source.PACKAGE);
        assertThat(d.clientId()).isEqualTo(BUYER);
        assertThat(d.profileId()).isEqualTo(PROFILE);
        assertThat(d.packageId()).isEqualTo(11L);
        assertThat(d.totalAmount()).isEqualTo(700000);
        assertThat(d.revisions()).isEqualTo(3);
        assertThat(d.title()).isEqualTo("앱 개발 · 스탠다드");
        assertThat(d.milestones()).singleElement().satisfies(m -> {
            assertThat(m.ratioPct()).isEqualTo(100);
            assertThat(m.dueDate()).isEqualTo(TODAY.plusDays(15));
        });
        assertThat(d.options()).singleElement().satisfies(o -> assertThat(o).containsEntry("optionId", 21L));
        assertThat(r.contractId()).isEqualTo(77L);
        assertThat(r.amount()).isEqualTo(700000);
    }

    @Test
    void 판매_중이_아니거나_내_서비스거나_의뢰를_안_받으면_구매할_수_없다() {
        serviceIs("PAUSED");
        assertThatThrownBy(() -> service.purchase(SERVICE, new ShopDtos.PurchaseForm(11L, List.of()), BUYER))
                .hasMessageContaining("판매하지 않는");

        serviceIs("PUBLISHED");
        assertThatThrownBy(() -> service.purchase(SERVICE, new ShopDtos.PurchaseForm(11L, List.of()), SELLER))
                .hasMessageContaining("내 서비스");

        ProfileDtos.Profile busy = profile(false);
        when(profiles.find(PROFILE)).thenReturn(Optional.of(busy));
        assertThatThrownBy(() -> service.purchase(SERVICE, new ShopDtos.PurchaseForm(11L, List.of()), BUYER))
                .hasMessageContaining("의뢰를 받지");
        verify(contracts, never()).start(any());
    }

    @Test
    void 다른_서비스의_패키지나_옵션으로는_구매할_수_없다() {
        serviceIs("PUBLISHED");
        when(repo.packages(SERVICE)).thenReturn(List.of(new ShopDtos.Package(11L, "BASIC", null, 1000, 3, 0, null, List.of())));
        when(repo.options(SERVICE)).thenReturn(List.of());

        assertThatThrownBy(() -> service.purchase(SERVICE, new ShopDtos.PurchaseForm(99L, List.of()), BUYER))
                .hasMessageContaining("패키지");
        assertThatThrownBy(() -> service.purchase(SERVICE, new ShopDtos.PurchaseForm(11L, List.of(5L)), BUYER))
                .hasMessageContaining("옵션");
        verify(repo, never()).setStatus(anyLong(), anyString());
    }
}

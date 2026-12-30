package com.orbit.market.service;

import java.util.List;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "마켓 서비스", description = "서비스 판매 · 마켓 목록 · 구매하기 (A)")
@RestController
@RequestMapping("/api/market")
public class ShopController {

    private final ShopService shopService;

    private final ShowcaseService showcase;

    public ShopController(ShopService shopService, ShowcaseService showcase) {
        this.shopService = shopService;
        this.showcase = showcase;
    }

    @Operation(summary = "판매 중인 서비스 목록")
    @GetMapping("/services")
    public ApiResponse<List<ShopDtos.ServiceCard>> services(
            @Parameter(description = "분야 (DEV_APP, DEV_WEB, DESIGN, DOC, VIDEO, MARKETING)") @RequestParam(required = false) String category,
            @Parameter(description = "USER(개인) / TEAM(팀)") @RequestParam(required = false) String owner,
            @Parameter(description = "인증 이력 있는 곳만") @RequestParam(defaultValue = "false") boolean verified,
            @Parameter(description = "latest(최신) / popular(인기) / rating(평점) / reviews(후기 많은 순)") @RequestParam(defaultValue = "latest") String sort,
            @Parameter(description = "검색어 (제목·설명·판매자 이름)") @RequestParam(required = false) String q,
            @Parameter(description = "\"○○원부터\" 가 이 금액 이상") @RequestParam(required = false) Integer minPrice,
            @Parameter(description = "\"○○원부터\" 가 이 금액 이하") @RequestParam(required = false) Integer maxPrice,
            @Parameter(description = "페이지 (0부터)") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "한 페이지 개수 (최대 60)") @RequestParam(defaultValue = "60") int size) {
        return ApiResponse.ok(shopService.services(category, owner, verified, sort, q, minPrice, maxPrice, page, size));
    }

    @Operation(summary = "판매 중인 서비스 수 (페이지 번호용)")
    @GetMapping("/services/count")
    public ApiResponse<Long> countServices(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String owner,
            @RequestParam(defaultValue = "false") boolean verified,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer minPrice,
            @RequestParam(required = false) Integer maxPrice) {
        return ApiResponse.ok(shopService.countServices(category, owner, verified, q, minPrice, maxPrice));
    }

    @Operation(summary = "맡길 사람 찾기 (공개 프로필 목록)")
    @GetMapping("/profiles")
    public ApiResponse<List<ShopDtos.ProfileCard>> profiles(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String owner,
            @RequestParam(defaultValue = "false") boolean verified,
            @RequestParam(defaultValue = "latest") String sort,
            @Parameter(description = "검색어 (이름·소개·기술)") @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer minPrice,
            @RequestParam(required = false) Integer maxPrice,
            @Parameter(description = "페이지 (0부터)") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "한 페이지 개수 (최대 60)") @RequestParam(defaultValue = "60") int size) {
        // 카드 오른쪽의 대표 작업(Orbit 프로젝트 + 직접 등록 작업물)을 채워서 보내요
        return ApiResponse.ok(showcase.fill(
                shopService.profiles(category, owner, verified, sort, q, minPrice, maxPrice, page, size)));
    }

    @Operation(summary = "공개 프로필 수 (페이지 번호용)")
    @GetMapping("/profiles/count")
    public ApiResponse<Long> countProfiles(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String owner,
            @RequestParam(defaultValue = "false") boolean verified,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer minPrice,
            @RequestParam(required = false) Integer maxPrice) {
        return ApiResponse.ok(shopService.countProfiles(category, owner, verified, q, minPrice, maxPrice));
    }

    @Operation(summary = "내 서비스", description = "개인 프로필과 내가 관리하는 팀 프로필의 서비스 (작성 중·멈춤 포함)")
    @GetMapping("/services/mine")
    public ApiResponse<List<ShopDtos.ServiceCard>> mine(@LoginUser Long userId) {
        return ApiResponse.ok(shopService.mine(userId));
    }

    @Operation(summary = "서비스 상세", description = "판매 중이 아닌 서비스는 주인만 볼 수 있어요")
    @GetMapping("/services/{serviceId}")
    public ApiResponse<ShopDtos.ServiceDetail> detail(@PathVariable Long serviceId,
                                                      @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(shopService.detail(serviceId, userId));
    }

    @Operation(summary = "서비스 만들기", description = "작성 중(DRAFT)으로 만들어져요. 판매하려면 상태를 PUBLISHED 로 바꿔요")
    @PostMapping("/services")
    public ApiResponse<ShopDtos.ServiceDetail> create(@RequestBody ShopDtos.ServiceForm form, @LoginUser Long userId) {
        return ApiResponse.ok(shopService.create(form, userId));
    }

    @Operation(summary = "서비스 고치기", description = "패키지·옵션·포트폴리오를 보낸 내용으로 바꿔요")
    @PutMapping("/services/{serviceId}")
    public ApiResponse<ShopDtos.ServiceDetail> update(@PathVariable Long serviceId, @RequestBody ShopDtos.ServiceForm form,
                                                      @LoginUser Long userId) {
        return ApiResponse.ok(shopService.update(serviceId, form, userId));
    }

    @Operation(summary = "판매 상태 바꾸기", description = "DRAFT → PUBLISHED, PUBLISHED ↔ PAUSED")
    @PatchMapping("/services/{serviceId}/status")
    public ApiResponse<ShopDtos.ServiceDetail> status(@PathVariable Long serviceId, @RequestBody ShopDtos.StatusForm form,
                                                      @LoginUser Long userId) {
        return ApiResponse.ok(shopService.changeStatus(serviceId, form, userId));
    }

    @Operation(summary = "내 서비스 지우기", description = "되돌릴 수 없어요. 이미 시작한 외주는 그대로 이어져요")
    @DeleteMapping("/services/{serviceId}")
    public ApiResponse<Void> delete(@PathVariable Long serviceId, @LoginUser Long userId) {
        shopService.delete(serviceId, userId);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "구매하기", description = "패키지 + 옵션으로 금액을 계산해 계약(계약금 대기)을 만들어요. orderId 로 계약금 보내기 화면(/market/pay/{orderId})을 열어요")
    @PostMapping("/services/{serviceId}/purchase")
    public ApiResponse<ShopDtos.PurchaseResult> purchase(@PathVariable Long serviceId,
                                                         @RequestBody ShopDtos.PurchaseForm form,
                                                         @LoginUser Long userId) {
        return ApiResponse.ok(shopService.purchase(serviceId, form, userId));
    }
}

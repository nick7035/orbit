package com.orbit.market.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.market.profile.WorkDtos;
import com.orbit.market.profile.WorkRepository;
import com.orbit.market.profile.WorkService;

/**
 * 맡길 사람 찾기 카드의 대표 작업 (프로필당 최대 3개).
 * Orbit 팀 프로젝트(공개 포트폴리오, "✓ 인증")를 먼저, 그다음 직접 등록 작업물(표지 이미지 있으면 같이)을 채워요.
 * 프로필마다 따로 묻지 않고 한 번에 불러요.
 */
@Service
public class ShowcaseService {

    static final int PER_PROFILE = 3;

    private final ShopRepository shop;
    private final WorkRepository works;
    private final WorkService workService;

    public ShowcaseService(ShopRepository shop, WorkRepository works, WorkService workService) {
        this.shop = shop;
        this.works = works;
        this.workService = workService;
    }

    @Transactional(readOnly = true)
    public List<ShopDtos.ProfileCard> fill(List<ShopDtos.ProfileCard> cards) {
        if (cards.isEmpty()) {
            return cards;
        }
        List<Long> ids = cards.stream().map(ShopDtos.ProfileCard::id).toList();
        Map<Long, List<ShopDtos.Showcase>> byProfile = new LinkedHashMap<>();

        Map<Long, Long> portfolioOwner = new HashMap<>();
        for (ShopDtos.Showcase s : shop.publicPortfolios(ids, portfolioOwner)) {
            add(byProfile, portfolioOwner.get(s.id()), s);
        }
        for (WorkDtos.Work w : workService.views(works.publicOfProfiles(ids))) {
            add(byProfile, w.profileId(), new ShopDtos.Showcase("WORK", w.id(), w.title(), w.coverUrl()));
        }
        return cards.stream().map(c -> c.withShowcase(byProfile.getOrDefault(c.id(), List.of()))).toList();
    }

    private static void add(Map<Long, List<ShopDtos.Showcase>> map, Long profileId, ShopDtos.Showcase s) {
        List<ShopDtos.Showcase> list = map.computeIfAbsent(profileId, k -> new ArrayList<>());
        if (list.size() < PER_PROFILE) {
            list.add(s);
        }
    }
}

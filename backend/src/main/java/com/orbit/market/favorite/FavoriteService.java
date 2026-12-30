package com.orbit.market.favorite;

import java.util.Comparator;
import java.util.List;
import java.util.function.ToLongFunction;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.favorite.FavoriteRepository.Kind;
import com.orbit.market.request.RequestDtos.RequestSummary;
import com.orbit.market.request.RequestRepository;
import com.orbit.market.request.RequestService;
import com.orbit.market.service.ShopDtos;
import com.orbit.market.service.ShopRepository;
import com.orbit.market.service.ShowcaseService;

/**
 * 찜: 전문가 프로필 · 서비스 · 의뢰를 모아 둬요. 찜한 것은 나만 봐요 (상대에게 알리지 않아요).
 * 지금 볼 수 없는 것(비공개 프로필 · 판매를 멈춘 서비스 · 마감한 의뢰)은 목록에서 숨기고, 다시 열리면 다시 보여요.
 */
@Service
public class FavoriteService {

    /** 찜한 번호 (하트를 칠할 때 써요) */
    public record Ids(List<Long> profiles, List<Long> services, List<Long> requests) {
    }

    /** 찜 목록 화면 */
    public record Favorites(List<ShopDtos.ProfileCard> profiles, List<ShopDtos.ServiceCard> services,
                            List<RequestSummary> requests) {
    }

    private final FavoriteRepository favorites;
    private final ShopRepository shop;
    private final ShowcaseService showcase;
    private final RequestService requestService;
    private final RequestRepository requests;

    public FavoriteService(FavoriteRepository favorites, ShopRepository shop, ShowcaseService showcase,
                           RequestService requestService, RequestRepository requests) {
        this.favorites = favorites;
        this.shop = shop;
        this.showcase = showcase;
        this.requestService = requestService;
        this.requests = requests;
    }

    @Transactional(readOnly = true)
    public Ids ids(long userId) {
        return new Ids(favorites.ids(userId, Kind.PROFILE), favorites.ids(userId, Kind.SERVICE),
                favorites.ids(userId, Kind.REQUEST));
    }

    @Transactional(readOnly = true)
    public Favorites list(long userId) {
        Ids ids = ids(userId);
        return new Favorites(
                sorted(showcase.fill(shop.publicProfilesByIds(ids.profiles())), ids.profiles(), ShopDtos.ProfileCard::id),
                sorted(shop.publishedCardsByIds(ids.services()), ids.services(), ShopDtos.ServiceCard::id),
                sorted(requests.visibleByIds(userId, ids.requests()), ids.requests(), RequestSummary::id));
    }

    /** 찜하기. 볼 수 없는 것은 있는지도 알려 주지 않아요 (404) */
    @Transactional
    public void add(long userId, Kind kind, long id) {
        switch (kind) {
            case PROFILE -> {
                if (shop.publicProfilesByIds(List.of(id)).isEmpty()) {
                    throw new BusinessException(ErrorCode.MARKET_PROFILE_NOT_FOUND);
                }
            }
            case SERVICE -> {
                if (shop.publishedCardsByIds(List.of(id)).isEmpty()) {
                    throw new BusinessException(ErrorCode.NOT_FOUND, "서비스를 찾을 수 없어요");
                }
            }
            case REQUEST -> requestService.detail(id, userId);
        }
        favorites.add(userId, kind, id);
    }

    @Transactional
    public void remove(long userId, Kind kind, long id) {
        favorites.remove(userId, kind, id);
    }

    /** 찜한 순서(ids)대로 */
    private static <T> List<T> sorted(List<T> rows, List<Long> ids, ToLongFunction<T> idOf) {
        return rows.stream().sorted(Comparator.comparingInt(r -> ids.indexOf(idOf.applyAsLong(r)))).toList();
    }
}

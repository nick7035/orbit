package com.orbit.market.favorite;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.favorite.FavoriteRepository.Kind;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "마켓 찜", description = "전문가 · 서비스 · 의뢰 찜하기")
@RestController
@RequestMapping("/api/market/favorites")
public class FavoriteController {

    private final FavoriteService service;

    public FavoriteController(FavoriteService service) {
        this.service = service;
    }

    @Operation(summary = "찜 목록", description = "나중에 찜한 것 먼저. 지금 볼 수 없는 것은 빼요")
    @GetMapping
    public ApiResponse<FavoriteService.Favorites> list(@LoginUser Long userId) {
        return ApiResponse.ok(service.list(userId));
    }

    @Operation(summary = "찜한 번호", description = "목록·상세의 하트를 칠할 때 써요")
    @GetMapping("/ids")
    public ApiResponse<FavoriteService.Ids> ids(@LoginUser Long userId) {
        return ApiResponse.ok(service.ids(userId));
    }

    @Operation(summary = "전문가 찜하기")
    @PutMapping("/profiles/{id}")
    public ApiResponse<Void> addProfile(@PathVariable long id, @LoginUser Long userId) {
        return add(userId, Kind.PROFILE, id);
    }

    @Operation(summary = "전문가 찜 풀기")
    @DeleteMapping("/profiles/{id}")
    public ApiResponse<Void> removeProfile(@PathVariable long id, @LoginUser Long userId) {
        return remove(userId, Kind.PROFILE, id);
    }

    @Operation(summary = "서비스 찜하기")
    @PutMapping("/services/{id}")
    public ApiResponse<Void> addService(@PathVariable long id, @LoginUser Long userId) {
        return add(userId, Kind.SERVICE, id);
    }

    @Operation(summary = "서비스 찜 풀기")
    @DeleteMapping("/services/{id}")
    public ApiResponse<Void> removeService(@PathVariable long id, @LoginUser Long userId) {
        return remove(userId, Kind.SERVICE, id);
    }

    @Operation(summary = "의뢰 찜하기")
    @PutMapping("/requests/{id}")
    public ApiResponse<Void> addRequest(@PathVariable long id, @LoginUser Long userId) {
        return add(userId, Kind.REQUEST, id);
    }

    @Operation(summary = "의뢰 찜 풀기")
    @DeleteMapping("/requests/{id}")
    public ApiResponse<Void> removeRequest(@PathVariable long id, @LoginUser Long userId) {
        return remove(userId, Kind.REQUEST, id);
    }

    private ApiResponse<Void> add(long userId, Kind kind, long id) {
        service.add(userId, kind, id);
        return ApiResponse.ok(null);
    }

    private ApiResponse<Void> remove(long userId, Kind kind, long id) {
        service.remove(userId, kind, id);
        return ApiResponse.ok(null);
    }
}

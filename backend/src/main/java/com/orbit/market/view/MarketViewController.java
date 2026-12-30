package com.orbit.market.view;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

/** 조회수 API. 상세 화면을 열 때 한 번 불러요 */
@Tag(name = "마켓 조회수", description = "서비스 · 의뢰 조회 기록")
@RestController
@RequestMapping("/api/market")
public class MarketViewController {

    private final MarketViewService service;

    public MarketViewController(MarketViewService service) {
        this.service = service;
    }

    @Operation(summary = "서비스 조회 기록", description = "같은 사람은 하루 한 번, 내 서비스는 세지 않아요. 지금 조회수를 돌려줘요")
    @PostMapping("/services/{serviceId}/view")
    public ApiResponse<Long> service(@PathVariable long serviceId, @LoginUser(required = false) Long userId,
                                     HttpServletRequest http) {
        return ApiResponse.ok(service.viewService(serviceId, userId, http.getRemoteAddr()));
    }

    @Operation(summary = "의뢰 조회 기록", description = "같은 사람은 하루 한 번, 내 의뢰는 세지 않아요. 지금 조회수를 돌려줘요")
    @PostMapping("/requests/{requestId}/view")
    public ApiResponse<Long> request(@PathVariable long requestId, @LoginUser Long userId) {
        return ApiResponse.ok(service.viewRequest(requestId, userId));
    }
}

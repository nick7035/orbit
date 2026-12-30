package com.orbit.market.search;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

@Tag(name = "마켓 검색어", description = "많이 찾는 검색어")
@RestController
@RequestMapping("/api/market/search-terms")
public class MarketSearchController {

    public record SearchForm(String q) {
    }

    private final MarketSearchService service;

    public MarketSearchController(MarketSearchService service) {
        this.service = service;
    }

    @Operation(summary = "많이 찾는 검색어", description = "최근 7일, 1등부터 최대 5개. move 는 어제 순위와 견준 변동 (UP · DOWN · SAME)")
    @GetMapping("/popular")
    public ApiResponse<List<MarketSearchService.PopularTerm>> popular() {
        return ApiResponse.ok(service.popular());
    }

    @Operation(summary = "검색 한 번 세기", description = "검색창에서 찾을 때 불러요. 같은 사람의 같은 말은 하루 한 번만 세고, 누가 찾았는지는 남기지 않아요")
    @PostMapping
    public ApiResponse<Void> record(@RequestBody SearchForm form, @LoginUser(required = false) Long userId,
                                    HttpServletRequest http) {
        service.record(form.q(), userId, http.getRemoteAddr());
        return ApiResponse.ok();
    }
}

package com.orbit.market.admin;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.admin.MarketAdminNotices.NoticeView;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 관리자가 내 게시물을 멈추거나 지웠다는 안내 창 (받은 사람이 봐요) */
@Tag(name = "마켓 관리자 안내", description = "내 서비스·의뢰·리뷰를 관리자가 멈추거나 숨기거나 지웠을 때")
@RestController
@RequestMapping("/api/market/notices")
public class MarketNoticeController {

    private final MarketAdminNotices notices;

    public MarketNoticeController(MarketAdminNotices notices) {
        this.notices = notices;
    }

    @Operation(summary = "아직 안 본 안내")
    @GetMapping
    public ApiResponse<List<NoticeView>> unseen(@LoginUser Long userId) {
        return ApiResponse.ok(notices.unseen(userId));
    }

    @Operation(summary = "안내 하나 다시 보기")
    @GetMapping("/{id}")
    public ApiResponse<NoticeView> one(@PathVariable long id, @LoginUser Long userId) {
        return ApiResponse.ok(notices.mine(userId, id));
    }

    @Operation(summary = "안내를 봤어요")
    @PostMapping("/{id}/seen")
    public ApiResponse<Void> seen(@PathVariable long id, @LoginUser Long userId) {
        notices.seen(userId, id);
        return ApiResponse.ok();
    }
}

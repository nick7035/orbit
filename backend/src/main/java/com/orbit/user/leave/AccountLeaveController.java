package com.orbit.user.leave;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "회원 탈퇴", description = "내 정보에서 탈퇴하기")
@RestController
@RequestMapping("/api/users/me/leave")
public class AccountLeaveController {

    private final AccountLeaveService service;

    public AccountLeaveController(AccountLeaveService service) {
        this.service = service;
    }

    @Operation(summary = "탈퇴할 수 있는지 확인", description = "blockers 가 비어 있어야 탈퇴할 수 있어요")
    @GetMapping
    public ApiResponse<AccountLeaveDtos.Check> check(@LoginUser Long userId) {
        return ApiResponse.ok(service.check(userId));
    }

    @Operation(summary = "탈퇴 전 수익금 전액 출금",
            description = "막는 것이 수익금뿐이고 출금 계좌가 있을 때만. 최소 출금액보다 적어도 돼요. 다시 확인한 결과를 돌려줘요")
    @PostMapping("/withdraw")
    public ApiResponse<AccountLeaveDtos.Check> withdrawAll(@LoginUser Long userId) {
        return ApiResponse.ok(service.withdrawAll(userId));
    }

    @Operation(summary = "회원 탈퇴", description = "되돌릴 수 없어요. 막는 것이 있으면 409 ACCOUNT_LEAVE_BLOCKED, "
            + "비밀번호가 틀리면 400 WRONG_PASSWORD, 10분에 5번까지(429)")
    @PostMapping
    public ApiResponse<Void> leave(@Valid @RequestBody AccountLeaveDtos.Request request, @LoginUser Long userId) {
        service.leave(userId, request);
        return ApiResponse.ok();
    }
}

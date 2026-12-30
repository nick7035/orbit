package com.orbit.market.contract;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.contract.WithdrawalService.AccountForm;
import com.orbit.market.contract.WithdrawalService.EarningsView;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "수익 출금", description = "안전결제로 받은 수익을 출금 계좌로 신청해요 (지금은 모의 지급)")
@RestController
@RequestMapping("/api/market/earnings")
public class WithdrawalController {

    public record WithdrawForm(Integer amount) {
    }

    private final WithdrawalService service;

    public WithdrawalController(WithdrawalService service) {
        this.service = service;
    }

    @Operation(summary = "내 수익·출금 내역", description = "받은 돈, 출금한 돈, 출금 가능액, 출금 계좌, 출금 내역, 달별 수익(monthly)")
    @GetMapping
    public ApiResponse<EarningsView> earnings(@LoginUser Long userId) {
        return ApiResponse.ok(service.earnings(userId));
    }

    @Operation(summary = "출금 계좌 등록·변경")
    @PutMapping("/account")
    public ApiResponse<EarningsView> saveAccount(@RequestBody AccountForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.saveAccount(userId, form));
    }

    @Operation(summary = "출금 신청", description = "amount 를 비우면 출금 가능액 전부. 최소 금액부터 가능")
    @PostMapping("/withdraw")
    public ApiResponse<EarningsView> withdraw(@RequestBody(required = false) WithdrawForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.withdraw(userId, form == null ? null : form.amount()));
    }
}

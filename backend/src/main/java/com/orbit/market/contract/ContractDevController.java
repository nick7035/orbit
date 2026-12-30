package com.orbit.market.contract;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 개발용: 10분을 기다리지 않고 외주 자동 승인·계약금 자동 취소를 바로 돌려요 (시연·확인용).
 * orbit.auth.dev-header=true (.env 의 DEV_AUTH=true) 일 때만 켜져요.
 */
@Tag(name = "개발용")
@RestController
@RequestMapping("/api/dev/market")
@ConditionalOnProperty(name = "orbit.auth.dev-header", havingValue = "true")
public class ContractDevController {

    private final AutoApproveScheduler scheduler;

    public ContractDevController(AutoApproveScheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Operation(summary = "외주 자동 승인 지금 돌리기", description = "자동 승인 기한이 지난 납품을 승인해요")
    @PostMapping("/auto-approve")
    public Map<String, Object> autoApprove() {
        return Map.of("approved", scheduler.approveDue());
    }

    @Operation(summary = "답 없는 취소 요청 자동 처리 지금 돌리기", description = "24시간 지난 취소 요청을 수락한 것으로 처리해요")
    @PostMapping("/auto-cancel")
    public Map<String, Object> autoCancel() {
        return Map.of("cancelled", scheduler.autoCancelDue());
    }

    @Operation(summary = "계약금 자동 취소·돈 알림 지금 돌리기", description = "기한 지난 계약금 대기를 취소하고 알림을 보내요")
    @PostMapping("/waiting-money")
    public Map<String, Object> waitingMoney() {
        int[] r = scheduler.checkWaitingMoney();
        return Map.of("expired", r[0], "reminded", r[1]);
    }
}

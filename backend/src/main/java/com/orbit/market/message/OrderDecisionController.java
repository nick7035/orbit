package com.orbit.market.message;

import java.util.Map;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.message.OrderDecisionService.Decision;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 서비스 주문 수락·거절 (작업자만, V62). 둘 다 {threadId, contract} 를 돌려줘요 — 화면은 그 대화방으로 넘어가요 */
@Tag(name = "외주 진행")
@RestController
@RequestMapping("/api/market/contracts/{contractId}/order")
public class OrderDecisionController {

    private final OrderDecisionService service;

    public OrderDecisionController(OrderDecisionService service) {
        this.service = service;
    }

    @Operation(summary = "서비스 주문 수락 (작업자)", description = "결제된 서비스 주문을 수락하면 작업이 시작되고 팀 공간이 생겨요. 대화방에 수락 메시지를 남겨요")
    @PostMapping("/accept")
    public ApiResponse<Decision> accept(@PathVariable long contractId, @LoginUser Long userId) {
        return ApiResponse.ok(service.accept(contractId, userId));
    }

    @Operation(summary = "서비스 주문 거절 (작업자)", description = "body {reason}. 전액 환불하고 외주를 취소해요. 사유는 대화방 메시지로 의뢰인에게 가요")
    @PostMapping("/decline")
    public ApiResponse<Decision> decline(@PathVariable long contractId, @RequestBody(required = false) Map<String, String> body,
                                         @LoginUser Long userId) {
        return ApiResponse.ok(service.decline(contractId, userId, body == null ? null : body.get("reason")));
    }
}

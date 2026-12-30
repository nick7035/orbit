package com.orbit.market.message;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.market.contract.ContractDtos.ContractView;
import com.orbit.market.contract.ContractService;

/**
 * 서비스 주문 수락·거절 (작업자, V62). 외주 상태는 {@link ContractService} 가 바꾸고,
 * 그 결과를 외주 대화방에 메시지로 남겨 의뢰인과 바로 이야기할 수 있게 해요.
 * (ContractService 는 MessageService 를 모르게 두려고 여기서 묶어요)
 */
@Service
public class OrderDecisionService {

    private final ContractService contracts;
    private final MessageService messages;

    public OrderDecisionService(ContractService contracts, MessageService messages) {
        this.contracts = contracts;
        this.messages = messages;
    }

    /** 수락 결과: 화면은 threadId 대화방으로 넘어가요 */
    public record Decision(Long threadId, ContractView contract) {
    }

    /** 수락: 작업 시작 + 대화방에 인사 메시지 */
    @Transactional
    public Decision accept(long contractId, long userId) {
        ContractView c = contracts.acceptOrder(contractId, userId);
        Long threadId = contracts.threadOf(contractId);
        if (threadId != null) {
            messages.send(threadId, userId, "외주를 수락했어요. 작업을 시작할게요. 필요한 자료나 요청 사항을 여기서 알려 주세요.");
        }
        return new Decision(threadId, c);
    }

    /** 거절: 전액 환불·취소 + 거절 사유를 대화방 메시지로 의뢰인에게 */
    @Transactional
    public Decision decline(long contractId, long userId, String reason) {
        Long threadId = contracts.threadOf(contractId); // 거절하면 문의하던 방은 외주에서 떨어지니 먼저 찾아 둬요
        ContractView c = contracts.declineOrder(contractId, userId, reason);
        if (threadId != null) {
            messages.send(threadId, userId, "외주를 거절했어요. 결제한 금액은 전액 환불돼요.\n\n거절 사유: " + reason.strip());
        }
        return new Decision(threadId, c);
    }
}

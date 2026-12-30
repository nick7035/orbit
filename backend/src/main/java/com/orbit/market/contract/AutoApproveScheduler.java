package com.orbit.market.contract;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.orbit.common.ClusterLock;
import com.orbit.market.request.RequestService;

/**
 * 외주 정기 검사 (기본 10분마다, orbit.market.auto-approve-interval).
 * <ul>
 *   <li>자동 승인: 납품 후 auto_approve_days(기본 7일) 동안 의뢰인이 응답하지 않은 단계를 승인해요</li>
 *   <li>계약금 자동 취소: 계약금을 72시간 동안 보내지 않으면(READY) 취소 (orbit.market.deposit-expire-hours)</li>
 *   <li>모집 마감일이 지난 모집 중 의뢰 → 의뢰인에게 한 번 알림 (의뢰 찾기에서는 내려가요)</li>
 *   <li>늦으면 알림 (LateWatch): 단계 마감이 지났는데 납품 없음 → 양쪽에 한 번씩</li>
 *   <li>알림 (한 번씩): 계약금 48시간 안 보냄 → 의뢰인, 보냈다고 했는데 24시간 확인 안 함 → 작업자,
 *       승인한 단계 잔금 72시간 안 보냄 → 의뢰인, 보냈다고 했는데 24시간 확인 안 함 → 작업자</li>
 * </ul>
 * 의뢰인이 "보냈어요" 를 누른 계약금은 돈이 오갔을 수 있어서 자동으로 취소하지 않아요 (알림·분쟁으로).
 *
 * <p>서버가 여러 대여도 한 서버만 검사해요 (ClusterLock). 단계마다 따로 처리해서 하나가 실패해도 나머지는 계속돼요.
 */
@Component
public class AutoApproveScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutoApproveScheduler.class);

    private final ContractRepository contracts;
    private final ContractService service;
    private final ClusterLock lock;
    private final RequestService requests;
    private final LateWatch late;

    private final long depositExpireHours;
    private final long depositRemindHours;
    private final long confirmRemindHours;
    private final long balanceRemindHours;
    private final long cancelAutoHours;

    public AutoApproveScheduler(ContractRepository contracts, ContractService service, ClusterLock lock, RequestService requests,
                                LateWatch late,
                                @Value("${orbit.market.deposit-expire-hours:72}") long depositExpireHours,
                                @Value("${orbit.market.deposit-remind-hours:48}") long depositRemindHours,
                                @Value("${orbit.market.confirm-remind-hours:24}") long confirmRemindHours,
                                @Value("${orbit.market.balance-remind-hours:72}") long balanceRemindHours,
                                @Value("${orbit.market.cancel-auto-hours:24}") long cancelAutoHours) {
        this.contracts = contracts;
        this.service = service;
        this.lock = lock;
        this.requests = requests;
        this.late = late;
        this.depositExpireHours = depositExpireHours;
        this.depositRemindHours = Math.min(depositRemindHours, depositExpireHours);
        this.confirmRemindHours = confirmRemindHours;
        this.balanceRemindHours = balanceRemindHours;
        this.cancelAutoHours = Math.max(1, cancelAutoHours);
    }

    @Scheduled(initialDelayString = "${orbit.market.auto-approve-initial-delay:PT1M}",
            fixedDelayString = "${orbit.market.auto-approve-interval:PT10M}")
    void run() {
        try {
            lock.runIfFree(ClusterLock.Job.MARKET_AUTO_APPROVE, () -> {
                autoCancelDue();
                approveDue();
                checkWaitingMoney();
                requestDue();
                lateDue();
            });
        } catch (RuntimeException e) {
            log.warn("외주 자동 승인 검사 실패", e);
        }
    }

    /** 늦은 단계를 양쪽에 알리고 알린 개수를 돌려줘요 (개발용으로도 불러요) */
    public int lateDue() {
        try {
            int steps = late.notifyLateSteps();
            if (steps > 0) {
                log.info("늦으면 알림: 단계 {}건", steps);
            }
            return steps;
        } catch (RuntimeException e) {
            log.warn("단계 마감 지연 알림 실패", e);
            return 0;
        }
    }

    /** 모집 기간이 끝났거나, 마감일 없이 받다가 곧 끝나는 의뢰를 의뢰인에게 알려요 */
    void requestDue() {
        try {
            int n = requests.notifyRecruitEnded();
            if (n > 0) {
                log.info("모집 기간 끝난 의뢰 알림 {}건", n);
            }
        } catch (RuntimeException e) {
            log.warn("모집 기간 끝난 의뢰 알림 실패", e);
        }
        try {
            int n = requests.remindRecruitEnding();
            if (n > 0) {
                log.info("곧 끝나는 의뢰 미리 알림 {}건", n);
            }
        } catch (RuntimeException e) {
            log.warn("곧 끝나는 의뢰 미리 알림 실패", e);
        }
    }

    /** 답이 없는 취소 요청을 끝내고 처리한 개수를 돌려줘요 (자동 승인보다 먼저 — 취소가 우선이에요) */
    public int autoCancelDue() {
        int done = 0;
        for (Long id : contracts.dueCancelRequests(cancelAutoHours)) {
            done += each("취소 요청 자동 처리", id, () -> service.autoCancel(id));
        }
        if (done > 0) {
            log.info("답 없는 취소 요청 {}건을 자동으로 처리했어요", done);
        }
        return done;
    }

    /** 기한 지난 단계를 승인하고 승인한 개수를 돌려줘요 (개발용 API 도 불러요) */
    public int approveDue() {
        int done = 0;
        for (Long milestoneId : contracts.dueAutoApprovals()) {
            try {
                if (service.autoApprove(milestoneId)) {
                    done++;
                }
            } catch (RuntimeException e) {
                log.warn("외주 단계 {} 자동 승인 실패 (다음 검사 때 다시 해요)", milestoneId, e);
            }
        }
        if (done > 0) {
            log.info("외주 단계 {}개를 자동 승인했어요", done);
        }
        return done;
    }

    /** 계약금 자동 취소와 돈 알림. 처리한 개수 {취소, 알림} (개발용 API 도 불러요) */
    public int[] checkWaitingMoney() {
        int expired = 0;
        int reminded = 0;
        for (Long id : contracts.dueDepositExpiry(depositExpireHours * 3600)) {
            expired += each("계약금 자동 취소", id, () -> service.expireDeposit(id, depositExpireHours));
        }
        for (Long id : contracts.dueDepositReminders("READY", depositRemindHours * 3600)) {
            reminded += each("계약금 알림", id, () -> service.remindDeposit(id, "READY", depositExpireHours, depositRemindHours));
        }
        for (Long id : contracts.dueDepositReminders("SENT", confirmRemindHours * 3600)) {
            reminded += each("계약금 확인 알림", id, () -> service.remindDeposit(id, "SENT", depositExpireHours, depositRemindHours));
        }
        for (Long id : contracts.dueBalanceReminders("PENDING", balanceRemindHours * 3600)) {
            reminded += each("잔금 알림", id, () -> service.remindBalance(id, "PENDING"));
        }
        for (Long id : contracts.dueBalanceReminders("SENT", confirmRemindHours * 3600)) {
            reminded += each("잔금 확인 알림", id, () -> service.remindBalance(id, "SENT"));
        }
        if (expired + reminded > 0) {
            log.info("외주 계약금 자동 취소 {}건, 돈 알림 {}건", expired, reminded);
        }
        return new int[] {expired, reminded};
    }

    private static int each(String what, long id, java.util.function.BooleanSupplier work) {
        try {
            return work.getAsBoolean() ? 1 : 0;
        } catch (RuntimeException e) {
            log.warn("{} {} 실패 (다음 검사 때 다시 해요)", what, id, e);
            return 0;
        }
    }
}

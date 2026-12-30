package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 저장 뒤 작업이 실패해도 이미 끝난 요청은 실패하지 않아요 */
class AfterCommitTest {

    @Test
    void commit_뒤_예외는_밖으로_나가지_않아요() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            AfterCommit.run(() -> {
                throw new IllegalStateException("x");
            });
            assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit)).doesNotThrowAnyException();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 되돌려졌을_때만_정리하고_모를_때는_그대로_둬요() {
        for (int status : new int[] {TransactionSynchronization.STATUS_COMMITTED,
                TransactionSynchronization.STATUS_UNKNOWN, TransactionSynchronization.STATUS_ROLLED_BACK}) {
            java.util.concurrent.atomic.AtomicBoolean cleaned = new java.util.concurrent.atomic.AtomicBoolean();
            TransactionSynchronizationManager.initSynchronization();
            try {
                AfterCommit.onRollback(() -> cleaned.set(true));
                TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCompletion(status));
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
            org.assertj.core.api.Assertions.assertThat(cleaned.get())
                    .isEqualTo(status == TransactionSynchronization.STATUS_ROLLED_BACK);
        }
    }
}

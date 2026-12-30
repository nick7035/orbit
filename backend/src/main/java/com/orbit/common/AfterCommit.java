package com.orbit.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 웹소켓 방송은 DB 저장이 끝난(commit) 뒤에 보내요.
 * 그래야 방송을 받은 화면이 바로 API 를 불러도 데이터가 있어요.
 */
public final class AfterCommit {

    private static final Logger log = LoggerFactory.getLogger(AfterCommit.class);

    private AfterCommit() {
    }

    /**
     * 저장이 되돌려졌을 때만 실행해요 (먼저 만들어 둔 파일 정리 등). 트랜잭션 밖이면 아무것도 안 해요.
     * commit 답을 못 받아 저장됐는지 모를 때는 실행하지 않아요. 저장됐는데 파일만 지우면 되살릴 수 없지만, 남는 파일은 자리만 차지해요
     */
    public static void onRollback(Runnable task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    return;
                }
                if (status != STATUS_ROLLED_BACK) {
                    log.warn("저장됐는지 알 수 없어서 먼저 만든 파일을 지우지 않았어요");
                    return;
                }
                try {
                    task.run();
                } catch (RuntimeException e) {
                    log.warn("롤백 뒤 정리를 하지 못했어요", e);
                }
            }
        });
    }

    public static void run(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        task.run();
                    } catch (RuntimeException e) {
                        // 저장은 이미 끝났어요. 여기서 던지면 성공한 요청이 500 으로 보여요
                        log.warn("저장 뒤 작업을 하지 못했어요", e);
                    }
                }
            });
        } else {
            task.run();
        }
    }
}

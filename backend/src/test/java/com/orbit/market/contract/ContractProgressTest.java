package com.orbit.market.contract;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 맡은 외주 게이지: 외주 화면 위 6단계와 같은 자리를 가리켜요 (단계 하나 20%) */
class ContractProgressTest {

    @Test
    void 완료된_외주만_100() {
        assertThat(ContractRepository.progressPct("COMPLETED", false, 1, 0, 1, "APPROVED", 0, 0)).isEqualTo(100);
    }

    @Test
    void 결제_대기는_결제_단계_40() {
        assertThat(ContractRepository.progressPct("PENDING_PAYMENT", false, 0, 0, 1, "WAITING", 0, 0)).isEqualTo(40);
    }

    @Test
    void 수락_대기는_작업_단계_시작_60() {
        assertThat(ContractRepository.progressPct("IN_PROGRESS", true, 0, 0, 1, "WAITING", 0, 0)).isEqualTo(60);
    }

    @Test
    void 마지막_단계를_납품하면_납품_승인_단계_80() {
        // 단계 1개짜리 서비스 주문을 납품해서 의뢰인이 확인하는 중 = 화면의 5단계 "납품·승인"
        assertThat(ContractRepository.progressPct("IN_PROGRESS", false, 0, 1, 1, "SUBMITTED", 0, 3)).isEqualTo(80);
        // 3단계 중 2개 승인 + 마지막 납품
        assertThat(ContractRepository.progressPct("IN_PROGRESS", false, 2, 1, 3, "SUBMITTED", 0, 0)).isEqualTo(80);
        // 마지막까지 승인하고 잔금·마무리만 남았어요
        assertThat(ContractRepository.progressPct("IN_PROGRESS", false, 1, 0, 1, "APPROVED", 0, 0)).isEqualTo(95);
    }

    @Test
    void 작업_중에는_할_일을_옮길_때마다_60에서_80_사이로_올라요() {
        assertThat(ContractRepository.progressPct("IN_PROGRESS", false, 0, 0, 1, "WAITING", 0, 4)).isEqualTo(60);
        // 할 일 4개 중 완료 1 + 검토 중 0.7 + 진행 중 0.3 = 2 / 4 → 60 + 10
        assertThat(ContractRepository.progressPct("IN_PROGRESS", false, 0, 0, 1, "WAITING", 2.0, 4)).isEqualTo(70);
        // 할 일을 다 끝내도 납품 전에는 작업 단계(80 미만)
        assertThat(ContractRepository.progressPct("IN_PROGRESS", false, 0, 0, 1, "WAITING", 4.0, 4)).isEqualTo(79);
    }

    @Test
    void 중간_단계_납품은_작업_단계_안에서_올라요() {
        // 3단계 중 1개 승인 → 60 + 20/3
        assertThat(ContractRepository.progressPct("IN_PROGRESS", false, 1, 0, 3, "WAITING", 0, 0)).isEqualTo(67);
    }
}

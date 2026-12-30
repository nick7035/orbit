package com.orbit.market.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 정산 계산: 원 단위 오차 없이 총액·받을 돈이 그대로 나뉘는지 */
class SettlementMathTest {

    @Test
    void 육십만원_30_30_40_수수료_10퍼센트() {
        List<Integer> ratios = List.of(30, 30, 40);
        int[] gross = {SettlementMath.milestoneGross(600000, ratios, 0),
                SettlementMath.milestoneGross(600000, ratios, 1),
                SettlementMath.milestoneGross(600000, ratios, 2)};
        assertThat(gross).containsExactly(180000, 180000, 240000);
        assertThat(gross[0] - SettlementMath.fee(gross[0], 10)).isEqualTo(162000);
        assertThat(gross[2] - SettlementMath.fee(gross[2], 10)).isEqualTo(216000);
    }

    @Test
    void 나누어_떨어지지_않으면_마지막_단계가_나머지를_가져가요() {
        List<Integer> ratios = List.of(33, 33, 34);
        int total = 100001;
        int sum = 0;
        for (int i = 0; i < 3; i++) {
            sum += SettlementMath.milestoneGross(total, ratios, i);
        }
        assertThat(sum).isEqualTo(total);
        assertThat(SettlementMath.milestoneGross(total, ratios, 0)).isEqualTo(33000); // 33000.33 → 천 원 단위로 버림
        assertThat(SettlementMath.milestoneGross(total, ratios, 2)).isEqualTo(34001);
    }

    @Test
    void 큰_금액도_넘치지_않아요() {
        assertThat(SettlementMath.milestoneGross(2_000_000_000, List.of(50, 50), 0)).isEqualTo(1_000_000_000);
        assertThat(SettlementMath.fee(2_000_000_000, 10)).isEqualTo(200_000_000);
    }

    @Test
    void 계약금과_단계_잔금을_더하면_총액() {
        int total = 600_001;
        int deposit = SettlementMath.deposit(total, 30);
        assertThat(deposit).isEqualTo(180_000); // 180000.3 → 버림
        int balance = total - deposit;
        List<Integer> ratios = List.of(30, 30, 40);
        int sum = 0;
        for (int i = 0; i < ratios.size(); i++) {
            sum += SettlementMath.milestoneGross(balance, ratios, i);
        }
        assertThat(deposit + sum).isEqualTo(total);
        assertThat(SettlementMath.milestoneGross(balance, ratios, 0)).isEqualTo(126_000);
    }

    @Test
    void 단계_금액은_천_원_단위로_떨어지고_마지막_단계가_나머지() {
        List<Integer> ratios = List.of(33, 33, 34);
        int total = 470_000; // 그냥 나누면 155,100 / 155,100 / 159,800
        int[] gross = {SettlementMath.milestoneGross(total, ratios, 0),
                SettlementMath.milestoneGross(total, ratios, 1),
                SettlementMath.milestoneGross(total, ratios, 2)};
        assertThat(gross).containsExactly(155_000, 155_000, 160_000);

        // 30,000원: 백 원 단위 (9,900 / 9,900 / 10,200)
        assertThat(SettlementMath.milestoneGross(30_000, ratios, 0)).isEqualTo(9_900);
        assertThat(SettlementMath.milestoneGross(30_000, ratios, 2)).isEqualTo(10_200);
        // 아주 작은 금액은 원 단위 그대로
        assertThat(SettlementMath.milestoneGross(999, List.of(50, 50), 0)).isEqualTo(499);
    }

    @Test
    void 이미_지급한_단계는_그_금액_그대로_마지막이_차이를_받아요() {
        List<Integer> ratios = List.of(33, 33, 34);
        // 예전 규칙으로 첫 단계가 155,100원 지급됐다면
        Map<Integer, Integer> fixed = Map.of(0, 155_100);
        assertThat(SettlementMath.milestoneGross(470_000, ratios, 0, fixed)).isEqualTo(155_100);
        assertThat(SettlementMath.milestoneGross(470_000, ratios, 1, fixed)).isEqualTo(155_000);
        assertThat(SettlementMath.milestoneGross(470_000, ratios, 2, fixed)).isEqualTo(159_900);
    }

    @Test
    void 단계_비율_검사() {
        assertThat(SettlementMath.validRatios(List.of(30, 30, 40))).isTrue();
        assertThat(SettlementMath.validRatios(List.of(100))).isTrue();
        assertThat(SettlementMath.validRatios(List.of(50, 40))).isFalse();
        assertThat(SettlementMath.validRatios(List.of(0, 100))).isFalse();
        assertThat(SettlementMath.validRatios(List.of())).isFalse();
    }
}

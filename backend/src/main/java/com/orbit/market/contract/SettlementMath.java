package com.orbit.market.contract;

import java.util.List;
import java.util.Map;

/**
 * 정산 계산 (원 단위). DB·시간과 상관없는 계산만 모아서 단위 테스트로 확인해요.
 *
 * <ul>
 *   <li>계약금 = 총액 × 계약금% ÷ 100 (원 아래 버림), 잔금 = 총액 − 계약금</li>
 *   <li>단계 금액 = 나눌 돈 × 비율 ÷ 100 을 <b>깔끔한 단위로 버림</b> (5만 원 이상이면 천 원, 천 원 이상이면 백 원).
 *       <b>마지막 단계는 나머지 전부</b> → 다 더하면 항상 나눌 돈. 이미 지급한 단계는 그때 금액 그대로</li>
 *   <li>수수료 = 단계 금액 × 수수료% ÷ 100 (버림), 받을 돈 = 단계 금액 − 수수료</li>
 * </ul>
 */
public final class SettlementMath {

    private SettlementMath() {
    }

    /**
     * index 번째 단계의 금액.
     *
     * @param total  계약 총액
     * @param ratios 단계 비율 (단계 순서대로, 합 100)
     * @param index  0 부터
     */
    public static int milestoneGross(int total, List<Integer> ratios, int index) {
        return milestoneGross(total, ratios, index, Map.of());
    }

    /**
     * index 번째 단계의 금액. fixed 에 있는 단계(이미 지급 기록이 있는 단계)는 그 금액을 그대로 써요.
     * 그래야 계산 규칙이 바뀌어도 진행 중인 외주의 단계 합이 총액과 어긋나지 않아요 (차이는 마지막 단계가 받아요).
     *
     * @param fixed 단계 순서(0부터) → 이미 정해진 금액
     */
    public static int milestoneGross(int total, List<Integer> ratios, int index, Map<Integer, Integer> fixed) {
        if (index < 0 || index >= ratios.size()) {
            throw new IllegalArgumentException("단계 번호가 범위를 벗어났어요: " + index);
        }
        int last = ratios.size() - 1;
        if (index < last) {
            Integer f = fixed.get(index);
            return f != null ? f : stepShare(total, ratios.get(index));
        }
        int before = 0;
        for (int i = 0; i < last; i++) {
            Integer f = fixed.get(i);
            before += f != null ? f : stepShare(total, ratios.get(i));
        }
        return Math.max(0, total - before);
    }

    /** 단계 몫 = 총액 × 비율을 깔끔한 단위로 버림 (155,100원 → 155,000원) */
    static int stepShare(int total, int pct) {
        int unit = total >= 50_000 ? 1_000 : total >= 1_000 ? 100 : 1;
        int exact = floorPct(total, pct);
        return exact / unit * unit;
    }

    /** 계약금 (원 아래 버림) */
    public static int deposit(int total, int depositPct) {
        return floorPct(total, depositPct);
    }

    public static int fee(int gross, int feePct) {
        return floorPct(gross, feePct);
    }

    /** 단계 비율 검사: 1개 이상, 각 1~100, 합 100 */
    public static boolean validRatios(List<Integer> ratios) {
        if (ratios == null || ratios.isEmpty()) {
            return false;
        }
        int sum = 0;
        for (Integer r : ratios) {
            if (r == null || r < 1 || r > 100) {
                return false;
            }
            sum += r;
        }
        return sum == 100;
    }

    private static int floorPct(int amount, int pct) {
        return (int) ((long) amount * pct / 100);
    }
}

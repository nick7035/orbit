package com.orbit.market.common;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.contract.ContractDtos.MilestoneDraft;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 제안 마일스톤 (지원·견적의 jsonb 칸 {@code [{title, ratioPct, days}]}).
 * 검사, jsonb 로 바꾸기, 계약 단계({@link MilestoneDraft})로 바꾸기를 여기서 해요.
 */
@Component
public class MilestonePlan {

    /**
     * 단계 하나.
     *
     * @param days 이 단계에 걸리는 일수 (없으면 null). 계약을 만들 때 오늘부터 차례로 더해서 마감일을 정해요
     */
    public record Step(String title, int ratioPct, Integer days) {
    }

    private static final TypeReference<List<Step>> LIST = new TypeReference<>() {
    };

    private final JsonMapper json;

    public MilestonePlan(JsonMapper json) {
        this.json = json;
    }

    /** 비었으면 "작업 100%" 하나. 제목·비율을 검사하고 정리한 목록을 돌려줘요 */
    public List<Step> normalize(List<Step> steps) {
        return check(steps);
    }

    /** {@link #normalize} 와 같아요 (JSON 이 필요 없어서 static 으로도 써요: 서비스 패키지 단계 검사) */
    public static List<Step> check(List<Step> steps) {
        if (steps == null || steps.isEmpty()) {
            return List.of(new Step("작업", 100, null));
        }
        if (steps.size() > 20) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "단계는 20개까지 나눌 수 있어요");
        }
        int sum = 0;
        List<Step> out = new ArrayList<>();
        for (Step s : steps) {
            if (s == null || s.title() == null || s.title().isBlank()) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "단계 이름을 입력해 주세요");
            }
            if (s.title().length() > 200) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "단계 이름은 200자까지예요");
            }
            if (s.ratioPct() < 1 || s.ratioPct() > 100) {
                throw new BusinessException(ErrorCode.MILESTONE_RATIO_INVALID, "단계 비율은 1~100% 사이로 입력해 주세요");
            }
            if (s.days() != null && s.days() < 0) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "단계 기간은 0일 이상이에요");
            }
            sum += s.ratioPct();
            out.add(new Step(s.title().trim(), s.ratioPct(), s.days()));
        }
        if (sum != 100) {
            throw new BusinessException(ErrorCode.MILESTONE_RATIO_INVALID,
                    "단계 비율을 모두 더하면 100 이 되어야 해요 (지금 " + sum + "%)");
        }
        return out;
    }

    public String toJson(List<Step> steps) {
        return json.writeValueAsString(steps == null ? List.of() : steps);
    }

    public List<Step> fromJson(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return json.readValue(text, LIST);
    }

    /**
     * 서비스 패키지 단계 → 계약 단계. 작업 기간(days)을 비율대로 나눠 마감일을 정해요.
     * 단계 마감 = 시작일 + 올림(days × 앞 단계까지 비율 합 / 100), 마지막 단계는 꼭 시작일 + days.
     * 단계가 비었으면 "작업 100%" 하나 (마감 = 시작일 + days)
     */
    public static List<MilestoneDraft> spread(List<Step> steps, LocalDate start, int days) {
        List<Step> list = steps == null || steps.isEmpty() ? check(null) : steps;
        List<MilestoneDraft> out = new ArrayList<>();
        int acc = 0;
        for (int i = 0; i < list.size(); i++) {
            Step s = list.get(i);
            acc += s.ratioPct();
            long offset = i == list.size() - 1 ? days : Math.max(1, (long) Math.ceil(days * acc / 100.0));
            out.add(new MilestoneDraft(s.title(), s.ratioPct(), start.plusDays(Math.min(offset, days))));
        }
        return out;
    }

    /** 계약 단계로. 마감일 = 오늘 + 앞 단계까지 일수 합 (일수가 없으면 마감일 없음) */
    public List<MilestoneDraft> toDrafts(List<Step> steps, LocalDate start) {
        List<Step> list = steps == null || steps.isEmpty() ? normalize(null) : steps;
        List<MilestoneDraft> out = new ArrayList<>();
        LocalDate due = start;
        boolean hasDays = true;
        for (Step s : list) {
            if (s.days() == null) {
                hasDays = false;
            } else {
                due = due.plusDays(s.days());
            }
            out.add(new MilestoneDraft(s.title(), s.ratioPct(), hasDays && s.days() != null ? due : null));
        }
        return out;
    }
}

package com.orbit.vote.dto;

import java.util.List;

/** 내 선택을 통째로 바꿔요. 빈 목록이면 투표 취소 */
public record ChoiceRequest(List<Long> optionIds) {
}

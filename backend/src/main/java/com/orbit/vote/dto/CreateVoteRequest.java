package com.orbit.vote.dto;

import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 채팅방에서 투표 만들기 */
public record CreateVoteRequest(
        @NotBlank(message = "투표 제목을 입력해 주세요.") @Size(max = 200, message = "제목은 200자까지예요.") String title,
        @NotNull(message = "선택지를 입력해 주세요.") @Size(min = 2, max = 10, message = "선택지는 2~10개로 만들어 주세요.") List<String> options,
        boolean multiple,
        boolean anonymous,
        OffsetDateTime closesAt) {
}

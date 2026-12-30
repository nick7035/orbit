package com.orbit.vote.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.orbit.common.TeamLookup.UserBrief;

/**
 * 투표 카드 한 장의 내용과 집계.
 *
 * @param myOptionIds 이 응답을 받는 사람이 고른 선택지. 웹소켓 방송에서는 사람마다 달라서 null 이에요
 *                    (화면은 자기가 고른 것을 기억하고 있어요)
 * @param voterCount  투표한 사람 수 (복수 선택이어도 한 사람은 1명)
 */
public record VoteDto(long id, long messageId, String title, boolean multiple, boolean anonymous,
                      OffsetDateTime closesAt, boolean closed, UserBrief createdBy,
                      List<OptionDto> options, int voterCount, List<Long> myOptionIds) {

    /** voters 는 익명 투표면 항상 빈 목록이에요 */
    public record OptionDto(long id, String label, int position, int count, List<UserBrief> voters) {
    }

    public VoteDto withoutMine() {
        return new VoteDto(id, messageId, title, multiple, anonymous, closesAt, closed, createdBy, options,
                voterCount, null);
    }
}

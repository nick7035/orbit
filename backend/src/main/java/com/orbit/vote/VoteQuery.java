package com.orbit.vote;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.vote.dto.VoteDto;
import com.orbit.vote.dto.VoteDto.OptionDto;

/** 투표 집계 읽기 전용. 채팅 메시지 목록에 투표 카드를 붙일 때도 써요 (한 번에 여러 개, N+1 없이) */
@Component
public class VoteQuery {

    private final VoteRepository votes;
    private final VoteOptionRepository options;
    private final NamedParameterJdbcTemplate named;
    private final TeamLookup teamAccess;

    VoteQuery(VoteRepository votes, VoteOptionRepository options, NamedParameterJdbcTemplate named,
              TeamLookup teamAccess) {
        this.votes = votes;
        this.options = options;
        this.named = named;
        this.teamAccess = teamAccess;
    }

    /**
     * @param teamId   투표가 있는 팀 (이름·사진은 그 팀에서 보이는 것)
     * @param viewerId 내 선택(myOptionIds)을 채울 사람. null 이면 비워 둬요 (방송용)
     */
    @Transactional(readOnly = true)
    public Map<Long, VoteDto> summaries(long teamId, Collection<Long> voteIds, Long viewerId) {
        Map<Long, VoteDto> out = new HashMap<>();
        if (voteIds.isEmpty()) {
            return out;
        }
        List<Vote> vs = votes.findByIdIn(voteIds);
        Map<Long, List<VoteOption>> opts = new HashMap<>();
        for (VoteOption o : options.findByVoteIdInOrderByPositionAsc(voteIds)) {
            opts.computeIfAbsent(o.getVoteId(), k -> new ArrayList<>()).add(o);
        }
        // option id → 투표한 user id 목록
        Map<Long, List<Long>> votersByOption = new HashMap<>();
        Map<Long, Set<Long>> votersByVote = new HashMap<>();
        named.query("select vote_id, option_id, user_id from vote_responses where vote_id in (:ids) order by voted_at",
                new MapSqlParameterSource("ids", voteIds), rs -> {
                    votersByOption.computeIfAbsent(rs.getLong(2), k -> new ArrayList<>()).add(rs.getLong(3));
                    votersByVote.computeIfAbsent(rs.getLong(1), k -> new HashSet<>()).add(rs.getLong(3));
                });

        Set<Long> userIds = new HashSet<>();
        vs.forEach(v -> {
            if (v.getCreatedBy() != null) {
                userIds.add(v.getCreatedBy());
            }
            if (!v.isAnonymous()) {
                opts.getOrDefault(v.getId(), List.of())
                        .forEach(o -> userIds.addAll(votersByOption.getOrDefault(o.getId(), List.of())));
            }
        });
        Map<Long, UserBrief> users = teamAccess.users(teamId, userIds);

        for (Vote v : vs) {
            List<OptionDto> optionDtos = new ArrayList<>();
            List<Long> mine = viewerId == null ? null : new ArrayList<>();
            for (VoteOption o : opts.getOrDefault(v.getId(), List.of())) {
                List<Long> voters = votersByOption.getOrDefault(o.getId(), List.of());
                List<UserBrief> shown = v.isAnonymous() ? List.of()
                        : voters.stream().map(users::get).filter(u -> u != null).toList();
                optionDtos.add(new OptionDto(o.getId(), o.getLabel(), o.getPosition(), voters.size(), shown));
                if (mine != null && voters.contains(viewerId)) {
                    mine.add(o.getId());
                }
            }
            UserBrief creator = v.getCreatedBy() == null ? null : users.get(v.getCreatedBy());
            out.put(v.getId(), new VoteDto(v.getId(), v.getMessageId(), v.getTitle(), v.isMultiple(),
                    v.isAnonymous(), v.getClosesAt(), v.isClosed(), creator, optionDtos,
                    votersByVote.getOrDefault(v.getId(), Set.of()).size(), mine));
        }
        return out;
    }
}

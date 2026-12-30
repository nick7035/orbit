package com.orbit.vote;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.chat.ChatMessage;
import com.orbit.chat.ChatMessageRepository;
import com.orbit.chat.ChatRoom;
import com.orbit.chat.ChatService;
import com.orbit.chat.dto.ChatDtos.MessageDto;
import com.orbit.common.ActivityRecorder;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.vote.dto.CreateVoteRequest;
import com.orbit.vote.dto.VoteDto;

@Service
public class VoteService {

    private final VoteRepository votes;
    private final VoteOptionRepository options;
    private final VoteQuery query;
    private final ChatService chat;
    private final ChatMessageRepository messages;
    private final TeamLookup teamAccess;
    private final ActivityRecorder activity;
    private final JdbcTemplate jdbc;

    VoteService(VoteRepository votes, VoteOptionRepository options, VoteQuery query, ChatService chat,
                ChatMessageRepository messages, TeamLookup teamAccess, ActivityRecorder activity, JdbcTemplate jdbc) {
        this.votes = votes;
        this.options = options;
        this.query = query;
        this.chat = chat;
        this.messages = messages;
        this.teamAccess = teamAccess;
        this.activity = activity;
        this.jdbc = jdbc;
    }

    /** 채팅방에 투표 카드를 올려요. 응답은 투표 카드가 담긴 채팅 메시지예요 */
    @Transactional
    public MessageDto create(long roomId, long userId, CreateVoteRequest req) {
        List<String> labels = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : req.options()) {
            String label = raw == null ? "" : raw.strip();
            if (label.isEmpty()) {
                continue;
            }
            if (!seen.add(label)) {
                throw ApiException.badRequest("같은 선택지가 두 번 있어요: " + label);
            }
            labels.add(label);
        }
        if (labels.size() < 2) {
            throw ApiException.badRequest("선택지를 2개 이상 입력해 주세요.");
        }
        if (req.closesAt() != null && !req.closesAt().isAfter(OffsetDateTime.now())) {
            throw ApiException.badRequest("마감 시간은 지금보다 뒤로 정해 주세요.");
        }

        ChatMessage msg = chat.createVoteMessage(roomId, userId, req.title().strip());
        Vote vote = votes.save(new Vote(msg.getId(), req.title().strip(), req.multiple(), req.anonymous(),
                req.closesAt(), userId));
        for (int i = 0; i < labels.size(); i++) {
            options.save(new VoteOption(vote.getId(), labels.get(i), i));
        }
        options.flush();
        return chat.publishVoteMessage(msg, vote.getId(), userId);
    }

    @Transactional(readOnly = true)
    public VoteDto get(long voteId, long userId) {
        Vote vote = votes.findById(voteId).orElseThrow(() -> ApiException.notFound("투표"));
        ChatRoom room = roomOf(vote, userId);
        return query.summaries(room.getTeamId(), List.of(voteId), userId).get(voteId);
    }

    /** 내 선택을 통째로 바꿔요. 빈 목록이면 투표 취소 */
    @Transactional
    public VoteDto choose(long voteId, long userId, List<Long> optionIds) {
        Vote vote = votes.findForUpdate(voteId).orElseThrow(() -> ApiException.notFound("투표"));
        ChatRoom room = roomOf(vote, userId);
        if (vote.isClosed()) {
            throw ApiException.conflict("마감된 투표예요.");
        }
        Set<Long> chosen = new LinkedHashSet<>(optionIds == null ? List.of() : optionIds);
        if (!vote.isMultiple() && chosen.size() > 1) {
            throw ApiException.badRequest("하나만 고를 수 있는 투표예요.");
        }
        Set<Long> valid = new HashSet<>();
        options.findByVoteIdInOrderByPositionAsc(List.of(voteId)).forEach(o -> valid.add(o.getId()));
        if (!valid.containsAll(chosen)) {
            throw ApiException.badRequest("이 투표에 없는 선택지예요.");
        }

        jdbc.update("delete from vote_responses where vote_id = ? and user_id = ?", voteId, userId);
        for (Long optionId : chosen) {
            jdbc.update("insert into vote_responses (option_id, user_id, vote_id) values (?, ?, ?)",
                    optionId, userId, voteId);
        }
        if (!chosen.isEmpty()) {
            // 고르기→취소를 반복해도 참여 기록은 투표마다 하나예요
            activity.recordOnce(room.getTeamId(), userId, "VOTE", "VOTE", voteId);
        }

        VoteDto dto = query.summaries(room.getTeamId(), List.of(voteId), userId).get(voteId);
        chat.broadcastVote(room.getId(), dto);
        return dto;
    }

    /** 지금 바로 마감. 만든 사람이나 팀 리더만 할 수 있어요 */
    @Transactional
    public VoteDto close(long voteId, long userId) {
        Vote vote = votes.findForUpdate(voteId).orElseThrow(() -> ApiException.notFound("투표"));
        ChatRoom room = roomOf(vote, userId);
        boolean creator = vote.getCreatedBy() != null && vote.getCreatedBy() == userId;
        if (!creator && !teamAccess.isLeader(room.getTeamId(), userId)) {
            throw ApiException.forbidden("투표를 만든 사람이나 팀 리더만 마감할 수 있어요.");
        }
        if (!vote.isClosed()) {
            vote.closeNow();
            votes.flush();
        }
        VoteDto dto = query.summaries(room.getTeamId(), List.of(voteId), userId).get(voteId);
        chat.broadcastVote(room.getId(), dto);
        return dto;
    }

    private ChatRoom roomOf(Vote vote, long userId) {
        ChatMessage msg = messages.findById(vote.getMessageId()).orElseThrow(() -> ApiException.notFound("투표"));
        if (msg.isDeleted()) {
            throw ApiException.notFound("투표");
        }
        return chat.requireRoom(msg.getRoomId(), userId);
    }
}

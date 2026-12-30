package com.orbit.vote;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.chat.dto.ChatDtos.MessageDto;
import com.orbit.common.auth.CurrentUser;
import com.orbit.vote.dto.ChoiceRequest;
import com.orbit.vote.dto.CreateVoteRequest;
import com.orbit.vote.dto.VoteDto;

/** 투표 API. 집계가 바뀌면 채팅방 웹소켓으로 VOTE_UPDATED 이벤트가 가요 */
@RestController
@RequestMapping("/api")
public class VoteController {

    private final VoteService votes;
    private final CurrentUser me;

    public VoteController(VoteService votes, CurrentUser me) {
        this.votes = votes;
        this.me = me;
    }

    /** 채팅방에 투표 만들기 → 투표 카드 메시지가 채팅에 올라가요 */
    @PostMapping("/rooms/{roomId}/votes")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageDto create(@PathVariable long roomId, @Valid @RequestBody CreateVoteRequest req) {
        return votes.create(roomId, me.id(), req);
    }

    @GetMapping("/votes/{voteId}")
    public VoteDto get(@PathVariable long voteId) {
        return votes.get(voteId, me.id());
    }

    /** 투표하기·바꾸기·취소 (optionIds 를 통째로 보내요. 빈 배열이면 취소) */
    @PutMapping("/votes/{voteId}/my-choice")
    public VoteDto choose(@PathVariable long voteId, @RequestBody ChoiceRequest req) {
        return votes.choose(voteId, me.id(), req.optionIds());
    }

    @PostMapping("/votes/{voteId}/close")
    public VoteDto close(@PathVariable long voteId) {
        return votes.close(voteId, me.id());
    }
}

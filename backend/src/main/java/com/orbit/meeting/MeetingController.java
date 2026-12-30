package com.orbit.meeting;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.cloud.RetiredBlobs;
import com.orbit.common.auth.CurrentUser;
import com.orbit.meeting.MeetingDtos.CreateMeetingRequest;
import com.orbit.meeting.MeetingDtos.JoinedMeeting;
import com.orbit.meeting.MeetingDtos.MeetingDto;
import com.orbit.meeting.MeetingDtos.SignalRequest;

/** 회의실 REST API. 참여자끼리의 연결 정보와 입·퇴장은 웹소켓 /user/queue/meetings 로 와요. */
@RestController
@RequestMapping("/api")
public class MeetingController {

    private final MeetingService meetings;
    private final CurrentUser me;
    private final RetiredBlobs blobs;

    public MeetingController(MeetingService meetings, CurrentUser me, RetiredBlobs blobs) {
        this.meetings = meetings;
        this.me = me;
        this.blobs = blobs;
    }

    /** 팀의 회의 목록 (최신순). 안 끝난 회의 전부 + 끝난 회의 50개. before 를 주면 그보다 오래된 끝난 회의 50개 */
    @GetMapping("/teams/{teamId}/meetings")
    public List<MeetingDto> list(@PathVariable long teamId, @RequestParam(required = false) Long before) {
        return meetings.list(teamId, me.id(), before);
    }

    @PostMapping("/teams/{teamId}/meetings")
    @ResponseStatus(HttpStatus.CREATED)
    public MeetingDto create(@PathVariable long teamId, @Valid @RequestBody CreateMeetingRequest req) {
        return meetings.create(teamId, me.id(), req.title(), req.scheduledAt());
    }

    @GetMapping("/meetings/{meetingId}")
    public MeetingDto get(@PathVariable long meetingId) {
        return meetings.get(meetingId, me.id());
    }

    /** 회의에 들어가요. 처음 들어온 사람이 회의를 시작해요. 돌려주는 participants 에 내가 들어 있어요 */
    @PostMapping("/meetings/{meetingId}/join")
    public JoinedMeeting join(@PathVariable long meetingId) {
        return meetings.join(meetingId, me.id());
    }

    /** 나가기. 마지막 사람이 나가면 회의가 끝나요. participationId: 입장할 때 받은 번호 */
    @PostMapping("/meetings/{meetingId}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@PathVariable long meetingId, @RequestParam(required = false) Long participationId) {
        meetings.leave(meetingId, me.id(), participationId);
    }

    /** 모두 내보내고 끝내기 (회의를 만든 사람 또는 팀장) */
    @PostMapping("/meetings/{meetingId}/end")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(@PathVariable long meetingId) {
        meetings.end(meetingId, me.id());
    }

    /** 시작 전 회의 취소 (회의를 만든 사람 또는 팀장) */
    @DeleteMapping("/meetings/{meetingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable long meetingId) {
        meetings.cancel(meetingId, me.id());
    }

    /** 끝난 회의의 내역 삭제 (참여 기록·회의록·녹음·회의 채팅까지. 회의를 만든 사람 또는 팀장) */
    @DeleteMapping("/meetings/{meetingId}/history")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteHistory(@PathVariable long meetingId) {
        // 서비스 트랜잭션이 commit 된 뒤라 DB 에는 이미 없어요. 파일을 못 지워도 요청은 성공이에요
        meetings.deleteHistory(meetingId, me.id()).forEach(blobs::deleteOrRetry);
    }

    /** 같은 회의에 있는 다른 참여자에게 연결 정보 전달 */
    @PostMapping("/meetings/{meetingId}/signal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void signal(@PathVariable long meetingId, @Valid @RequestBody SignalRequest req) {
        meetings.signal(meetingId, me.id(), req.toUserId(), req.kind(), req.data());
    }
}

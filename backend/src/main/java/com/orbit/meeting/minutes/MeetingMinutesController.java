package com.orbit.meeting.minutes;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.CurrentUser;
import com.orbit.meeting.minutes.MinutesDtos.MinutesView;

/** AI 회의록 REST API. 완료·실패 소식은 웹소켓 /user/queue/meetings (MINUTES_CHANGED) 로 와요 */
@RestController
@RequestMapping("/api/meetings/{meetingId}")
public class MeetingMinutesController {

    private final MeetingMinutesService minutes;
    private final CurrentUser me;

    public MeetingMinutesController(MeetingMinutesService minutes, CurrentUser me) {
        this.minutes = minutes;
        this.me = me;
    }

    @GetMapping("/minutes")
    public MinutesView get(@PathVariable long meetingId) {
        return minutes.get(meetingId, me.id());
    }

    @PostMapping("/minutes")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public MinutesView generate(@PathVariable long meetingId) {
        return minutes.generate(meetingId, me.id());
    }
}

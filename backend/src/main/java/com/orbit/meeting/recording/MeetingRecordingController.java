package com.orbit.meeting.recording;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.auth.CurrentUser;
import com.orbit.meeting.recording.RecordingDtos.RecordingState;
import com.orbit.meeting.recording.RecordingDtos.Transcript;

/** 회의 녹음 API. 켜짐·꺼짐과 변환 소식은 웹소켓 /user/queue/meetings 로 와요 */
@RestController
@RequestMapping("/api/meetings/{meetingId}")
public class MeetingRecordingController {

    private final MeetingRecordingService recordings;
    private final CurrentUser me;

    public MeetingRecordingController(MeetingRecordingService recordings, CurrentUser me) {
        this.recordings = recordings;
        this.me = me;
    }

    @GetMapping("/recording")
    public RecordingState state(@PathVariable long meetingId) {
        return recordings.state(meetingId, me.id());
    }

    @PostMapping("/recording/start")
    public RecordingState start(@PathVariable long meetingId) {
        return recordings.start(meetingId, me.id());
    }

    @PostMapping("/recording/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void stop(@PathVariable long meetingId) {
        recordings.stop(meetingId, me.id());
    }

    /** 내 마이크 녹음 한 조각 올리기 (multipart/form-data: file) */
    @PostMapping(path = "/recording/{sessionId}/parts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addPart(@PathVariable long meetingId, @PathVariable long sessionId, @RequestParam String clientKey,
                        @RequestParam long offsetMs, @RequestParam int durationSec,
                        @RequestPart("file") MultipartFile file) {
        recordings.addPart(meetingId, sessionId, me.id(), clientKey, offsetMs, durationSec, file);
    }

    /** 변환된 글 (팀원만) */
    @GetMapping("/transcript")
    public Transcript transcript(@PathVariable long meetingId) {
        return recordings.transcript(meetingId, me.id());
    }

    @PostMapping("/transcript/retry")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retry(@PathVariable long meetingId) {
        recordings.retry(meetingId, me.id());
    }
}

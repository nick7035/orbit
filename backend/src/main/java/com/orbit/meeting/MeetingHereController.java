package com.orbit.meeting;

import java.security.Principal;

import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Controller;

/** 회의 화면이 웹소켓으로 /app/meetings/{meetingId}/here 에 {"here": true|false} 를 보내요 (MeetingPresence) */
@Controller
public class MeetingHereController {

    public record HereMessage(boolean here) {
    }

    private final MeetingPresence presence;

    public MeetingHereController(MeetingPresence presence) {
        this.presence = presence;
    }

    @MessageMapping("/meetings/{meetingId}/here")
    public void here(@DestinationVariable long meetingId, @Payload HereMessage message,
                     SimpMessageHeaderAccessor headers, Principal user) {
        if (user == null) {
            return;
        }
        try {
            presence.here(headers.getSessionId(), Long.parseLong(user.getName()), meetingId, message.here());
        } catch (NumberFormatException ignored) {
            // 모르는 사용자
        }
    }
}

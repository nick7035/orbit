package com.orbit.meeting;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.orbit.common.TeamLookup.UserBrief;

/** 회의실 API 의 요청·응답 모양 */
public final class MeetingDtos {

    private MeetingDtos() {
    }

    /** scheduledAt 이 없으면 "지금 시작하는 회의"예요 (처음 들어온 사람이 시작) */
    public record CreateMeetingRequest(
            @NotBlank(message = "회의 제목을 입력해 주세요.") @Size(max = 100, message = "제목은 100자까지예요.") String title, // 회의 채팅방 이름(varchar 100)으로도 써요
            OffsetDateTime scheduledAt) {
    }

    /**
     * 화면끼리 주고받는 연결 정보 (WebRTC). kind: description(offer/answer), candidate, state(마이크·화면 공유 상태)
     * data 는 서버가 열어 보지 않고 그대로 전달해요.
     */
    public record SignalRequest(
            @NotNull(message = "받는 사람이 필요해요.") Long toUserId,
            @NotBlank @Size(max = 20) String kind,
            @NotNull Object data) {
    }

    /**
     * status: SCHEDULED(예정), LIVE(진행 중), ENDED(종료).
     * participants 는 지금 회의에 들어와 있는 사람만이에요. attendees 는 한 번이라도 들어왔던 사람 모두예요 (회의 내역 기록용).
     */
    public record MeetingDto(long id, long teamId, Long roomId, String title, String status,
                             OffsetDateTime scheduledAt, OffsetDateTime startedAt, OffsetDateTime endedAt,
                             UserBrief creator, List<UserBrief> participants, List<UserBrief> attendees) {
    }

    /** 입장한 답. participationId: 이번 입장 번호. 나갈 때 같이 보내면, 다른 탭으로 새로 들어온 참여는 그대로 둬요 */
    public record JoinedMeeting(@JsonUnwrapped MeetingDto meeting, long participationId) {
    }

    /**
     * 웹소켓 /user/queue/meetings 로 오는 이벤트.
     * event: MEETING_CHANGED(목록 새로고침), PARTICIPANT_JOINED, PARTICIPANT_LEFT, MEETING_ENDED, SIGNAL
     */
    public record MeetingEvent(String event, long meetingId, long teamId, UserBrief user, String kind, Object data) {
    }
}

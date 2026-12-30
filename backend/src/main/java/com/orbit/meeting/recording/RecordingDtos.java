package com.orbit.meeting.recording;

import java.time.OffsetDateTime;
import java.util.List;

import com.orbit.common.TeamLookup.UserBrief;

/** 회의 녹음 API 의 요청·응답 모양 */
public final class RecordingDtos {

    private RecordingDtos() {
    }

    /** 지금 녹음 상태. sessionId 가 없으면 녹음 중이 아니에요. elapsedMs 는 시작한 지 얼마나 됐는지(서버 시계) */
    public record RecordingState(boolean available, Long sessionId, UserBrief startedBy, OffsetDateTime startedAt,
                                 long elapsedMs) {
        static RecordingState none(boolean available) {
            return new RecordingState(available, null, null, null, 0);
        }
    }

    /** 변환한 말 한 마디. atMs 는 그 녹음이 시작된 때부터 */
    public record Line(long sessionId, UserBrief user, long atMs, OffsetDateTime at, String text) {
    }

    /**
     * 회의 하나의 변환 결과. total·waiting·done·empty·failed 는 조각 수예요.
     * recorded: 녹음을 켠 적이 있는지, mine: 내 녹음이 있는지, retryable: 다시 시도할 수 있는 실패가 있는지, message: 늦어지거나 실패한 이유
     */
    public record Transcript(boolean available, boolean recorded, boolean recording, int total, int waiting, int done, int empty,
                             int failed, boolean retryable, boolean mine, boolean engineReady, String message,
                             List<Line> lines) {
    }

    /** AI 서버가 돌려주는 말 한 마디 (조각 시작 기준) */
    public record Segment(long startMs, long endMs, String text) {
    }

    public record SttResult(List<Segment> segments, String model) {
    }

    public record SttStatus(boolean ready, String model, boolean fake, String reason) {
    }
}

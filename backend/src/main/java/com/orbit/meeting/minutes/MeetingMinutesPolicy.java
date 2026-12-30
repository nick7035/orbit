package com.orbit.meeting.minutes;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 팀별 AI 회의록 정리 최대 시간(분) 정책.
 * 현재는 기본 설정값(30분)을 쓰고, 추후 구독제 도입 시 팀 플랜에 따라 분 단위로 늘릴 수 있어요.
 */
@Component
public class MeetingMinutesPolicy {

    private final int defaultMaxMinutes;

    public MeetingMinutesPolicy(@Value("${orbit.ai.minutes.max-minutes:30}") int defaultMaxMinutes) {
        this.defaultMaxMinutes = Math.max(0, defaultMaxMinutes);
    }

    /** 팀에 적용되는 최대 정리 시간(분). 0 이하면 제한 없음 */
    public int maxMinutesForTeam(long teamId) {
        return defaultMaxMinutes;
    }
}

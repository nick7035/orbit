package com.orbit.presence;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.TopicAccess;

/** /topic/teams/{teamId}/presence (팀원 접속 상태) 는 그 팀의 팀원만 구독해요 */
@Component
public class PresenceTopicAccess implements TopicAccess {

    private static final Pattern TOPIC = Pattern.compile("^/topic/teams/(\\d{1,18})/presence$");

    private final TeamLookup teams;

    public PresenceTopicAccess(TeamLookup teams) {
        this.teams = teams;
    }

    @Override
    public boolean handles(String destination) {
        return TOPIC.matcher(destination).matches();
    }

    @Override
    public boolean canSubscribe(String destination, long userId) {
        Matcher m = TOPIC.matcher(destination);
        return m.matches() && teams.isMember(Long.parseLong(m.group(1)), userId);
    }
}

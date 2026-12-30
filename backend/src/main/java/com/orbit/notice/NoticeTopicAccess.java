package com.orbit.notice;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.TopicAccess;

/** 웹소켓 /topic/teams/{teamId}/notices: 그 팀의 팀원만 구독해요 */
@Component
public class NoticeTopicAccess implements TopicAccess {

    private static final Pattern TOPIC = Pattern.compile("^/topic/teams/(\\d{1,18})/notices$");

    private final TeamLookup team;

    public NoticeTopicAccess(TeamLookup team) {
        this.team = team;
    }

    public static String topic(long teamId) {
        return "/topic/teams/" + teamId + "/notices";
    }

    @Override
    public boolean handles(String destination) {
        return TOPIC.matcher(destination).matches();
    }

    @Override
    public boolean canSubscribe(String destination, long userId) {
        Matcher m = TOPIC.matcher(destination);
        return m.matches() && team.isMember(Long.parseLong(m.group(1)), userId);
    }
}

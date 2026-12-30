package com.orbit.chat;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.TopicAccess;

/**
 * 웹소켓 /topic/teams/{teamId}/chat: 팀 채팅방이 생기거나 지워졌을 때 (ROOM_CREATED · ROOM_DELETED).
 * 채팅방 목록과 왼쪽 메뉴의 안 읽은 수가 새로고침 없이 따라와요. 그 팀의 팀원만 구독해요.
 */
@Component
public class ChatTeamTopicAccess implements TopicAccess {

    private static final Pattern TOPIC = Pattern.compile("^/topic/teams/(\\d{1,18})/chat$");

    private final TeamLookup team;

    public ChatTeamTopicAccess(TeamLookup team) {
        this.team = team;
    }

    public static String topic(long teamId) {
        return "/topic/teams/" + teamId + "/chat";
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

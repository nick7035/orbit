package com.orbit.code;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.TopicAccess;

/**
 * 실시간 코딩 웹소켓 주소는 그 팀원만 구독할 수 있어요.
 * <ul>
 *   <li>/topic/code/{docId}         파일 하나의 편집 내용</li>
 *   <li>/topic/teams/{teamId}/code  파일 목록 바뀜·팀원 위치</li>
 * </ul>
 */
@Component
public class CodeTopicAccess implements TopicAccess {

    private static final Pattern DOC = Pattern.compile("^/topic/code/(\\d{1,18})$");
    private static final Pattern TEAM = Pattern.compile("^/topic/teams/(\\d{1,18})/code$");

    private final CodeDocRepository docs;
    private final TeamLookup teams;

    public CodeTopicAccess(CodeDocRepository docs, TeamLookup teams) {
        this.docs = docs;
        this.teams = teams;
    }

    @Override
    public boolean handles(String destination) {
        return DOC.matcher(destination).matches() || TEAM.matcher(destination).matches();
    }

    @Override
    public boolean canSubscribe(String destination, long userId) {
        Matcher d = DOC.matcher(destination);
        if (d.matches()) {
            return docs.teamOf(Long.parseLong(d.group(1))).map(t -> teams.isMember(t, userId)).orElse(false);
        }
        Matcher t = TEAM.matcher(destination);
        return t.matches() && teams.isMember(Long.parseLong(t.group(1)), userId);
    }
}

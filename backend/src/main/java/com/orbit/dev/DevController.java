package com.orbit.dev;

import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 개발용 임시 기능 — 로그인·팀 생성이 붙기 전까지 채팅·클라우드·투표를 시험하려고 만들었어요.
 * orbit.auth.dev-header=false 이면 사라져요. 인증·팀 기능이 완성되면 이 패키지(com.orbit.dev)를 통째로 지우세요.
 */
@RestController
@RequestMapping("/api/dev")
@ConditionalOnProperty(name = "orbit.auth.dev-header", havingValue = "true")
public class DevController {

    private final JdbcTemplate jdbc;

    public DevController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 사용자와 소속 팀 목록 (화면의 "누구로 접속" 선택용) */
    @GetMapping("/users")
    public List<Map<String, Object>> users() {
        return jdbc.queryForList("""
                select u.id, u.name, u.email,
                       coalesce(json_agg(json_build_object('teamId', t.id, 'teamName', t.name, 'role', m.role)
                                order by t.id) filter (where t.id is not null), '[]')::text as teams
                from users u
                left join team_members m on m.user_id = u.id
                left join teams t on t.id = m.team_id
                group by u.id order by u.id""");
    }

    /** 시험용 팀원 4명과 팀 하나를 만들어요. 이미 있으면 그대로 둬요 */
    @PostMapping("/seed")
    @Transactional
    public Map<String, Object> seed() {
        String[][] people = {
                {"seoyeon@orbit.dev", "김서연"}, {"junho@orbit.dev", "박준호"},
                {"doyun@orbit.dev", "이도윤"}, {"haeun@orbit.dev", "최하은"}};
        long[] ids = new long[people.length];
        for (int i = 0; i < people.length; i++) {
            jdbc.update("insert into users (email, name) values (?, ?) on conflict (email) do nothing",
                    people[i][0], people[i][1]);
            ids[i] = jdbc.queryForObject("select id from users where email = ?", Long.class, people[i][0]);
        }
        List<Long> existing = jdbc.queryForList(
                "select t.id from teams t join team_members m on m.team_id = t.id where m.user_id = ? and t.name = ?",
                Long.class, ids[0], "캡스톤 디자인 7조");
        long teamId;
        if (existing.isEmpty()) {
            teamId = jdbc.queryForObject("""
                    insert into teams (name, project_name, intro, template, created_by, slug)
                    values ('캡스톤 디자인 7조', 'Orbit', '팀플 통합 협업 플랫폼', 'DEV', ?, substr(md5(random()::text), 1, 10)) returning id""",
                    Long.class, ids[0]);
            for (int i = 0; i < ids.length; i++) {
                jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, ?)",
                        teamId, ids[i], i == 0 ? "LEADER" : "MEMBER");
            }
        } else {
            teamId = existing.getFirst();
        }
        return Map.of("teamId", teamId, "userIds", ids);
    }
}

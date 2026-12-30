package com.orbit.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.ai.AiRepository;
import com.orbit.calendar.CalendarRepository;
import com.orbit.chat.ChatJdbc;
import com.orbit.chat.ChatService;
import com.orbit.cloud.CloudService;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.TeamLookup;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.contribution.ContributionRepository;
import com.orbit.dashboard.DashboardRepository;
import com.orbit.notice.NoticeService;
import com.orbit.notification.TaskAlertRepository;
import com.orbit.overview.OverviewRepository;
import com.orbit.report.ReportRepository;
import com.orbit.task.TaskDetailRepository;
import com.orbit.task.TaskRepository;
import com.orbit.trip.PlaceRepository;
import com.orbit.vote.VoteService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 프로젝트별 프로필(V70)을 진짜 DB 로 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class TeamProfileDbTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @Autowired StorageService storage;
    @Autowired TeamLookup teamLookup;
    @Autowired TeamMemberService memberService;
    @Autowired TeamService teamService;
    @Autowired TeamRepository teamRepository;
    @Autowired ChatJdbc chatJdbc;
    @Autowired ChatService chatService;
    @Autowired CloudService cloudService;
    @Autowired NoticeService noticeService;
    @Autowired VoteService voteService;
    @Autowired AiRepository aiRepository;
    @Autowired CalendarRepository calendarRepository;
    @Autowired ContributionRepository contributionRepository;
    @Autowired DashboardRepository dashboardRepository;
    @Autowired TaskAlertRepository taskAlertRepository;
    @Autowired OverviewRepository overviewRepository;
    @Autowired ReportRepository reportRepository;
    @Autowired TaskRepository taskRepository;
    @Autowired TaskDetailRepository taskDetailRepository;
    @Autowired PlaceRepository placeRepository;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private long leader;
    private long member;
    private long team;
    private String leaderToken;
    private String memberToken;

    private record Reply(int status, JsonNode body, MockHttpServletResponse response) {
        JsonNode data() {
            return body.path("data");
        }
    }

    @BeforeEach
    void setUp() {
        leader = user("김팀장", null);
        member = user("박본명", "박별명");
        team = team(leader);
        join(team, member, "MANAGER");
        leaderToken = tokens.issue(leader).value();
        memberToken = tokens.issue(member).value();
    }

    // ------------------------------------------------------------ 도우미

    private long user(String name, String nickname) {
        return jdbc.queryForObject("insert into users (email, name, nickname) values (?, ?, ?) returning id",
                Long.class, "p" + (++sequence) + "@x.com", name, nickname);
    }

    private long team(long owner) {
        long id = jdbc.queryForObject("insert into teams (name, template, slug) values ('팀', 'DEV', ?) returning id",
                Long.class, "pf-" + (++sequence));
        join(id, owner, "LEADER");
        return id;
    }

    private void join(long teamId, long userId, String role) {
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, ?)", teamId, userId, role);
    }

    private Reply send(AbstractMockHttpServletRequestBuilder<?> request, String bearer) throws Exception {
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        }
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        JsonNode body = null;
        if (response.getContentType() != null && response.getContentType().contains("json")) {
            body = json.readTree(response.getContentAsByteArray());
        }
        return new Reply(response.getStatus(), body, response);
    }

    private static String profileUrl(long teamId) {
        return "/api/teams/" + teamId + "/members/me/profile";
    }

    private static String avatarUrl(long teamId) {
        return "/api/teams/" + teamId + "/members/me/avatar";
    }

    private Reply rename(long teamId, String name, String bearer) throws Exception {
        String body = "{\"displayName\":" + (name == null ? "null" : json.writeValueAsString(name)) + "}";
        return send(patch(profileUrl(teamId)).contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8)), bearer);
    }

    private Reply preset(long teamId, String key, String bearer) throws Exception {
        return send(put(avatarUrl(teamId)).contentType(MediaType.APPLICATION_JSON)
                .content(("{\"preset\":\"" + key + "\"}").getBytes(StandardCharsets.UTF_8)), bearer);
    }

    private Reply upload(long teamId, byte[] bytes, String bearer) throws Exception {
        return send(multipart(avatarUrl(teamId))
                .file(new MockMultipartFile("file", "a.bin", "application/octet-stream", bytes)), bearer);
    }

    private static byte[] png() throws Exception {
        var out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", out)).isTrue();
        return out.toByteArray();
    }

    private String keyOf(long teamId, long userId) {
        return jdbc.queryForObject(
                "select avatar_storage_key from team_member_profiles where team_id = ? and user_id = ?",
                String.class, teamId, userId);
    }

    private boolean stored(String key) {
        try {
            return storage.load(key).exists();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private int view(String url) throws Exception {
        return send(get(url), null).status();
    }

    /** 저장해 둔 프로젝트 이름 (화면에는 쓰지 않아요, V91) */
    private String storedName(long teamId, long userId) {
        return jdbc.queryForObject("select display_name from team_member_profiles where team_id = ? and user_id = ?",
                String.class, teamId, userId);
    }

    private String memberName(long teamId, long userId) {
        return jdbc.queryForObject("select member_name(?, ?)", String.class, teamId, userId);
    }

    // ------------------------------------------------------------ DB 함수

    @Test
    void member_name_과_member_avatar_는_프로젝트_값이_있어도_계정_값이에요() {
        jdbc.update("update users set avatar_url = '/avatars/cat.svg' where id = ?", member);
        // 프로필이 없으면 별명 → 이름
        assertThat(memberName(team, member)).isEqualTo("박별명");
        assertThat(memberName(team, leader)).isEqualTo("김팀장");

        jdbc.update("""
                insert into team_member_profiles (team_id, user_id, display_name, avatar_url)
                values (?, ?, '', '')""", team, member);
        assertThat(memberName(team, member)).isEqualTo("박별명");
        assertThat(jdbc.queryForObject("select member_avatar(?, ?)", String.class, team, member))
                .isEqualTo("/avatars/cat.svg");

        jdbc.update("""
                update team_member_profiles set display_name = '프로젝트명', avatar_url = '/avatars/dog.svg'
                 where team_id = ? and user_id = ?""", team, member);
        // 팀마다 다른 프로필은 없앴어요 (V91): 남아 있는 프로젝트 값은 쓰지 않아요
        assertThat(memberName(team, member)).isEqualTo("박별명");
        assertThat(jdbc.queryForObject("select member_avatar(?, ?)", String.class, team, member))
                .isEqualTo("/avatars/cat.svg");

        // 팀원이 아닌 팀에서는 계정 값
        long other = team(leader);
        assertThat(memberName(other, member)).isEqualTo("박별명");
    }

    // ------------------------------------------------------------ 프로필 API

    @Test
    void 표시_이름을_바꾸고_비울_수_있어요() throws Exception {
        Reply saved = rename(team, "  프로\n젝트\t명\u0000  ", memberToken);
        assertThat(saved.status()).isEqualTo(200);
        assertThat(saved.data().path("displayName").asString()).isEqualTo("프로젝트명");
        assertThat(saved.data().path("accountName").asString()).isEqualTo("박별명");
        assertThat(saved.data().path("avatarUrl").isNull()).isTrue();

        for (String blank : new String[] {"   ", "\n\t", "", null}) {
            Reply cleared = rename(team, blank, memberToken);
            assertThat(cleared.status()).isEqualTo(200);
            assertThat(cleared.data().path("displayName").isNull()).isTrue();
        }
        assertThat(memberName(team, member)).isEqualTo("박별명");
    }

    @Test
    void 표시_이름은_코드_포인트로_50자까지예요() throws Exception {
        String fifty = "😀".repeat(50);
        assertThat(rename(team, fifty, memberToken).status()).isEqualTo(200);
        assertThat(storedName(team, member)).isEqualTo(fifty);
        assertThat(rename(team, fifty + "가", memberToken).status()).isEqualTo(400);
        assertThat(storedName(team, member)).isEqualTo(fifty);
    }

    @Test
    void 팀원이_아니면_거절해요() throws Exception {
        String outsider = tokens.issue(user("바깥", null)).value();
        assertThat(send(get(profileUrl(team)), outsider).status()).isEqualTo(403);
        assertThat(rename(team, "몰래", outsider).status()).isEqualTo(403);
        assertThat(preset(team, "cat", outsider).status()).isEqualTo(403);
        assertThat(upload(team, png(), outsider).status()).isEqualTo(403);
        assertThat(send(delete(avatarUrl(team)), outsider).status()).isEqualTo(403);
        assertThat(send(get("/api/teams/" + team + "/avatars"), outsider).status()).isEqualTo(403);
        // 남의 팀
        long other = team(user("남", null));
        assertThat(rename(other, "몰래", memberToken).status()).isEqualTo(403);
        assertThat(send(get(profileUrl(team)), null).status()).isEqualTo(401);
    }

    // ------------------------------------------------------------ 사진

    @Test
    void 사진을_올리고_바꾸고_지워요() throws Exception {
        Reply first = upload(team, png(), memberToken);
        assertThat(first.status()).isEqualTo(200);
        String url = first.data().path("avatarUrl").asString();
        assertThat(url).startsWith("/api/users/avatars/");
        String key = keyOf(team, member);
        assertThat(stored(key)).isTrue();

        Reply shown = send(get(url), null);
        assertThat(shown.status()).isEqualTo(200);
        assertThat(shown.response().getContentType()).isEqualTo("image/png");
        assertThat(shown.response().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(shown.response().getHeader("Content-Security-Policy")).isEqualTo("sandbox");
        assertThat(shown.response().getHeader("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");

        // 바꾸면 예전 사진은 사라져요
        String second = upload(team, png(), memberToken).data().path("avatarUrl").asString();
        assertThat(view(url)).isEqualTo(404);
        assertThat(stored(key)).isFalse();
        String secondKey = keyOf(team, member);

        // 기본 그림
        assertThat(preset(team, "fox", memberToken).data().path("avatarUrl").asString()).isEqualTo("/avatars/fox.svg");
        assertThat(view(second)).isEqualTo(404);
        assertThat(stored(secondKey)).isFalse();
        assertThat(preset(team, "dragon", memberToken).status()).isEqualTo(400);

        // 지우면 계정 사진
        jdbc.update("update users set avatar_url = '/avatars/bear.svg' where id = ?", member);
        Reply removed = send(delete(avatarUrl(team)), memberToken);
        assertThat(removed.data().path("avatarUrl").isNull()).isTrue();
        assertThat(removed.data().path("accountAvatarUrl").asString()).isEqualTo("/avatars/bear.svg");
        assertThat(teamLookup.user(team, member).avatarUrl()).isEqualTo("/avatars/bear.svg");
    }

    @Test
    void 사진_검사와_횟수_제한은_계정_사진과_같아요() throws Exception {
        assertThat(upload(team, new byte[1024 * 1024 + 1], memberToken).status()).isEqualTo(400);
        assertThat(upload(team, "글자".getBytes(StandardCharsets.UTF_8), memberToken).status()).isEqualTo(400);
        byte[] png = png();
        // 위의 두 번도 횟수에 들어가요
        for (int i = 0; i < 18; i++) {
            assertThat(upload(team, png, memberToken).status()).isEqualTo(200);
        }
        Reply blocked = upload(team, png, memberToken);
        assertThat(blocked.status()).isEqualTo(400);
        assertThat(blocked.body().path("error").path("message").asString()).isEqualTo("잠시 뒤에 다시 올려 주세요");
    }

    @Test
    void 팀을_나가도_남고_팀을_지우면_같이_지워져요() throws Exception {
        rename(team, "프로젝트명", memberToken);
        String url = upload(team, png(), memberToken).data().path("avatarUrl").asString();
        String key = keyOf(team, member);

        memberService.leave(team, member, null, null);
        // 저장한 값과 파일은 남지만, 화면에는 계정 이름·사진이 보여요 (V91)
        assertThat(memberName(team, member)).isEqualTo("박별명");
        assertThat(view(url)).isEqualTo(200);
        assertThat(teamLookup.user(team, member).avatarUrl()).isNull();

        // 다시 들어오면 예전 프로필이 그대로
        join(team, member, "MEMBER");
        assertThat(send(get(profileUrl(team)), memberToken).data().path("displayName").asString())
                .isEqualTo("프로젝트명");

        assertThat(teamRepository.storageKeys(team)).contains(key);
        jdbc.update("delete from team_members where team_id = ? and user_id <> ?", team, leader); // 혼자 남은 팀만 지워요
        teamService.delete(team, leader);
        assertThat(jdbc.queryForObject("select count(*) from team_member_profiles where team_id = ?",
                Integer.class, team)).isZero();
        assertThat(view(url)).isEqualTo(404);
        assertThat(stored(key)).isFalse();
    }

    @Test
    void 같은_팀_사진_목록은_계정_사진이고_바깥_주소는_빠져요() throws Exception {
        long github = user("바깥주소", null);
        jdbc.update("update users set avatar_url = 'https://avatars.githubusercontent.com/u/9' where id = ?", github);
        join(team, github, "MEMBER");
        jdbc.update("update users set avatar_url = '/avatars/cat.svg' where id = ?", leader);
        preset(team, "dog", memberToken);
        memberService.leave(team, member, null, null);

        JsonNode list = send(get("/api/teams/" + team + "/avatars"), leaderToken).data();

        Map<Long, String> found = new java.util.HashMap<>();
        list.forEach(e -> found.put(e.path("userId").asLong(), e.path("avatarUrl").asString()));
        // 나간 사람의 프로젝트 사진(dog)은 이제 쓰지 않고, 계정 사진이 없으니 빠져요
        assertThat(found).containsOnly(Map.entry(leader, "/avatars/cat.svg"));
    }

    // ------------------------------------------------------------ 팀원 목록·변동 기록·팀장 넘기기

    @Test
    void 팀원_목록과_변동_기록은_프로젝트_이름을_정해_뒀어도_계정_이름이에요() throws Exception {
        rename(team, "프로젝트명", memberToken);
        assertThat(memberService.members(team, leader)).extracting(TeamMemberDtos.MemberResponse::name)
                .containsExactly("김팀장", "박별명");

        memberService.kick(team, leader, member);

        assertThat(memberService.logs(team, leader).getFirst().targetName()).isEqualTo("박별명");
    }

    @Test
    void 팀장_넘기기_확인_이름은_계정에_보이는_이름이에요() throws Exception {
        rename(team, "프로젝트명", memberToken);
        for (String wrong : List.of("박본명", "프로젝트명")) {
            assertThatThrownBy(() -> memberService.transferLeader(team, leader, member, wrong))
                    .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.LEADER_CONFIRM_MISMATCH);
        }
        memberService.transferLeader(team, leader, member, "박별명");
        memberService.transferLeader(team, member, leader, "김팀장");
        assertThat(teamLookup.isLeader(team, leader)).isTrue();
    }

    // ------------------------------------------------------------ 이름을 읽는 쿼리들

    @Test
    void 여러_화면의_쿼리가_계정_이름을_돌려줘요() throws Exception {
        rename(team, "프로젝트명", memberToken);
        long todo = jdbc.queryForObject("""
                insert into task_columns (team_id, name, position, is_done, stage)
                values (?, '할 일', 0, false, 'TODO') returning id""", Long.class, team);
        long task = jdbc.queryForObject("""
                insert into tasks (team_id, number, column_id, title, assignee_id, due_at, created_by)
                values (?, 1, ?, '카드', ?, now(), ?) returning id""", Long.class, team, todo, member, leader);
        long item = jdbc.queryForObject("""
                insert into task_checklist_items (task_id, title, done, done_by, done_at)
                values (?, '확인', true, ?, now()) returning id""", Long.class, task, member);
        assertThat(item).isPositive();
        long comment = jdbc.queryForObject(
                "insert into task_comments (task_id, author_id, body) values (?, ?, '댓글') returning id",
                Long.class, task, member);
        jdbc.update("insert into task_comment_mentions (comment_id, user_id) values (?, ?)", comment, member);
        jdbc.update("insert into task_comment_reactions (comment_id, user_id, emoji) values (?, ?, '👍')",
                comment, member);
        jdbc.update("insert into task_events (task_id, kind, actor_id, target_user_id) values (?, 'ASSIGNED', ?, ?)",
                task, member, member);
        long room = jdbc.queryForObject(
                "insert into chat_rooms (team_id, type, name) values (?, 'TEAM', '비밀방') returning id", Long.class, team);
        jdbc.update("insert into chat_room_members (room_id, user_id) values (?, ?)", room, member);
        jdbc.update("insert into chat_messages (room_id, sender_id, type, content) values (?, ?, 'TEXT', '안녕')",
                room, member);
        jdbc.update("""
                insert into calendar_events (team_id, title, starts_at, ends_at, created_by)
                values (?, '일정', now(), now(), ?)""", team, member);
        jdbc.update("insert into meetings (team_id, title, scheduled_at, created_by) values (?, '회의', now(), ?)",
                team, member);
        jdbc.update("insert into files (team_id, name, uploaded_by) values (?, '자료.txt', ?)", team, member);
        jdbc.update("""
                insert into trip_places (team_id, source, external_id, kind, name, saved_by)
                values (?, 'KAKAO', '1', 'FOOD', '식당', ?)""", team, member);

        OffsetDateTime from = OffsetDateTime.now().minusDays(1);
        OffsetDateTime to = OffsetDateTime.now().plusDays(1);
        assertThat(teamLookup.members(team).toString()).contains("박별명");
        assertThat(teamRepository.findMembers(team).toString()).contains("박별명");
        assertThat(taskRepository.findTasks(team).toString()).contains("박별명");
        assertThat(taskRepository.findMembers(team).toString()).contains("박별명");
        assertThat(taskRepository.findEvents(team, task).toString()).contains("박별명");
        assertThat(taskDetailRepository.findChecklist(team, task).toString()).contains("박별명");
        assertThat(taskDetailRepository.findComments(team, task, leader).toString())
                .contains("박별명").doesNotContain("프로젝트명");
        assertThat(chatJdbc.roomMembers(room, team).toString()).contains("박별명");
        assertThat(aiRepository.textMessagesAfter(room, 0, 10).toString()).contains("박별명");
        assertThat(calendarRepository.findBetween(team, LocalDate.now().minusDays(1), LocalDate.now().plusDays(1))
                .toString()).contains("박별명").doesNotContain("프로젝트명");
        assertThat(contributionRepository.members(team).toString()).contains("박별명");
        assertThat(contributionRepository.userNames(team, List.of(member))).containsEntry(member, "박별명");
        assertThat(dashboardRepository.countByMember(team).toString()).contains("박별명");
        assertThat(dashboardRepository.findDueSoon(team, 3).toString()).contains("박별명");
        assertThat(taskAlertRepository.findDisplayName(team, member)).isEqualTo("박별명");
        assertThat(overviewRepository.findRecentFiles(team, 5).toString()).contains("박별명");
        assertThat(reportRepository.findDueBetween(team, from, to).toString()).contains("박별명");
        assertThat(reportRepository.memberStats(team, from, to).toString()).contains("박별명");
        assertThat(placeRepository.list(team).toString()).contains("박별명");

        // 나가면서 할 일이 비면 알림에도 프로젝트 이름
        memberService.leave(team, member, null, null);
        assertThat(jdbc.queryForList("select title from notifications where user_id = ?", String.class, leader))
                .anyMatch(t -> t.startsWith("박별명님이 팀을 나가"));
    }

    @Test
    void 파일은_화면에_보이는_올린_사람_이름으로_찾아요() throws Exception {
        rename(team, "프로젝트명", memberToken);
        jdbc.update("insert into files (team_id, name, uploaded_by) values (?, '자료.txt', ?)", team, member);
        jdbc.update("insert into files (team_id, name, uploaded_by) values (?, '회의록.txt', ?)", team, leader);

        assertThat(cloudService.list(team, leader, null, "프로젝트", null)).isEmpty();
        assertThat(cloudService.list(team, leader, null, "박별명", null))
                .extracting(f -> f.name()).containsExactly("자료.txt");
        assertThat(cloudService.list(team, leader, null, "회의", null))
                .extracting(f -> f.name()).containsExactly("회의록.txt");
    }

    @Test
    void 나간_사람의_지난_글도_계정_이름이에요() throws Exception {
        rename(team, "프로젝트명", memberToken);
        long room = jdbc.queryForObject(
                "insert into chat_rooms (team_id, type, name) values (?, 'TEAM', '방') returning id", Long.class, team);
        long original = jdbc.queryForObject("""
                insert into chat_messages (room_id, sender_id, type, content)
                values (?, ?, 'TEXT', '원글') returning id""", Long.class, room, member);
        jdbc.update("""
                insert into chat_messages (room_id, sender_id, type, content, reply_to_id)
                values (?, ?, 'TEXT', '답장', ?)""", room, leader, original);
        long voteMessage = jdbc.queryForObject("""
                insert into chat_messages (room_id, sender_id, type, content)
                values (?, ?, 'VOTE', '투표') returning id""", Long.class, room, member);
        long vote = jdbc.queryForObject(
                "insert into votes (message_id, title, created_by) values (?, '투표', ?) returning id",
                Long.class, voteMessage, member);
        jdbc.update("insert into files (team_id, name, uploaded_by) values (?, '자료.txt', ?)", team, member);
        jdbc.update("insert into team_notices (team_id, author_id, title) values (?, ?, '공지')", team, member);

        memberService.leave(team, member, null, null);

        var messages = chatService.messages(room, leader, null, 50);
        assertThat(messages.getFirst().sender().name()).isEqualTo("박별명");
        assertThat(messages.get(1).reply().toString()).contains("박별명");
        assertThat(voteService.get(vote, leader).createdBy().name()).isEqualTo("박별명");
        assertThat(cloudService.list(team, leader, null, null, null).getFirst().uploadedBy().name())
                .isEqualTo("박별명");
        assertThat(noticeService.list(team, leader).toString()).contains("박별명");
    }

    // ------------------------------------------------------------ 경계: 팀 밖은 계정 프로필

    @Test
    void DM_과_내_정보는_계정_이름과_사진이에요() throws Exception {
        rename(team, "프로젝트명", memberToken);
        preset(team, "dog", memberToken);

        JsonNode me = send(get("/api/users/me"), memberToken).data();
        assertThat(me.path("displayName").asString()).isEqualTo("박별명");
        assertThat(me.path("avatarUrl").isNull()).isTrue();
        JsonNode dm = send(get("/api/dm/with/" + member + "?teamId=" + team), leaderToken).data();
        assertThat(dm.path("peer").path("name").asString()).isEqualTo("박별명");
        assertThat(send(get("/api/users/me/avatars"), leaderToken).data().toString()).doesNotContain("dog.svg");
    }

    @Test
    void 팀을_지울_때_1대1_대화로_보낸_파일도_지울_목록에_들어가요() {
        long thread = jdbc.queryForObject(
                "insert into dm_threads (user_low_id, user_high_id, team_id) values (?, ?, ?) returning id", Long.class,
                Math.min(leader, member), Math.max(leader, member), team);
        jdbc.update("""
                insert into dm_messages (thread_id, sender_id, file_key, file_name, file_mime, file_size, file_kind)
                values (?, ?, 'dm-key', 'a.txt', 'text/plain', 1, 'FILE')""", thread, leader);
        jdbc.update("insert into dm_messages (thread_id, sender_id, body) values (?, ?, '안녕')", thread, leader);
        assertThat(teamRepository.storageKeys(team)).containsOnlyOnce("dm-key").doesNotContainNull();
    }
}

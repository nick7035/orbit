package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 팀 클라우드 즐겨찾기 (V47): 사람마다 따로, 휴지통 파일은 목록에서 빠지고, 팀원이 아니면 못 써요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_fav" DB 를 새로 만들어 써요 (돌릴 때마다 지우고 다시 만들어요).
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class CloudFavoritesDbTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        String name = base.substring(base.lastIndexOf('/') + 1) + "_fav";
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + name + " with (force)");
            statement.execute("create database " + name);
        }
        registry.add("spring.datasource.url", () -> base.substring(0, base.lastIndexOf('/') + 1) + name);
    }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens jwt;

    private final JsonMapper json = JsonMapper.builder().build();
    private long me;
    private long mate;
    private long outsider;
    private long team;
    private long a;
    private long b;

    private record Reply(int status, JsonNode body) {
    }

    private Reply call(MockHttpServletRequestBuilder request, long userId) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(userId).value());
        var response = mvc.perform(request).andReturn().getResponse();
        byte[] body = response.getContentAsByteArray();
        return new Reply(response.getStatus(), body.length == 0 ? null : json.readTree(body));
    }

    private List<String> favoriteNames(long userId) throws Exception {
        Reply r = call(get("/api/teams/" + team + "/favorites"), userId);
        assertThat(r.status()).isEqualTo(200);
        List<String> names = new ArrayList<>();
        r.body().forEach(f -> names.add(f.path("name").asString()));
        return names;
    }

    private long user(String email) {
        return jdbc.queryForObject("insert into users (email, name) values (?, '이름') returning id", Long.class, email);
    }

    private long file(String name) {
        return jdbc.queryForObject("insert into files (team_id, name) values (?, ?) returning id", Long.class, team, name);
    }

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, teams restart identity cascade");
        me = user("me@x.com");
        mate = user("mate@x.com");
        outsider = user("out@x.com");
        team = jdbc.queryForObject("insert into teams (name, template) values ('팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER'), (?, ?, 'MEMBER')", team, me, team, mate);
        a = file("가.md");
        b = file("나.md");
    }

    @Test
    void 즐겨찾기는_사람마다_따로이고_최근에_넣은_것부터_보여요() throws Exception {
        assertThat(call(put("/api/files/" + a + "/favorite"), me).status()).isEqualTo(204);
        assertThat(call(put("/api/files/" + b + "/favorite"), me).status()).isEqualTo(204);
        assertThat(call(put("/api/files/" + b + "/favorite"), me).status()).isEqualTo(204); // 두 번 넣어도 하나
        jdbc.update("update cloud_favorites set created_at = now() - interval '1 hour' where file_id = ?", a);

        assertThat(favoriteNames(me)).containsExactly("나.md", "가.md");
        assertThat(favoriteNames(mate)).isEmpty();

        assertThat(call(delete("/api/files/" + b + "/favorite"), me).status()).isEqualTo(204);
        assertThat(call(delete("/api/files/" + b + "/favorite"), me).status()).isEqualTo(204); // 이미 빠져 있어도 괜찮아요
        assertThat(favoriteNames(me)).containsExactly("가.md");
    }

    @Test
    void 휴지통에_있는_파일은_목록에서_빠지고_새로_넣을_수_없어요() throws Exception {
        call(put("/api/files/" + a + "/favorite"), me);
        jdbc.update("update files set deleted_at = now() where id = ?", a);

        assertThat(favoriteNames(me)).isEmpty();
        assertThat(call(put("/api/files/" + b + "/favorite"), me).status()).isEqualTo(204);
        jdbc.update("update files set deleted_at = now() where id = ?", b);
        assertThat(call(put("/api/files/" + b + "/favorite"), me).status()).isEqualTo(400);

        jdbc.update("update files set deleted_at = null where id = ?", a); // 복원하면 다시 보여요
        assertThat(favoriteNames(me)).containsExactly("가.md");
    }

    @Test
    void 팀원이_아니면_넣지도_보지도_못해요() throws Exception {
        assertThat(call(put("/api/files/" + a + "/favorite"), outsider).status()).isEqualTo(403);
        assertThat(call(get("/api/teams/" + team + "/favorites"), outsider).status()).isEqualTo(403);
        assertThat(jdbc.queryForObject("select count(*) from cloud_favorites", Integer.class)).isZero();
    }

    @Test
    void 파일을_영구_삭제하면_즐겨찾기도_지워져요() throws Exception {
        call(put("/api/files/" + a + "/favorite"), me);
        call(put("/api/files/" + a + "/favorite"), mate);
        jdbc.update("delete from files where id = ?", a);
        assertThat(jdbc.queryForObject("select count(*) from cloud_favorites", Integer.class)).isZero();
    }
}

package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.DriverManager;
import java.sql.Timestamp;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * V87 까지만 실행해서 역할 표(V88)만 없는 DB: 서버는 켜지고 커뮤니티 API 만 503 이에요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_v89category" DB 를 새로 만들어 쓰고 끝나면 지워요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        // 옛 DB 에는 나중에 생긴 칸(V96 content_hash 등)이 없어서, 켤 때 칸이 다 있는지 보는 검사는 꺼요
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=true", "spring.flyway.target=89", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class CategoryOffDbTest {

    private static String adminUrl;
    private static String dbName;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        int slash = base.lastIndexOf('/');
        int query = base.indexOf('?', slash);
        String prefix = base.substring(0, slash + 1);
        String suffix = query < 0 ? "" : base.substring(query);
        dbName = (query < 0 ? base.substring(slash + 1) : base.substring(slash + 1, query)) + "_v89category";
        adminUrl = base;
        try (var connection = DriverManager.getConnection(base, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + dbName + " with (force)");
            statement.execute("create database " + dbName);
        }
        registry.add("spring.datasource.url", () -> prefix + dbName + suffix);
    }

    @AfterAll
    static void dropDatabase() throws Exception {
        try (var connection = DriverManager.getConnection(adminUrl, "orbit", "orbit");
             var statement = connection.createStatement()) {
            statement.execute("drop database if exists " + dbName + " with (force)");
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired UserTokens tokens;

    private final JsonMapper json = JsonMapper.builder().build();

    private record Reply(int status, JsonNode body) {
    }

    private Reply send(AbstractMockHttpServletRequestBuilder<?> request, String bearer) throws Exception {
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        }
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    @Test
    void 카테고리_칸만_없으면_503이고_V90를_넣으면_옛_글이_채워져요() throws Exception {
        long user = jdbc.queryForObject("insert into users (email, name) values ('category-off@x.com', '이름') returning id",
                Long.class);
        String token = tokens.issue(user).value();
        assertThat(jdbc.queryForObject("select to_regclass('community.recipe_roles') is not null", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("""
                select count(*) = 0 from pg_attribute
                 where attrelid = to_regclass('community.recipes') and attname = 'category' and not attisdropped""",
                Boolean.class)).isTrue();
        for (var request : List.of(get("/api/community/recipes"), get("/api/community/recipes/1"),
                post("/api/community/recipes").contentType(MediaType.APPLICATION_JSON).content("{}"))) {
            Reply reply = send(request, token);
            assertThat(reply.status()).isEqualTo(503);
            assertThat(reply.body().path("error").path("code").asString()).isEqualTo("COMMUNITY_NOT_READY");
        }
        assertThat(send(get("/api/users/me"), token).status()).isEqualTo(200);

        // 시험 글: 번호와 제목이 같은 것(1 · 4) · 번호만 같은 것(2) · 제목만 같은 것(99) · 이미 값이 있는 것은 V90 뒤에 따로
        jdbc.update("insert into community.community_profiles (user_id, nickname) values (?, '채우기')", user);
        Timestamp old = Timestamp.valueOf("2026-01-02 03:04:05");
        insert(1, user, "헤드 싸커 온라인", old);
        insert(2, user, "사기경마 (제목이 바뀜)", old);
        insert(4, user, "달리기 뽑기 어플", old);
        insert(99, user, "라이어스 바", old);

        // 앱과 같은 설정으로, target 없이 V90 까지 적용해요
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").defaultSchema("public")
                .outOfOrder(true).load().migrate();

        assertThat(category(1)).isEqualTo("GAME");
        assertThat(category(2)).isNull();
        assertThat(category(4)).isEqualTo("APP");
        assertThat(category(99)).isNull();
        for (long id : List.of(1L, 2L, 4L, 99L)) {
            assertThat(jdbc.queryForObject("select updated_at = ? from community.recipes where id = ?", Boolean.class,
                    old, id)).as("updated_at " + id).isTrue();
        }
        // 값이 이미 있으면 덮어쓰지 않고, 칸의 값 검사도 살아 있어요
        assertThat(jdbc.update("update community.recipes set category = 'ETC' where id = 99")).isEqualTo(1);
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("update community.recipes set category = 'SPORTS' where id = 99"));
    }

    private void insert(long id, long author, String title, Timestamp at) {
        jdbc.update("""
                insert into community.recipes (id, author_id, title, tools, models, created_at, updated_at)
                overriding system value values (?, ?, ?, array['t'], array['m'], ?, ?)""", id, author, title, at, at);
    }

    /** TableCheck 가 결과를 잠시 기억해서 API 로는 못 봐요. DB 에서 바로 읽어요 */
    private String category(long id) {
        return jdbc.queryForObject("select category from community.recipes where id = ?", String.class, id);
    }
}

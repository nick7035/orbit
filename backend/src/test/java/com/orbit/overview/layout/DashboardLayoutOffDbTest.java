package com.orbit.overview.layout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * V44 를 아직 실행하지 않은 DB: 권한은 똑같이 확인하고, 팀원에게는 available=false 만 줘요.
 * ORBIT_TEST_DB 가 있을 때만 돌아요. 그 DB 옆에 "이름_v44off" DB 를 새로 만들어 써요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        // 옛 DB 에는 나중에 생긴 칸(V96 content_hash 등)이 없어서, 켤 때 칸이 다 있는지 보는 검사는 꺼요
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=true", "spring.flyway.target=43", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class DashboardLayoutOffDbTest {

    private static String adminUrl;
    private static String dbName;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        String base = System.getenv("ORBIT_TEST_DB");
        int slash = base.lastIndexOf('/');
        int query = base.indexOf('?', slash);
        String prefix = base.substring(0, slash + 1);
        String suffix = query < 0 ? "" : base.substring(query);
        dbName = (query < 0 ? base.substring(slash + 1) : base.substring(slash + 1, query)) + "_v44off";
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

    @Autowired DashboardLayoutService service;
    @Autowired JdbcTemplate jdbc;

    private static void fails(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    void V44_전에는_available_false_이고_권한은_똑같이_확인해요() {
        long member = jdbc.queryForObject("insert into users (email, name) values ('m@x.com', '이름') returning id",
                Long.class);
        long other = jdbc.queryForObject("insert into users (email, name) values ('o@x.com', '이름') returning id",
                Long.class);
        long team = jdbc.queryForObject(
                "insert into teams (name, template, slug) values ('팀', 'DEV', 'layout-off-team') returning id",
                Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, member);

        assertThat(service.load(team, member).available()).isFalse();
        assertThat(service.save(team, member, "not even json").available()).isFalse();
        fails(() -> service.load(team, other), ErrorCode.NOT_TEAM_MEMBER);
        fails(() -> service.save(team, other, "{}"), ErrorCode.NOT_TEAM_MEMBER);
        fails(() -> service.load(987_654_321L, member), ErrorCode.TEAM_NOT_FOUND);
    }
}

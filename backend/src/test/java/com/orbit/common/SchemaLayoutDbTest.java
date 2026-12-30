package com.orbit.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 구역(orbit · market · community)이 진짜 DB 에서 설계대로 나뉘었는지 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class SchemaLayoutDbTest {

    private static final List<String> MARKET_TABLES = List.of(
            "market_profiles", "market_images", "market_threads", "market_thread_hidden", "market_messages",
            "market_contract_hidden", "profile_works", "profile_work_files", "profile_work_links", "portfolios",
            "services", "service_packages", "service_options", "service_portfolios",
            "client_requests", "request_attachments", "request_invites", "request_applications", "request_comparisons",
            "request_ai_analyses", "studio_inbox", "quotes",
            "contracts", "contract_documents", "contract_shares", "contract_cancel_requests",
            "milestones", "milestone_submissions", "payments", "settlements", "revenue_shares",
            "withdrawal_accounts", "withdrawals", "disputes", "reviews");

    /** 확장 프로그램이 만든 것은 빼요 */
    private static final String NOT_EXTENSION =
            " and not exists (select 1 from pg_depend d where d.objid = %s.oid and d.deptype = 'e')";

    @Autowired JdbcTemplate jdbc;

    @Test
    void public_에는_실행_기록_표만_남아요() {
        List<String> left = jdbc.queryForList(
                "select c.relname::text from pg_class c where c.relnamespace = 'public'::regnamespace"
                        + " and c.relkind in ('r', 'p', 'v', 'm', 'f', 'S') and c.relname <> 'flyway_schema_history'"
                        + NOT_EXTENSION.formatted("c")
                        + " union all select p.proname::text from pg_proc p where p.pronamespace = 'public'::regnamespace"
                        + NOT_EXTENSION.formatted("p"), String.class);
        assertThat(left).isEmpty();
        assertThat(exists("public.flyway_schema_history")).isTrue();
    }

    @Test
    void 구역끼리_같은_이름의_표나_뷰가_없어요() {
        List<String> twice = jdbc.queryForList("""
                select c.relname::text from pg_class c join pg_namespace n on n.oid = c.relnamespace
                 where n.nspname in ('orbit', 'market', 'community') and c.relkind in ('r', 'p', 'v', 'm', 'f')
                 group by c.relname having count(*) > 1
                """, String.class);
        assertThat(twice).isEmpty();
    }

    @Test
    void 외래_키는_market_community_에서_orbit_쪽으로만_가요() {
        assertThat(foreignKeys("orbit", "market")).isZero();
        assertThat(foreignKeys("orbit", "community")).isZero();
        assertThat(foreignKeys("market", "community")).isZero();
        assertThat(foreignKeys("community", "market")).isZero();
        assertThat(foreignKeys("market", "orbit")).isPositive(); // 위의 0 이 조회가 틀려서가 아닌지
    }

    @Test
    void 마켓_표와_뷰는_market_에_함수는_orbit_에_있어요() {
        assertThat(MARKET_TABLES).hasSize(35);
        assertThat(jdbc.queryForList("select tablename::text from pg_tables where schemaname = 'market'", String.class))
                .containsAll(MARKET_TABLES);
        assertThat(jdbc.queryForList("select viewname::text from pg_views where schemaname = 'market'", String.class))
                .contains("market_profile_stats");
        assertThat(jdbc.queryForList("""
                select p.proname::text from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                 where n.nspname = 'orbit'
                """, String.class)).contains("member_name", "member_avatar", "task_columns_fill_stage");
    }

    @Test
    void 커뮤니티_표_10개는_community_에_있어요() {
        assertThat(jdbc.queryForList("select tablename::text from pg_tables where schemaname = 'community'", String.class))
                .contains("community_profiles", "recipes", "recipe_prompts", "recipe_setups", "recipe_images",
                        "recipe_likes", "recipe_saves", "recipe_comments", "recipe_reports", "recipe_setup_reviews", "recipe_roles",
                        "recipe_results", "recipe_result_images", "member_follows");
    }

    @Test
    void 앱_연결은_설정한_순서로_표를_찾아요() {
        String path = jdbc.queryForObject("show search_path", String.class);
        assertThat(path.replace(" ", "")).isEqualTo("orbit,market,community,public");
        // DB 의 기본값이 아니라 application.yml 의 currentSchema 가 정한 것인지
        assertThat(jdbc.queryForObject("select source from pg_settings where name = 'search_path'", String.class))
                .isIn("client", "session");
        assertThat(jdbc.queryForObject("select count(*) from users", Long.class)).isNotNull();
        assertThat(jdbc.queryForObject("select count(*) from market_profiles", Long.class)).isNotNull();
    }

    @Test
    void 찾는_순서가_public_뿐이어도_이름과_사진_함수는_돼요() throws SQLException {
        long user = jdbc.queryForObject(
                "insert into users (email, name, nickname, avatar_url) values (?, '김본명', '김별명', '/avatars/cat.svg') returning id",
                Long.class, "layout-" + UUID.randomUUID() + "@x.com");
        long team = jdbc.queryForObject("insert into teams (name, template, slug) values ('팀', 'DEV', ?) returning id",
                Long.class, "ly-" + UUID.randomUUID().toString().substring(0, 8));
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, user);

        // 풀의 연결을 바꾸지 않게 따로 연결해요
        String url = System.getenv("ORBIT_TEST_DB");
        try (Connection db = DriverManager.getConnection(url, "orbit", "orbit")) {
            try (Statement st = db.createStatement()) {
                st.execute("set search_path = public");
            }
            try (PreparedStatement q = db.prepareStatement("select orbit.member_name(?, ?), orbit.member_avatar(?, ?)")) {
                q.setLong(1, team);
                q.setLong(2, user);
                q.setLong(3, team);
                q.setLong(4, user);
                try (ResultSet rs = q.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo("김별명");
                    assertThat(rs.getString(2)).isEqualTo("/avatars/cat.svg");
                }
            }
        }
    }

    private boolean exists(String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, name));
    }

    private int foreignKeys(String from, String to) {
        return jdbc.queryForObject("""
                select count(*)::int from pg_constraint k
                  join pg_class a on a.oid = k.conrelid
                  join pg_class b on b.oid = k.confrelid
                 where k.contype = 'f' and a.relnamespace::regnamespace::text = ?
                   and b.relnamespace::regnamespace::text = ?
                """, Integer.class, from, to);
    }
}

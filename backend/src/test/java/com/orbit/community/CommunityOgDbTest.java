package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 링크 미리보기 HTML 을 진짜 DB 로 확인해요. ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false",
        "orbit.community.anon-per-minute=0", "orbit.public-url=https://orbit.example"
})
class CommunityOgDbTest {

    private static final String ORIGIN = "https://orbit.example";
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;

    private MockHttpServletResponse og(String path, String accept) throws Exception {
        var request = get(path);
        if (accept != null) {
            request.header("Accept", accept);
        }
        return MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
    }

    private static String body(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private long author(String nickname) {
        long n = ++sequence;
        long id = jdbc.queryForObject("insert into users (email, name, nickname) values (?, '이름', ?) returning id",
                Long.class, "og-" + n + "@x.com", "n" + n);
        jdbc.update("insert into community.community_profiles (user_id, nickname) values (?, ?)", id, nickname + n);
        return id;
    }

    private long recipe(long authorId, String title) {
        return jdbc.queryForObject("insert into community.recipes (author_id, title, tools, models) "
                + "values (?, ?, array['Claude Code'], array['Sonnet 5.5']) returning id", Long.class, authorId, title);
    }

    private void prompts(long recipeId, int count) {
        for (int i = 1; i <= count; i++) {
            jdbc.update("insert into community.recipe_prompts (recipe_id, position, body) values (?, ?, 'p')", recipeId, i);
        }
    }

    private String image(long recipeId, long uploader, int position) {
        String token = java.util.UUID.randomUUID().toString().replace("-", "");
        jdbc.update("insert into community.recipe_images (token, recipe_id, position, uploaded_by, storage_key, "
                + "mime_type, size_bytes) values (?, ?, ?, ?, 'k', 'image/png', 1)", token, recipeId, position, uploader);
        return token;
    }

    @Test
    void 사진_있는_레시피는_첫_사진과_article() throws Exception {
        long a = author("nick");
        long id = recipe(a, "나의 첫 앱");
        prompts(id, 5);
        image(id, a, 2);
        String first = image(id, a, 1);
        MockHttpServletResponse response = og("/api/community/og/recipes/" + id, null);
        String html = body(response);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(html).contains("<title>나의 첫 앱 · orbit Launchpad</title>")
                .contains("<meta property=\"og:title\" content=\"나의 첫 앱\">")
                .contains("님의 설계도 · Claude Code · Sonnet 5.5 · 프롬프트 5개")
                .contains("<meta property=\"og:type\" content=\"article\">")
                .contains("<meta property=\"og:url\" content=\"" + ORIGIN + "/community/blueprint/" + id + "\">")
                .contains("<meta property=\"og:image\" content=\"" + ORIGIN + "/api/community/images/" + first + "\">")
                .doesNotContain("og:image:width").doesNotContain("noindex");
        assertThat(response.getHeader("Cache-Control")).contains("max-age=300").contains("public");
    }

    @Test
    void 사진_없으면_기본_그림과_크기() throws Exception {
        long id = recipe(author("nick"), "사진 없음");
        String html = body(og("/api/community/og/recipes/" + id, null));
        assertThat(html).contains("<meta property=\"og:image\" content=\"" + ORIGIN + "/og/community.png\">")
                .contains("og:image:width\" content=\"1200\"").contains("og:image:height\" content=\"630\"");
    }

    @Test
    void 프롬프트_0개면_설명에서_빠져요() throws Exception {
        long id = recipe(author("nick"), "빈 목록");
        prompts(id, 2);
        jdbc.update("delete from community.recipe_prompts where recipe_id = ?", id);
        String html = body(og("/api/community/og/recipes/" + id, null));
        assertThat(html).contains("Claude Code · Sonnet 5.5\"").doesNotContain("프롬프트");
    }

    @Test
    void 제목의_따옴표와_태그는_이스케이프() throws Exception {
        long id = recipe(author("nick"), "\"><script>alert(1)</script> & 줄\n바꿈");
        String html = body(og("/api/community/og/recipes/" + id, null));
        assertThat(html).doesNotContain("<script>alert").contains("&quot;&gt;&lt;script&gt;")
                .contains("&amp; 줄 바꿈");
    }

    private void assertMissing(MockHttpServletResponse response, String secret) throws Exception {
        String html = body(response);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(html).contains("<meta name=\"robots\" content=\"noindex\">")
                .contains("<meta property=\"og:url\" content=\"" + ORIGIN + "/community\">")
                .contains("<link rel=\"canonical\" href=\"" + ORIGIN + "/community\">")
                .contains("<meta property=\"og:title\" content=\"orbit Launchpad\">")
                .contains("/og/community.png");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        if (secret != null) {
            assertThat(html).doesNotContain(secret);
        }
    }

    @Test
    void 숨김_삭제_없는_번호는_모두_없는_글() throws Exception {
        long a = author("nick");
        long hidden = recipe(a, "숨긴-비밀-제목");
        jdbc.update("update community.recipes set hidden_at = now() where id = ?", hidden);
        assertMissing(og("/api/community/og/recipes/" + hidden, null), "숨긴-비밀-제목");

        long deleted = recipe(a, "지운-비밀-제목");
        jdbc.update("delete from community.recipes where id = ?", deleted);
        assertMissing(og("/api/community/og/recipes/" + deleted, null), "지운-비밀-제목");

        for (String id : new String[] {"999999999", "0", "-5", "abc", "99999999999999999999"}) {
            assertMissing(og("/api/community/og/recipes/" + id, null), null);
        }
    }

    @Test
    void Accept_가_json_이어도_HTML() throws Exception {
        long id = recipe(author("nick"), "accept");
        for (String accept : new String[] {"application/json", "image/png", "text/plain"}) {
            MockHttpServletResponse response = og("/api/community/og/recipes/" + id, accept);
            assertThat(response.getStatus()).as(accept).isEqualTo(200);
            assertThat(response.getContentType()).startsWith("text/html");
            assertThat(body(response)).contains("og:title");
        }
    }

    @Test
    void 첫_화면() throws Exception {
        MockHttpServletResponse response = og("/api/community/og", null);
        String html = body(response);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(html).contains("og:type\" content=\"website\"")
                .contains("<meta property=\"og:url\" content=\"" + ORIGIN + "/community\">")
                .contains("설계도로 나누는 곳").doesNotContain("noindex");
        assertThat(response.getHeader("Cache-Control")).contains("max-age=300");
    }

    @Test
    void 응답_헤더() throws Exception {
        long id = recipe(author("nick"), "헤더");
        MockHttpServletResponse response = og("/api/community/og/recipes/" + id, null);
        assertThat(response.getContentType()).isEqualTo("text/html;charset=UTF-8");
        assertThat(response.getHeader("Content-Security-Policy"))
                .isEqualTo("default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("Vary")).contains("User-Agent");
    }
}

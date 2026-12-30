package com.orbit.user.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.TeamLookup;
import com.orbit.common.auth.UserTokens;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 프로필 사진 올리기·지우기·기본 이미지를 진짜 DB 로 확인해요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false"
})
class UserAvatarDbTest {

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserTokens tokens;
    @MockitoSpyBean StorageService storage;
    @Autowired TeamLookup teamLookup;
    @MockitoSpyBean UserAvatarRepository avatarRepository;

    private final JsonMapper json = JsonMapper.builder().build();
    private static int sequence = (int) (System.currentTimeMillis() % 1_000_000);

    private long userId;
    private String token;

    private record Reply(int status, JsonNode body, byte[] raw, MockHttpServletResponse response) {
        JsonNode data() {
            return body.path("data");
        }
    }

    private long user() {
        return jdbc.queryForObject("insert into users (email, name) values (?, '이름') returning id",
                Long.class, "a" + (++sequence) + "@x.com");
    }

    @BeforeEach
    void setUp() {
        userId = user();
        token = tokens.issue(userId).value();
    }

    // ------------------------------------------------------------ 도우미

    private Reply send(AbstractMockHttpServletRequestBuilder<?> request, String bearer) throws Exception {
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        }
        var response = MockMvcBuilders.webAppContextSetup(context).build().perform(request).andReturn().getResponse();
        byte[] raw = response.getContentAsByteArray();
        JsonNode body = null;
        if (response.getContentType() != null && response.getContentType().contains("json")) {
            body = json.readTree(raw);
        }
        return new Reply(response.getStatus(), body, raw, response);
    }

    private Reply upload(byte[] bytes, String bearer) throws Exception {
        return send(multipart("/api/users/me/avatar").file(new MockMultipartFile("file", "a.bin", "application/octet-stream", bytes)),
                bearer);
    }

    private Reply preset(String key, String bearer) throws Exception {
        String body = "{\"preset\":" + (key == null ? "null" : json.writeValueAsString(key)) + "}";
        return send(put("/api/users/me/avatar").contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8)), bearer);
    }

    private Reply me() throws Exception {
        return send(get("/api/users/me"), token);
    }

    private static byte[] image(String format, int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(img, format, out)).isTrue();
        return out.toByteArray();
    }

    /** 진짜로 풀 수는 없지만 머리(RIFF/VP8X)와 크기만 맞춘 WEBP */
    private static byte[] webp(int w, int h) {
        byte[] b = new byte[30];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, b, 0, 4);
        b[4] = 22;
        System.arraycopy("WEBPVP8X".getBytes(StandardCharsets.US_ASCII), 0, b, 8, 8);
        b[16] = 10;
        int x = w - 1;
        int y = h - 1;
        b[24] = (byte) x;
        b[25] = (byte) (x >> 8);
        b[26] = (byte) (x >> 16);
        b[27] = (byte) y;
        b[28] = (byte) (y >> 8);
        b[29] = (byte) (y >> 16);
        return b;
    }

    private static byte[] riff(String chunk, int length) {
        byte[] b = new byte[length];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, b, 0, 4);
        System.arraycopy(("WEBP" + chunk).getBytes(StandardCharsets.US_ASCII), 0, b, 8, 8);
        return b;
    }

    /** VP8 (손실) 머리 */
    private static byte[] webpLossy(int w, int h) {
        byte[] b = riff("VP8 ", 30);
        b[23] = (byte) 0x9D;
        b[24] = 0x01;
        b[25] = 0x2A;
        b[26] = (byte) w;
        b[27] = (byte) (w >> 8);
        b[28] = (byte) h;
        b[29] = (byte) (h >> 8);
        return b;
    }

    /** VP8L (무손실) 머리 */
    private static byte[] webpLossless(int w, int h) {
        byte[] b = riff("VP8L", 30);
        b[20] = 0x2F;
        int bits = (w - 1) | (h - 1) << 14;
        b[21] = (byte) bits;
        b[22] = (byte) (bits >> 8);
        b[23] = (byte) (bits >> 16);
        b[24] = (byte) (bits >> 24);
        return b;
    }

    private static String tokenOf(String url) {
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private int rows(long id) {
        return jdbc.queryForObject("select count(*) from user_avatars where user_id = ?", Integer.class, id);
    }

    private String keyOf(String token) {
        return jdbc.queryForObject("select storage_key from user_avatars where token = ?", String.class, token);
    }

    private boolean stored(String key) {
        try {
            return storage.load(key).exists();
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------ 테스트

    @Test
    void 사진을_올리면_로그인_없이_볼_수_있어요() throws Exception {
        String[][] kinds = {{"png", "image/png"}, {"jpg", "image/jpeg"}, {"webp", "image/webp"}};
        for (String[] kind : kinds) {
            byte[] bytes = "webp".equals(kind[0]) ? webp(256, 256) : image(kind[0], 64, 64);
            Reply saved = upload(bytes, token);
            assertThat(saved.status()).as(kind[0]).isEqualTo(200);
            String url = saved.data().path("avatarUrl").asString();
            assertThat(url).matches("/api/users/avatars/[0-9a-f]{32}");
            assertThat(me().data().path("avatarUrl").asString()).isEqualTo(url);

            Reply shown = send(get(url), null);
            assertThat(shown.status()).isEqualTo(200);
            assertThat(shown.raw()).isEqualTo(bytes);
            var res = shown.response();
            assertThat(res.getContentType()).isEqualTo(kind[1]);
            assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
            assertThat(res.getHeader("Content-Security-Policy")).isEqualTo("sandbox");
            assertThat(res.getHeader("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
            assertThat(res.getHeader("Cache-Control")).contains("private").contains("max-age=86400").doesNotContain("public");
        }
    }

    @Test
    void 다시_올리면_옛_사진은_지워져요() throws Exception {
        Reply first = upload(image("png", 32, 32), token);
        String oldToken = tokenOf(first.data().path("avatarUrl").asString());
        String oldKey = keyOf(oldToken);
        assertThat(stored(oldKey)).isTrue();

        Reply second = upload(image("jpg", 32, 32), token);
        assertThat(second.status()).isEqualTo(200);

        assertThat(send(get("/api/users/avatars/" + oldToken), null).status()).isEqualTo(404);
        assertThat(rows(userId)).isEqualTo(1);
        assertThat(stored(oldKey)).isFalse();
    }

    @Test
    void 기본_이미지로_바꾸면_올린_사진은_지워져요() throws Exception {
        String uploaded = tokenOf(upload(image("png", 32, 32), token).data().path("avatarUrl").asString());
        String key = keyOf(uploaded);

        Reply reply = preset("cat", token);
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.data().path("avatarUrl").asString()).isEqualTo("/avatars/cat.svg");
        assertThat(reply.data().path("hasPassword").isBoolean()).isTrue();
        assertThat(send(get("/api/users/avatars/" + uploaded), null).status()).isEqualTo(404);
        assertThat(rows(userId)).isZero();
        assertThat(stored(key)).isFalse();

        for (String bad : new String[] {"CAT", " cat", "cat ", "dog.png", "", null}) {
            assertThat(preset(bad, token).status()).as(String.valueOf(bad)).isEqualTo(400);
        }
        assertThat(me().data().path("avatarUrl").asString()).isEqualTo("/avatars/cat.svg");
    }

    @Test
    void 지우면_이름_첫_글자로_돌아가요() throws Exception {
        String oldToken = tokenOf(upload(image("png", 32, 32), token).data().path("avatarUrl").asString());
        String oldKey = keyOf(oldToken);
        assertThat(stored(oldKey)).isTrue();

        Reply reply = send(delete("/api/users/me/avatar"), token);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.data().path("avatarUrl").isNull()).isTrue();
        assertThat(me().data().path("avatarUrl").isNull()).isTrue();
        assertThat(rows(userId)).isZero();
        assertThat(send(get("/api/users/avatars/" + oldToken), null).status()).isEqualTo(404);
        assertThat(stored(oldKey)).isFalse();
    }

    @Test
    void 사진이_아니거나_너무_크면_400() throws Exception {
        byte[] huge = image("png", 8, 8);
        byte[] wide = huge.clone();
        wide[18] = 0x20; // IHDR 가로 4바이트(16~19)가 0x00002000 = 8192
        byte[] big = new byte[1024 * 1024 + 1];
        System.arraycopy(image("png", 8, 8), 0, big, 0, 40);

        Map<String, byte[]> bad = new java.util.LinkedHashMap<>();
        bad.put("글자 파일", "hello".getBytes(StandardCharsets.UTF_8));
        bad.put("GIF", "GIF89a\u0001\u0000\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1));
        bad.put("SVG", "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>1</script></svg>".getBytes(StandardCharsets.UTF_8));
        bad.put("1MB 넘음", big);
        bad.put("가로 4096 넘음", wide);
        bad.put("세로 4096 넘는 WEBP", webp(100, 5000));
        bad.put("빈 파일", new byte[0]);
        for (var e : bad.entrySet()) {
            assertThat(upload(e.getValue(), token).status()).as(e.getKey()).isEqualTo(400);
        }
        // file 파트가 아예 없음
        assertThat(send(multipart("/api/users/me/avatar").file(new MockMultipartFile("other", "a.png", "image/png",
                image("png", 8, 8))), token).status()).isEqualTo(400);
        // 파일 형식이 아님
        assertThat(send(post("/api/users/me/avatar").contentType(MediaType.APPLICATION_JSON).content("{}"), token).status())
                .isEqualTo(415);
        assertThat(rows(userId)).isZero();
        assertThat(me().data().path("avatarUrl").isNull()).isTrue();
    }

    @Test
    void 응답의_인증_정보는_내_정보와_같아요() throws Exception {
        JsonNode before = me().data();
        JsonNode after = upload(image("png", 16, 16), token).data();

        assertThat(after.path("emailVerified")).isEqualTo(before.path("emailVerified"));
        assertThat(after.path("hasPassword")).isEqualTo(before.path("hasPassword"));
        assertThat(after.path("email")).isEqualTo(before.path("email"));
    }

    @Test
    void 같은_팀_사진만_모아_보여요() throws Exception {
        long mate = user();
        long stranger = user();
        long github = user();
        long team = jdbc.queryForObject(
                "insert into teams (name, template, slug) values ('팀', 'DEV', ?) returning id", Long.class, "av-" + (++sequence));
        long other = jdbc.queryForObject(
                "insert into teams (name, template, slug) values ('딴팀', 'DEV', ?) returning id", Long.class, "av-" + (++sequence));
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, userId);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", team, mate);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", team, github);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", other, stranger);
        String mine = "/avatars/fox.svg";
        String theirs = "/api/users/avatars/" + "a".repeat(32);
        String hidden = "https://avatars.githubusercontent.com/u/1";
        jdbc.update("update users set avatar_url = ? where id = ?", mine, userId);
        jdbc.update("update users set avatar_url = ? where id = ?", theirs, mate);
        jdbc.update("update users set avatar_url = ? where id = ?", "/avatars/dog.svg", stranger);
        jdbc.update("update users set avatar_url = ? where id = ?", hidden, github);

        JsonNode list = send(get("/api/users/me/avatars"), token).data();
        Map<Long, String> byId = new java.util.HashMap<>();
        list.forEach(n -> byId.put(n.path("userId").asLong(), n.path("avatarUrl").asString()));

        assertThat(byId).containsEntry(userId, mine).containsEntry(mate, theirs)
                .doesNotContainKey(stranger).doesNotContainKey(github);
        // DB 값은 그대로, 내보내는 값만 null
        assertThat(jdbc.queryForObject("select avatar_url from users where id = ?", String.class, github)).isEqualTo(hidden);
        JsonNode members = send(get("/api/teams/" + team + "/members"), token).data();
        for (JsonNode m : members) {
            if (m.path("userId").asLong() == github) {
                assertThat(m.path("avatarUrl").isNull()).isTrue();
            }
            if (m.path("userId").asLong() == mate) {
                assertThat(m.path("avatarUrl").asString()).isEqualTo(theirs);
            }
        }

        // 팀이 없어도 나는 나와요
        long solo = user();
        jdbc.update("update users set avatar_url = ? where id = ?", "/avatars/bear.svg", solo);
        JsonNode soloList = send(get("/api/users/me/avatars"), tokens.issue(solo).value()).data();
        assertThat(soloList).hasSize(1);
        assertThat(soloList.get(0).path("userId").asLong()).isEqualTo(solo);
    }

    @Test
    void 외부_주소는_TeamLookup과_가입_신청_응답에서도_null() throws Exception {
        long outsider = user();
        long applicant = user();
        long team = jdbc.queryForObject(
                "insert into teams (name, template, slug) values ('팀', 'DEV', ?) returning id", Long.class, "av-" + (++sequence));
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, userId);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'MEMBER')", team, outsider);
        jdbc.update("insert into team_join_requests (team_id, user_id) values (?, ?)", team, applicant);
        String github = "https://avatars.githubusercontent.com/u/9";
        jdbc.update("update users set avatar_url = ? where id in (?, ?)", github, outsider, applicant);

        assertThat(teamLookup.user(team, outsider).avatarUrl()).isNull();
        assertThat(teamLookup.members(team)).allSatisfy(m -> assertThat(m.avatarUrl()).isNull());
        JsonNode requests = send(get("/api/teams/" + team + "/join-requests"), token).data();
        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).path("userAvatarUrl").isNull()).isTrue();
        assertThat(jdbc.queryForObject("select avatar_url from users where id = ?", String.class, applicant)).isEqualTo(github);
    }

    @Test
    void 로그인_없이는_401_이상한_주소는_404() throws Exception {
        assertThat(upload(image("png", 8, 8), null).status()).isEqualTo(401);
        assertThat(preset("cat", null).status()).isEqualTo(401);
        assertThat(send(delete("/api/users/me/avatar"), null).status()).isEqualTo(401);
        assertThat(send(get("/api/users/me/avatars"), null).status()).isEqualTo(401);
        assertThat(send(get("/api/users/avatars/" + "0".repeat(32)), null).status()).isEqualTo(404);
        for (String bad : new String[] {"short", "G".repeat(32), "A".repeat(32), "0".repeat(33)}) {
            assertThat(send(get("/api/users/avatars/" + bad), null).status()).as(bad).isEqualTo(404);
        }
    }

    @Test
    void 동시에_두_번_올려도_막히지_않아요() throws Exception {
        byte[] a = image("png", 20, 20);
        byte[] b = image("jpg", 20, 20);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(2);
        try {
            List<Callable<Reply>> jobs = List.of(
                    () -> { ready.countDown(); start.await(); return upload(a, token); },
                    () -> { ready.countDown(); start.await(); return upload(b, token); });
            List<Future<Reply>> done = new ArrayList<>();
            for (var job : jobs) {
                done.add(pool.submit(job));
            }
            ready.await();
            start.countDown(); // 두 스레드가 같이 출발해요
            for (var f : done) {
                assertThat(f.get().status()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(rows(userId)).isEqualTo(1);
        String rowToken = jdbc.queryForObject("select token from user_avatars where user_id = ?", String.class, userId);
        assertThat(me().data().path("avatarUrl").asString()).isEqualTo("/api/users/avatars/" + rowToken);
        // 진 쪽(먼저 저장된 쪽)의 저장소 내용은 지워졌어요
        var deleted = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(storage, org.mockito.Mockito.atLeastOnce()).deleteQuietly(deleted.capture());
        String keptKey = keyOf(rowToken);
        assertThat(deleted.getAllValues()).doesNotContain(keptKey);
        assertThat(stored(keptKey)).isTrue();
        assertThat(deleted.getAllValues().stream().filter(k -> !stored(k)).count()).isEqualTo(deleted.getAllValues().size());
    }

    @Test
    void 실제_브라우저가_만드는_WEBP_머리도_올라가요() throws Exception {
        assertThat(upload(webpLossy(200, 100), token).status()).isEqualTo(200);
        assertThat(upload(webpLossless(200, 100), token).status()).isEqualTo(200);
        // 움직이는 WEBP 는 받지 않아요
        byte[] animated = webp(64, 64);
        animated[20] = 0x02;
        assertThat(upload(animated, token).status()).isEqualTo(400);
    }

    @Test
    void 스무_번_넘게_올리면_잠시_기다리라고_해요() throws Exception {
        byte[] png = image("png", 8, 8);
        for (int i = 0; i < 20; i++) {
            assertThat(upload(png, token).status()).as("올리기 " + (i + 1)).isEqualTo(200);
        }

        Reply blocked = upload(png, token);

        assertThat(blocked.status()).isEqualTo(400);
        assertThat(blocked.body().path("error").path("message").asString()).isEqualTo("잠시 뒤에 다시 올려 주세요");
    }

    /**
     * 순차 회귀 확인: 사진을 올린 뒤 이름을 바꿔도 사진 주소가 그대로예요.
     * 두 요청이 동시에 겹치는 경우는 User 의 @DynamicUpdate(고친 칸만 UPDATE)로 막고, 이 테스트는 순서대로 하는 경우만 확인해요.
     */
    @Test
    void 이름을_바꿔도_사진은_그대로예요() throws Exception {
        String url = upload(image("png", 16, 16), token).data().path("avatarUrl").asString();

        Reply renamed = send(patch("/api/users/me").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"새 이름\",\"nickname\":\"\"}".getBytes(StandardCharsets.UTF_8)), token);

        assertThat(renamed.status()).isEqualTo(200);
        assertThat(renamed.data().path("avatarUrl").asString()).isEqualTo(url);
        assertThat(jdbc.queryForObject("select avatar_url from users where id = ?", String.class, userId)).isEqualTo(url);
    }

    @Test
    void 저장하다_실패하면_저장소에_남지_않아요() throws Exception {
        org.mockito.Mockito.doThrow(new IllegalStateException("일부러"))
                .when(avatarRepository).insert(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyLong(),
                        org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyLong());

        Reply reply = upload(image("png", 16, 16), token);

        assertThat(reply.status()).isEqualTo(500);
        // 방금 저장한 파일 내용을 지우라고 불렀고, 실제로 없어요
        var saved = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(storage).deleteQuietly(saved.capture());
        assertThat(stored(saved.getValue())).isFalse();
        assertThat(rows(userId)).isZero();
        assertThat(me().data().path("avatarUrl").isNull()).isTrue();
    }
}

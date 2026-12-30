package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import com.orbit.cloud.dto.CloudDtos.UploadResult;

/**
 * 채팅에 첨부한 파일은 제목이 아니라 내용으로 같은 파일인지 봐요.
 * ORBIT_TEST_DB(지워도 되는 localhost DB)가 있을 때만 돌아요.
 */
@EnabledIfEnvironmentVariable(named = "ORBIT_TEST_DB", matches = "jdbc:postgresql://localhost.*")
@SpringBootTest(properties = {
        "spring.datasource.url=${ORBIT_TEST_DB}", "spring.datasource.username=orbit", "spring.datasource.password=orbit",
        "spring.flyway.enabled=true", "spring.mail.username=", "spring.mail.password=",
        "orbit.realtime.relay=false", "orbit.storage.share-local=false", "orbit.storage.local-dir=target/test-uploads",
        "orbit.report.auto-generate=false", "orbit.ai.file-summary.worker=false", "orbit.ai.stt.worker=false"
})
class ChatUploadDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired CloudService cloud;

    private long team;
    private long me;

    @BeforeEach
    void setUp() {
        me = jdbc.queryForObject("insert into users (email, name) values (?, '나') returning id", Long.class,
                UUID.randomUUID() + "@x.com");
        team = jdbc.queryForObject("insert into teams (name, template) values ('팀', 'DEV') returning id", Long.class);
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, 'LEADER')", team, me);
    }

    private static MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "image/png", content.getBytes(StandardCharsets.UTF_8));
    }

    private UploadResult chat(String name, String content) {
        return cloud.uploadFromChat(team, me, null, file(name, content));
    }

    private List<String> names() {
        return jdbc.queryForList("select name from files where team_id = ? and deleted_at is null order by id",
                String.class, team);
    }

    private int versionsOf(long fileId) {
        return jdbc.queryForObject("select count(*) from file_versions where file_id = ?", Integer.class, fileId);
    }

    @Test
    void 내용이_같으면_제목이_달라도_또_올리지_않아요() {
        long first = chat("바다.png", "같은 사진").file().id();

        assertThat(chat("여행사진.png", "같은 사진").file().id()).isEqualTo(first);
        assertThat(chat("바다.png", "같은 사진").file().id()).isEqualTo(first);

        assertThat(names()).containsExactly("바다.png");
        assertThat(versionsOf(first)).isEqualTo(1);
    }

    @Test
    void 제목만_같고_내용이_다르면_덮지_않고_따로_올려요() {
        long first = chat("image.png", "사진 1").file().id();
        UploadResult second = chat("image.png", "사진 2");
        chat("image.png", "사진 3");

        assertThat(second.newVersion()).isFalse();
        assertThat(names()).containsExactly("image.png", "image (2).png", "image (3).png");
        assertThat(versionsOf(first)).isEqualTo(1);
    }

    @Test
    void 해시가_없는_예전_파일과도_내용으로_견줘요() {
        long old = cloud.upload(team, me, null, file("예전.png", "예전 사진")).file().id();
        jdbc.update("update file_versions set content_hash = null where file_id = ?", old);

        assertThat(chat("새 이름.png", "예전 사진").file().id()).isEqualTo(old);
        assertThat(names()).containsExactly("예전.png");
    }

    @Test
    void 휴지통에_있는_파일은_같은_파일로_치지_않아요() {
        long trashed = chat("a.png", "사진").file().id();
        cloud.moveToTrash(trashed, me);

        assertThat(chat("a.png", "사진").file().id()).isNotEqualTo(trashed);
        assertThat(names()).containsExactly("a.png");
    }

    @Test
    void 같은_사진을_한꺼번에_올려도_하나만_남아요() {
        List<CompletableFuture<UploadResult>> jobs = IntStream.range(0, 5)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> chat("동시" + i + ".png", "동시에 올린 사진"))).toList();

        assertThat(jobs.stream().map(j -> j.join().file().id()).distinct()).hasSize(1);
        assertThat(names()).hasSize(1);
    }

    @Test
    void 클라우드에서_직접_올리면_지금처럼_새_버전이_돼요() {
        long first = cloud.upload(team, me, null, file("문서.png", "1")).file().id();
        UploadResult second = cloud.upload(team, me, null, file("문서.png", "2"));

        assertThat(second.newVersion()).isTrue();
        assertThat(second.file().id()).isEqualTo(first);
        assertThat(versionsOf(first)).isEqualTo(2);
    }
}

package com.orbit.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class ZipNamesTest {

    @Test
    void 경로와_예약어를_정리해요() {
        assertThat(ZipNames.clean("/\\:*?\"<>|\n\u007f")).isEqualTo("_".repeat(11));
        for (String name : new String[] {"", ".", "..", " . . "}) {
            assertThat(ZipNames.clean(name)).isEqualTo("_");
        }
        assertThat(ZipNames.clean("CON.a.txt")).isEqualTo("_CON.a.txt");
        assertThat(ZipNames.clean("con .txt")).isEqualTo("_con.txt");
        assertThat(ZipNames.clean("lPt9... ")).isEqualTo("_lPt9");
        assertThat(ZipNames.clean("COM10")).isEqualTo("COM10");
    }

    @Test
    void 확장자와_번호까지_이백오십_바이트에_들어가요() {
        var dir = new ZipNames.Directory("팀", false);
        for (String ch : new String[] {"한", "🚀"}) {
            String name = ch.repeat(255) + ".txt";
            int size = ch.getBytes(StandardCharsets.UTF_8).length;
            assertThat(dir.file(name)).isEqualTo("팀/" + ch.repeat(246 / size) + ".txt");
            assertThat(dir.file(name)).isEqualTo("팀/" + ch.repeat(242 / size) + " (2).txt");
        }
    }

    @Test
    void 파일과_폴더는_대소문자를_구분하지_않고_같이_세요() {
        var dir = new ZipNames.Directory("보통", false);
        assertThat(dir.file(".env")).isEqualTo("보통/.env");
        assertThat(dir.file(".ENV")).isEqualTo("보통/.ENV (2)");
        assertThat(dir.file("Notes.md")).isEqualTo("보통/Notes.md");
        assertThat(dir.child("notes.MD").file("foo")).isEqualTo("보통/notes (2).MD/foo");
        assertThat(dir.file("notes.md")).isEqualTo("보통/notes (3).md");
    }

    @Test
    void 발사_폴더는_두_파일만_맨_위에_둬요() {
        var dir = new ZipNames.Directory("앱", true);
        assertThat(dir.file("시작하기.md")).isEqualTo("앱/시작하기.md");
        assertThat(dir.file("프롬프트.md")).isEqualTo("앱/프롬프트.md");
        assertThat(dir.file("AGENTS.md")).isEqualTo("앱/설정/AGENTS.md");
        assertThat(dir.file("foo")).isEqualTo("앱/설정/foo");
        assertThat(dir.child("foo").file("bar")).isEqualTo("앱/설정/foo (2)/bar");
        assertThat(dir.child("설정").file("x")).isEqualTo("앱/설정/설정/x");
    }
}

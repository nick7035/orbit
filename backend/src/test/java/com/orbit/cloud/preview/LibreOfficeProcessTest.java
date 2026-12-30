package com.orbit.cloud.preview;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** LibreOffice 를 끝내는 것과 설정 폴더 치우기 */
class LibreOfficeProcessTest {

    @TempDir
    Path tmp;

    /** 자식을 하나 두고 오래 기다리는 프로세스 */
    private static Process parentWithChild() throws IOException, InterruptedException {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        List<String> cmd = windows ? List.of("cmd", "/c", "ping -n 60 127.0.0.1 > NUL")
                : List.of("sh", "-c", "sleep 60; true");
        Process p = new ProcessBuilder(cmd).start();
        for (int i = 0; i < 500 && p.descendants().findAny().isEmpty(); i++) {
            Thread.sleep(10);
        }
        return p;
    }

    @Test
    void 자식까지_끝날_때까지_기다려요() throws Exception {
        Process p = parentWithChild();
        List<ProcessHandle> children = p.descendants().toList();
        assertThat(children).isNotEmpty();

        LibreOfficeConverter.kill(p);

        assertThat(p.isAlive()).isFalse();
        assertThat(children).noneMatch(ProcessHandle::isAlive);
    }

    /** 여러 개를 동시에 끝내면 Windows 에서 일찍 돌아오던 문제가 잘 드러나요 */
    @Test
    void 동시에_여러_개를_끝내도_모두_끝난_뒤에_돌아와요() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<Boolean>> alive = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                alive.add(pool.submit(() -> {
                    Process p = parentWithChild();
                    LibreOfficeConverter.kill(p);
                    return p.isAlive();
                }));
            }
            for (Future<Boolean> f : alive) {
                assertThat(f.get()).isFalse();
            }
        }
    }

    @Test
    void 기다리는_중에_인터럽트되면_표시를_되살려요() throws Exception {
        Process p = parentWithChild();
        Thread.currentThread().interrupt();

        LibreOfficeConverter.kill(p);

        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void 설정_폴더_이름에_프로세스_번호가_들어가요() {
        assertThat(LibreOfficeConverter.profileDir().getFileName().toString())
                .startsWith("orbit-soffice-profile-" + ProcessHandle.current().pid() + "-");
    }

    @Test
    void 고른_프로세스의_폴더만_지우고_번호_없는_예전_폴더는_둬요() throws Exception {
        Path dead = Files.createDirectories(tmp.resolve("orbit-soffice-profile-111-doc-preview-1/user"));
        Files.writeString(dead.resolve("a.xcu"), "x");
        Path alive = Files.createDirectories(tmp.resolve("orbit-soffice-profile-222-doc-preview-1"));
        Path old = Files.createDirectories(tmp.resolve("orbit-soffice-profile-doc-preview-1"));
        Path other = Files.createDirectories(tmp.resolve("something-111-else"));

        LibreOfficeConverter.deleteProfiles(tmp, pid -> pid == 111);

        assertThat(dead.getParent()).doesNotExist();
        assertThat(List.of(alive, old, other)).allMatch(Files::exists);
    }
}

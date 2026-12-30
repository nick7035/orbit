package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/** DB 조각 파일 읽기: 조각을 넘나들며 읽기, 건너뛰기(동영상 앞뒤 이동) */
class BlobResourceTest {

    static final byte[] DATA = "0123456789abcdefghij".getBytes(); // 20바이트, 조각 크기 8 → 8 + 8 + 4

    List<Integer> fetched = new ArrayList<>();

    BlobResource resource() {
        return new BlobResource("k", DATA.length, 8, no -> {
            fetched.add(no);
            return Arrays.copyOfRange(DATA, no * 8, Math.min(DATA.length, no * 8 + 8));
        });
    }

    @Test
    void 조각을_이어서_처음부터_끝까지_읽는다() throws IOException {
        var r = resource();

        assertThat(r.contentLength()).isEqualTo(20);
        try (InputStream in = r.getInputStream()) {
            assertThat(in.readAllBytes()).isEqualTo(DATA);
        }
        assertThat(fetched).containsExactly(0, 1, 2);
    }

    @Test
    void 한_바이트씩_읽어도_같다() throws IOException {
        try (InputStream in = resource().getInputStream()) {
            byte[] out = new byte[DATA.length];
            for (int i = 0; i < out.length; i++) {
                out[i] = (byte) in.read();
            }
            assertThat(out).isEqualTo(DATA);
            assertThat(in.read()).isEqualTo(-1);
        }
    }

    @Test
    void 건너뛰면_앞_조각은_가져오지_않는다() throws IOException {
        try (InputStream in = resource().getInputStream()) {
            assertThat(in.skip(17)).isEqualTo(17);
            assertThat(new String(in.readAllBytes())).isEqualTo("hij");
        }
        assertThat(fetched).containsExactly(2);
    }

    @Test
    void 끝을_넘어_건너뛰면_끝에서_멈춘다() throws IOException {
        try (InputStream in = resource().getInputStream()) {
            assertThat(in.skip(100)).isEqualTo(20);
            assertThat(in.read()).isEqualTo(-1);
        }
    }

    @Test
    void 읽을_때마다_새로_처음부터() throws IOException {
        var r = resource();
        try (InputStream a = r.getInputStream(); InputStream b = r.getInputStream()) {
            a.skip(10);
            assertThat(b.read()).isEqualTo('0');
        }
    }

    @Test
    void 조각이_모자라면_오류() {
        var r = new BlobResource("k", 20, 8, no -> new byte[2]);

        assertThatThrownBy(() -> r.getInputStream().readAllBytes()).isInstanceOf(IOException.class);
    }
}

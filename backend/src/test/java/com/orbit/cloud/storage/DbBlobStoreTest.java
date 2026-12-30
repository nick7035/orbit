package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

/** 공용 DB 저장: 조각으로 나눠 쓰기, 실패하면 지우기 (진짜 DB 없이) */
class DbBlobStoreTest {

    JdbcTemplate jdbc;
    DbBlobStore store;
    List<byte[]> chunks = new ArrayList<>();

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(startsWith("insert into file_blob_chunks"), anyString(), anyInt(), any(byte[].class)))
                .thenAnswer(inv -> {
                    chunks.add(inv.getArgument(3));
                    return 1;
                });
        store = new DbBlobStore(jdbc, 4, Clock.systemUTC());
    }

    @Test
    void 조각_크기로_나눠_쓰고_마지막에_크기를_적는다() throws IOException {
        long size = store.save("k", new ByteArrayInputStream("abcdefghij".getBytes()));

        assertThat(size).isEqualTo(10);
        assertThat(chunks).extracting(String::new).containsExactly("abcd", "efgh", "ij");
        verify(jdbc).update("insert into file_blobs (storage_key) values (?)", "k");
        verify(jdbc).update("update file_blobs set size_bytes = ? where storage_key = ?", 10L, "k");
    }

    @Test
    void 딱_떨어지는_크기도_빈_조각을_만들지_않는다() throws IOException {
        store.save("k", new ByteArrayInputStream("abcdefgh".getBytes()));

        assertThat(chunks).extracting(String::new).containsExactly("abcd", "efgh");
    }

    @Test
    void 빈_파일은_조각_없이_크기_0() throws IOException {
        assertThat(store.save("k", new ByteArrayInputStream(new byte[0]))).isZero();
        assertThat(chunks).isEmpty();
    }

    @Test
    void 읽다가_실패하면_쓴_것을_지운다() {
        InputStream broken = new InputStream() {
            int n;

            @Override
            public int read() throws IOException {
                if (n++ < 5) {
                    return 'x';
                }
                throw new IOException("끊김");
            }
        };

        assertThatThrownBy(() -> store.save("k", broken)).isInstanceOf(IOException.class);
        verify(jdbc).update("delete from file_blobs where storage_key = ?", "k");
    }

    @Test
    void DB가_실패해도_쓴_것을_지운다() {
        when(jdbc.update(startsWith("update file_blobs"), any(Long.class), eq("k")))
                .thenThrow(new DataAccessResourceFailureException("DB 끊김"));

        assertThatThrownBy(() -> store.save("k", new ByteArrayInputStream("ab".getBytes())))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(jdbc).update("delete from file_blobs where storage_key = ?", "k");
    }
}

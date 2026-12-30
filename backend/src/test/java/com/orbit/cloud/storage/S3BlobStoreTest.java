package com.orbit.cloud.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.model.UploadPartResponse;

/** S3 저장: 작은 파일은 한 번에, 큰 파일은 나눠서. 없는 파일·Range 읽기 */
class S3BlobStoreTest {

    S3Client s3;
    S3BlobStore store;
    List<String> uploadedParts;

    @BeforeEach
    void setUp() {
        s3 = mock(S3Client.class);
        store = new S3BlobStore(s3, "bucket", 4); // 4바이트씩 나눠 올려요
        uploadedParts = new ArrayList<>();
        when(s3.createMultipartUpload(any(CreateMultipartUploadRequest.class)))
                .thenReturn(CreateMultipartUploadResponse.builder().uploadId("up-1").build());
        when(s3.uploadPart(any(UploadPartRequest.class), any(RequestBody.class))).thenAnswer(inv -> {
            UploadPartRequest req = inv.getArgument(0);
            uploadedParts.add(read(inv.getArgument(1)));
            return UploadPartResponse.builder().eTag("etag-" + req.partNumber()).build();
        });
    }

    @Test
    void 작은_파일은_한_번에_올린다() throws Exception {
        var body = ArgumentCaptor.forClass(RequestBody.class);

        long size = store.save("2026/12/a", in("abc"));

        assertThat(size).isEqualTo(3);
        verify(s3).putObject(any(PutObjectRequest.class), body.capture());
        assertThat(read(body.getValue())).isEqualTo("abc");
        verify(s3, never()).createMultipartUpload(any(CreateMultipartUploadRequest.class));
    }

    @Test
    void 큰_파일은_나눠_올리고_순서대로_합친다() throws Exception {
        var complete = ArgumentCaptor.forClass(CompleteMultipartUploadRequest.class);

        long size = store.save("k", in("0123456789"));

        assertThat(size).isEqualTo(10);
        assertThat(uploadedParts).containsExactly("0123", "4567", "89");
        verify(s3).completeMultipartUpload(complete.capture());
        assertThat(complete.getValue().multipartUpload().parts())
                .extracting(p -> p.partNumber() + ":" + p.eTag())
                .containsExactly("1:etag-1", "2:etag-2", "3:etag-3");
    }

    @Test
    void 조각_크기로_딱_나눠떨어져도_빈_조각을_올리지_않는다() throws Exception {
        assertThat(store.save("k", in("01234567"))).isEqualTo(8);

        assertThat(uploadedParts).containsExactly("0123", "4567");
    }

    @Test
    void 나눠_올리다_실패하면_올리던_것을_취소한다() {
        when(s3.uploadPart(any(UploadPartRequest.class), any(RequestBody.class)))
                .thenReturn(UploadPartResponse.builder().eTag("e1").build())
                .thenThrow(S3Exception.builder().statusCode(500).message("boom").build());

        assertThatThrownBy(() -> store.save("k", in("0123456789"))).isInstanceOf(S3Exception.class);

        var abort = ArgumentCaptor.forClass(AbortMultipartUploadRequest.class);
        verify(s3).abortMultipartUpload(abort.capture());
        assertThat(abort.getValue().uploadId()).isEqualTo("up-1");
        verify(s3, never()).completeMultipartUpload(any(CompleteMultipartUploadRequest.class));
    }

    @Test
    void S3에_없으면_비어_있다() {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).build());

        assertThat(store.open("k")).isEmpty();
        assertThat(store.exists("k")).isFalse();
    }

    @Test
    void 권한이_없으면_없는_것으로_보지_않고_알린다() {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(403).build());

        assertThatThrownBy(() -> store.open("k")).isInstanceOf(S3Exception.class);
    }

    @Test
    void 처음부터_끝까지_읽는다() throws Exception {
        stubObject("hello world");

        var r = store.open("k").orElseThrow();

        assertThat(r.contentLength()).isEqualTo(11);
        try (InputStream s = r.getInputStream()) {
            assertThat(new String(s.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("hello world");
        }
    }

    @Test
    void 건너뛰면_그_위치부터_받는다() throws Exception {
        var req = stubObject("hello world");

        try (InputStream s = store.open("k").orElseThrow().getInputStream()) {
            assertThat(s.skip(6)).isEqualTo(6);
            assertThat(new String(s.readNBytes(5), StandardCharsets.UTF_8)).isEqualTo("world");
            assertThat(s.read()).isEqualTo(-1);
        }
        assertThat(req).extracting(GetObjectRequest::range).containsExactly("bytes=6-");
    }

    @Test
    void 읽다가_건너뛰면_새_위치부터_다시_받는다() throws Exception {
        var req = stubObject("hello world");

        try (InputStream s = store.open("k").orElseThrow().getInputStream()) {
            assertThat((char) s.read()).isEqualTo('h');
            s.skip(5);
            assertThat(new String(s.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("world");
        }
        assertThat(req).extracting(GetObjectRequest::range).containsExactly(null, "bytes=6-");
    }

    @Test
    void 빈_파일은_S3에_요청하지_않고_끝난다() throws Exception {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(0L).build());

        try (InputStream s = store.open("k").orElseThrow().getInputStream()) {
            assertThat(s.read()).isEqualTo(-1);
        }
        verify(s3, never()).getObject(any(GetObjectRequest.class));
    }

    /** head 와 getObject(Range 포함)를 흉내 내요. 받은 요청을 돌려줘요 */
    private List<GetObjectRequest> stubObject(String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        List<GetObjectRequest> requests = new ArrayList<>();
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength((long) bytes.length).build());
        when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(inv -> {
            GetObjectRequest req = inv.getArgument(0);
            requests.add(req);
            int from = req.range() == null ? 0 : Integer.parseInt(req.range().replaceAll("\\D", ""));
            return new ResponseInputStream<>(GetObjectResponse.builder().build(),
                    AbortableInputStream.create(new ByteArrayInputStream(bytes, from, bytes.length - from)));
        });
        return requests;
    }

    private static InputStream in(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(RequestBody body) {
        try (InputStream s = body.contentStreamProvider().newStream()) {
            var out = new ByteArrayOutputStream();
            s.transferTo(out);
            return out.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

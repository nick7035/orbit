package com.orbit.cloud.storage;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

import org.springframework.core.io.AbstractResource;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

/**
 * S3 에 있는 파일 하나. 읽을 때마다 새 스트림을 열어요.
 * 건너뛰기(skip)는 S3 에서 내려받지 않고 위치만 옮긴 뒤, 그 위치부터(Range) 받아요.
 * 그래서 동영상 앞뒤 이동(Range 요청)도 처음부터 다시 받지 않아요.
 */
class S3Resource extends AbstractResource {

    private final S3Client s3;
    private final String bucket;
    private final String key;
    private final long size;

    S3Resource(S3Client s3, String bucket, String key, long size) {
        this.s3 = s3;
        this.bucket = bucket;
        this.key = key;
        this.size = size;
    }

    @Override
    public String getDescription() {
        return "S3 파일 [" + bucket + "/" + key + "]";
    }

    @Override
    public boolean exists() {
        return true;
    }

    @Override
    public long contentLength() {
        return size;
    }

    @Override
    public long lastModified() {
        return 0;
    }

    @Override
    public InputStream getInputStream() {
        return new RangeStream();
    }

    /** 처음 읽을 때 지금 위치(pos)부터 받아요 */
    private final class RangeStream extends InputStream {

        private long pos;
        private ResponseInputStream<GetObjectResponse> in;

        private ResponseInputStream<GetObjectResponse> open() throws IOException {
            if (in == null) {
                var req = GetObjectRequest.builder().bucket(bucket).key(key);
                if (pos > 0) {
                    req.range("bytes=" + pos + "-");
                }
                try {
                    in = s3.getObject(req.build());
                } catch (SdkException e) {
                    throw new IOException("S3 파일을 읽지 못했어요: " + key, e);
                }
            }
            return in;
        }

        @Override
        public int read() throws IOException {
            if (pos >= size) {
                return -1;
            }
            int b = open().read();
            if (b >= 0) {
                pos++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            Objects.checkFromIndexSize(off, len, b.length);
            if (len == 0) {
                return 0;
            }
            if (pos >= size) {
                return -1;
            }
            int n = open().read(b, off, (int) Math.min(len, size - pos));
            if (n > 0) {
                pos += n;
            }
            return n;
        }

        @Override
        public long skip(long n) {
            if (n <= 0) {
                return 0;
            }
            long k = Math.min(n, size - pos);
            if (k > 0 && in != null) {
                drop(); // 다음에 읽을 때 새 위치부터 다시 받아요
            }
            pos += k;
            return k;
        }

        @Override
        public void close() {
            drop();
        }

        /** 다 받지 않은 연결은 끊어요 (남은 내용을 다 받으며 기다리지 않게) */
        private void drop() {
            if (in == null) {
                return;
            }
            try {
                if (pos < size) {
                    in.abort();
                }
                in.close();
            } catch (IOException | RuntimeException ignored) {
                // 닫다가 난 오류는 읽기 결과와 상관없어요
            } finally {
                in = null;
            }
        }
    }
}

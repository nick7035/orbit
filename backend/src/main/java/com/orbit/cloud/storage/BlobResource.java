package com.orbit.cloud.storage;

import java.io.IOException;
import java.io.InputStream;

import org.springframework.core.io.AbstractResource;

/**
 * DB 에 조각으로 저장된 파일 하나.
 * 읽을 때마다 새 스트림을 열고, 필요한 조각만 그때그때 가져와요.
 * 크기를 미리 알고 건너뛰기(skip)가 빨라서 동영상 앞뒤 이동(Range 요청)도 돼요.
 */
class BlobResource extends AbstractResource {

    /** 조각 하나를 가져오는 방법 */
    interface ChunkSource {
        byte[] chunk(int no) throws IOException;
    }

    private final String key;
    private final long size;
    private final int chunkSize;
    private final ChunkSource source;

    BlobResource(String key, long size, int chunkSize, ChunkSource source) {
        this.key = key;
        this.size = size;
        this.chunkSize = chunkSize;
        this.source = source;
    }

    @Override
    public String getDescription() {
        return "DB 파일 [" + key + "]";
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
        return new ChunkStream();
    }

    /** 지금 위치(pos)의 조각만 가져와 읽어요 */
    private final class ChunkStream extends InputStream {

        private long pos;
        private int loaded = -1;
        private byte[] buf;

        private void load() throws IOException {
            int no = (int) (pos / chunkSize);
            if (no != loaded) {
                buf = source.chunk(no);
                loaded = no;
            }
            if (buf.length <= (int) (pos % chunkSize)) {
                throw new IOException("파일 조각이 생각보다 작아요: " + key + " #" + no);
            }
        }

        @Override
        public int read() throws IOException {
            if (pos >= size) {
                return -1;
            }
            load();
            int b = buf[(int) (pos % chunkSize)] & 0xff;
            pos++;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            java.util.Objects.checkFromIndexSize(off, len, b.length);
            if (len == 0) {
                return 0;
            }
            if (pos >= size) {
                return -1;
            }
            load();
            int at = (int) (pos % chunkSize);
            int n = (int) Math.min(len, Math.min(buf.length - at, size - pos));
            System.arraycopy(buf, at, b, off, n);
            pos += n;
            return n;
        }

        @Override
        public long skip(long n) {
            if (n <= 0) {
                return 0;
            }
            long k = Math.min(n, size - pos);
            pos += k;
            return k;
        }

        @Override
        public int available() {
            if (loaded >= 0 && pos < size && pos / chunkSize == loaded) {
                return (int) Math.min(buf.length - pos % chunkSize, size - pos);
            }
            return 0;
        }
    }
}

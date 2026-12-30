package com.orbit.chat.link;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/**
 * 채팅에 올라온 링크의 제목·설명·그림을 서버가 대신 읽어 와요.
 * 아무 주소나 올릴 수 있으니, 우리 서버 안쪽이나 내부망을 읽는 데 쓰이지 않게 막아요:
 * <ul>
 *   <li>http·https, 기본 포트만. 주소에 아이디·비밀번호가 있으면 안 읽어요</li>
 *   <li>실제로 접속할 IP 를 찾는 순간({@link DnsResolver})에 공인 주소인지 봐요. 확인한 IP 로만 접속해서,
 *       이름은 바깥인데 IP 만 안쪽으로 바꿔치기해도 막혀요</li>
 *   <li>다른 주소로 넘기면(redirect) 넘긴 곳도 처음부터 똑같이 봐요 (3번까지)</li>
 *   <li>쿠키·로그인 정보는 안 보내고, 앞쪽 512KB·8초까지만 읽어요 (넘긴 곳까지 모두 합쳐 8초)</li>
 * </ul>
 */
@Component
public class LinkPreviewFetcher {

    private static final Logger log = LoggerFactory.getLogger(LinkPreviewFetcher.class);
    private static final int MAX_BYTES = 512 * 1024;
    private static final int MAX_REDIRECTS = 3;
    private static final int DEADLINE_SECONDS = 8;
    private static final int CACHE_SIZE = 1000;
    private static final long KEEP_MS = TimeUnit.HOURS.toMillis(6);
    private static final long KEEP_EMPTY_MS = TimeUnit.MINUTES.toMillis(10);

    private record Cached(LinkPreview preview, long until) {
    }

    private final Map<String, Cached> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_SIZE;
        }
    };
    /** 한꺼번에 읽는 수. 링크가 많은 방을 열어도 서버가 바빠지지 않게 */
    private final Semaphore slots = new Semaphore(8);
    private final ScheduledExecutorService deadline = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("link-preview-deadline").factory());
    private final CloseableHttpClient http = HttpClients.custom()
            .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                    .setDnsResolver(new PublicOnlyDns())
                    .setMaxConnTotal(16).setMaxConnPerRoute(4)
                    .setDefaultConnectionConfig(ConnectionConfig.custom()
                            .setConnectTimeout(Timeout.ofSeconds(3)).setSocketTimeout(Timeout.ofSeconds(4)).build())
                    .build())
            .setDefaultRequestConfig(RequestConfig.custom()
                    .setResponseTimeout(Timeout.ofSeconds(4)).setConnectionRequestTimeout(Timeout.ofSeconds(3)).build())
            .setUserAgent("Mozilla/5.0 (compatible; LinkPreview/1.0)")
            .disableRedirectHandling().disableCookieManagement().disableAuthCaching().disableAutomaticRetries()
            .build();

    /** 못 읽으면 {@link LinkPreview#EMPTY}. 오류를 던지지 않아요 */
    public LinkPreview fetch(String url) {
        synchronized (cache) {
            Cached hit = cache.get(url);
            if (hit != null && hit.until() > System.currentTimeMillis()) {
                return hit.preview();
            }
        }
        boolean got = false;
        try {
            got = slots.tryAcquire(5, TimeUnit.SECONDS);
            if (!got) {
                return LinkPreview.EMPTY; // 바쁠 때는 담아 두지 않아요. 다음에 열면 다시 읽어요
            }
            LinkPreview found = read(url);
            long keep = LinkPreview.EMPTY.equals(found) ? KEEP_EMPTY_MS : KEEP_MS;
            synchronized (cache) {
                cache.put(url, new Cached(found, System.currentTimeMillis() + keep));
            }
            return found;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return LinkPreview.EMPTY;
        } finally {
            if (got) {
                slots.release();
            }
        }
    }

    private LinkPreview read(String url) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(DEADLINE_SECONDS);
        try {
            URI uri = URI.create(url);
            for (int i = 0; i <= MAX_REDIRECTS; i++) {
                if (!allowed(uri)) {
                    return LinkPreview.EMPTY;
                }
                Step step = get(uri, end - System.nanoTime());
                if (step.next() == null) {
                    return step.preview();
                }
                uri = step.next();
            }
        } catch (IOException | IllegalArgumentException e) {
            // 주소에는 초대 코드 같은 것이 있을 수 있어서 기록에 남기지 않아요
            log.debug("링크 정보를 읽지 못했어요: {}", e.getClass().getSimpleName());
        }
        return LinkPreview.EMPTY;
    }

    static boolean allowed(URI uri) {
        String scheme = uri.getScheme();
        boolean https = "https".equalsIgnoreCase(scheme);
        return (https || "http".equalsIgnoreCase(scheme)) && uri.getHost() != null && uri.getRawUserInfo() == null
                && (uri.getPort() == -1 || uri.getPort() == (https ? 443 : 80));
    }

    record Step(URI next, LinkPreview preview) {
    }

    /** leftNanos: 남은 시간. 주소를 옮길 때마다 새로 세지 않아요 */
    Step get(URI uri, long leftNanos) throws IOException {
        if (leftNanos <= 0) {
            return new Step(null, LinkPreview.EMPTY);
        }
        HttpGet req = new HttpGet(uri);
        req.setHeader("Accept", "text/html,application/xhtml+xml");
        req.setHeader("Accept-Language", "ko,en;q=0.8");
        // 조금씩 천천히 보내는 사이트에 오래 붙잡히지 않게 통째로 끊어요
        ScheduledFuture<?> stop = deadline.schedule(req::cancel, leftNanos, TimeUnit.NANOSECONDS);
        try {
            return http.execute(req, res -> {
                int status = res.getCode();
                Header location = res.getFirstHeader("Location");
                Step step = new Step(null, LinkPreview.EMPTY);
                HttpEntity entity = res.getEntity();
                if (status >= 300 && status < 400 && location != null) {
                    step = new Step(uri.resolve(location.getValue()), null);
                } else if (status == 200 && entity != null) {
                    ContentType type = ContentType.parseLenient(entity.getContentType());
                    if (type != null && type.getMimeType() != null && type.getMimeType().contains("html")) {
                        Charset charset = type.getCharset();
                        step = new Step(null, LinkPreviewParser.parse(head(entity.getContent()), charset, uri));
                    }
                }
                req.cancel(); // 남은 본문은 받지 않고 끊어요
                return step;
            });
        } finally {
            stop.cancel(false);
        }
    }

    private static byte[] head(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while (out.size() < MAX_BYTES && (n = in.read(buf, 0, Math.min(buf.length, MAX_BYTES - out.size()))) > 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    @PreDestroy
    void close() throws IOException {
        deadline.shutdownNow();
        http.close();
    }

    /** 하나라도 공인 주소가 아니면 접속하지 않아요 */
    static final class PublicOnlyDns implements DnsResolver {
        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            InetAddress[] found = SystemDefaultDnsResolver.INSTANCE.resolve(host);
            for (InetAddress a : found) {
                if (!PublicAddress.is(a)) {
                    throw new UnknownHostException("공인 주소가 아니에요");
                }
            }
            return found;
        }

        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    }
}

package com.orbit.common.auth;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.common.realtime.ServerNotice;

/**
 * 로그인 출입증의 발급과 확인은 모두 여기서 해요.
 *
 * <p>회원마다 출입증 버전(users.token_version, V41)이 있고, 출입증의 ver 가 그 값과 같아야 통과해요.
 * 비밀번호를 바꾸면 버전을 올려서 그 전에 발급한 로그인을 모두 끊어요. 시각 대신 숫자를 쓰는 이유는 서버마다 시계가 달라서예요.
 *
 * <p>요청마다 DB 를 읽지 않게 버전을 30초 기억해요. 버전을 올리면 모든 서버에 알려 바로 고쳐 기억해요.
 * V41 을 아직 실행하지 않은 DB 에서는 버전을 확인하지 않아요 (지금처럼).
 */
@Component
public class UserTokens {

    private static final Logger log = LoggerFactory.getLogger(UserTokens.class);
    private static final long RECHECK_MS = 60_000;
    private static final long TTL_MS = 30_000;
    private static final int MAX_ENTRIES = 10_000;
    private static final String REVOKED = "token-revoked";

    /** expiresAt: 출입증이 끝나는 시각. 출입증이 아닌 개발용 헤더 로그인은 null */
    public record Session(long userId, int version, Instant expiresAt) {
    }

    private record Entry(int version, long expiresAt) {
    }

    private final JwtProvider jwt;
    private final JdbcTemplate jdbc;
    /** relay → 웹소켓 설정 → 로그인 확인 → 여기로 돌아와서, 쓸 때 가져와요 */
    private final ObjectProvider<RealtimeRelay> relay;
    private final Map<Long, Entry> cache = new ConcurrentHashMap<>();
    private volatile boolean ready;
    private volatile long checkedAt;

    public UserTokens(JwtProvider jwt, JdbcTemplate jdbc, ObjectProvider<RealtimeRelay> relay) {
        this.jwt = jwt;
        this.jdbc = jdbc;
        this.relay = relay;
    }

    /** V41 의 칸이 있는지. 있으면 계속 기억하고, 없으면 1분마다 다시 확인해요 */
    public boolean ready() {
        if (ready) {
            return true;
        }
        long now = System.currentTimeMillis();
        if (now - checkedAt < RECHECK_MS) {
            return false;
        }
        Boolean exists = jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                                where table_schema = current_schema() and table_name = 'users'
                                  and column_name = 'token_version')
                """, Boolean.class);
        ready = Boolean.TRUE.equals(exists);
        // 확인이 끝난 뒤에 적어야, 확인하는 동안 들어온 요청이 "없음"으로 넘어가지 않아요
        checkedAt = now;
        if (!ready) {
            log.warn("DB 에 출입증 버전 칸이 없어서 비밀번호를 바꿔도 다른 로그인이 끊기지 않아요. "
                    + "V41__token_version.sql 을 실행하면 1분 안에 켜져요");
        }
        return ready;
    }

    /** 지금 버전으로 출입증 만들기 (기억을 쓰지 않고 DB 를 읽어요) */
    public JwtProvider.Token issue(long userId) {
        return issue(userId, false);
    }

    /** 지금 버전으로 만들기. remember 가 true 면 "로그인 상태 유지" 기간이에요 */
    public JwtProvider.Token issue(long userId, boolean remember) {
        return issue(userId, currentVersion(userId), remember);
    }

    /** 정해진 버전으로 만들기. 그 사이 버전이 올라갔으면 이 출입증은 통과하지 못해요 */
    public JwtProvider.Token issue(long userId, int version) {
        return issue(userId, version, false);
    }

    /** 정해진 버전으로 만들기 + 로그인 상태 유지 여부 */
    public JwtProvider.Token issue(long userId, int version, boolean remember) {
        return jwt.issue(userId, ready() ? version : null, remember);
    }

    /** 이미 있는 로그인을 다른 곳(데스크톱 앱)에 넘겨줄 때. 원래 로그인이 끝나는 때에 같이 끝나요 */
    public JwtProvider.Token issueUntil(long userId, int version, Instant expiresAt) {
        return jwt.issueUntil(userId, ready() ? version : null, expiresAt);
    }

    /** 서명·만료·버전을 모두 통과하면 로그인 정보 */
    public Optional<Session> verify(String token) {
        JwtProvider.Verified v = jwt.verify(token).orElse(null);
        if (v == null) {
            return Optional.empty();
        }
        Session session = new Session(v.userId(), v.version(), v.expiresAt());
        return matches(session) ? Optional.of(session) : Optional.empty();
    }

    /** 이 로그인이 아직 살아 있는지 (웹소켓은 연결한 뒤에도 확인해요) */
    public boolean matches(Session session) {
        if (session.expiresAt() != null && !jwt.now().isBefore(session.expiresAt())) {
            return false;
        }
        if (!ready()) {
            return true;
        }
        long now = System.currentTimeMillis();
        Entry cached = cache.get(session.userId());
        // 출입증 버전이 기억보다 새것이면 기억이 낡은 거라 DB 를 다시 읽어요
        if (cached != null && cached.expiresAt() > now && session.version() <= cached.version()) {
            return session.version() == cached.version();
        }
        OptionalInt current = read("select token_version from users where id = ?", session.userId());
        return current.isPresent() && session.version() == remember(session.userId(), current.getAsInt());
    }

    /** DB 의 지금 버전. 칸이나 회원이 없으면 0 */
    public int currentVersion(long userId) {
        return ready() ? read("select token_version from users where id = ?", userId).orElse(0) : 0;
    }

    /** 이메일 로그인용: 비밀번호를 확인하기 <b>전에</b> 읽어야, 확인하는 사이 바뀐 비밀번호의 새 버전을 받지 않아요 */
    public int versionByEmail(String email) {
        return ready() ? read("select token_version from users where email = ?", email).orElse(0) : 0;
    }

    /** 회원 행을 잠그고 버전을 읽어요 (트랜잭션 안에서). 비밀번호 변경과 순서가 생겨요 */
    public int lockVersion(long userId) {
        if (!ready()) {
            // 칸이 없어도 행은 잠가야 소셜 연결 저장과 비밀번호 재설정의 순서가 생겨요
            read("select 1 from users where id = ? for update", userId);
            return 0;
        }
        return read("select token_version from users where id = ? for update", userId).orElse(0);
    }

    /** 버전 올리기 (비밀번호 저장과 같은 트랜잭션에서). 칸이 없으면 empty */
    public OptionalInt bumpVersion(long userId) {
        if (!ready()) {
            log.warn("출입증 버전 칸(V41)이 없어서 회원 {} 의 다른 로그인을 끊지 못했어요", userId);
            return OptionalInt.empty();
        }
        return read("update users set token_version = token_version + 1 where id = ? returning token_version", userId);
    }

    /** 저장(commit) 뒤에 불러요. 이 서버와 다른 서버의 기억을 새 버전으로 고쳐요 */
    public void notifyRevoked(long userId, int version) {
        remember(userId, version);
        try {
            relay.getObject().toServers(REVOKED, Map.of("userId", userId, "version", version));
        } catch (RuntimeException e) {
            // 이미 저장됐어요. 못 알린 서버도 30초 뒤에는 새 버전을 읽어요
            log.warn("출입증 끊김을 다른 서버에 알리지 못했어요: {}", e.getMessage());
        }
    }

    @EventListener
    public void onServerNotice(ServerNotice notice) {
        if (REVOKED.equals(notice.type()) && notice.data().get("userId") instanceof Number userId
                && notice.data().get("version") instanceof Number version) {
            if (!ready) {
                checkedAt = 0; // 다른 서버에는 칸이 생겼어요
            }
            remember(userId.longValue(), version.intValue());
        }
    }

    /** 버전은 늘기만 해요. 늦게 도착한 예전 값으로 덮지 않아요 */
    private int remember(long userId, int version) {
        if (cache.size() >= MAX_ENTRIES) {
            cache.clear();
        }
        return cache.merge(userId, new Entry(version, System.currentTimeMillis() + TTL_MS),
                (old, next) -> new Entry(Math.max(old.version(), next.version()), next.expiresAt())).version();
    }

    private OptionalInt read(String sql, Object arg) {
        List<Integer> rows = jdbc.queryForList(sql, Integer.class, arg);
        return rows.isEmpty() ? OptionalInt.empty() : OptionalInt.of(rows.get(0));
    }
}

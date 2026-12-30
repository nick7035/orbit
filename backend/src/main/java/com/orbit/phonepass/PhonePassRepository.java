package com.orbit.phonepass;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.common.auth.UserTokens;

@Repository
class PhonePassRepository {
    /** 살아 있는 등록: 기한이 남았고 등록할 때의 로그인 버전이 지금 값과 같은 줄 */
    private static final String LIVE = """
             from phone_passes p join users u on u.id = p.user_id
            where p.expires_at > now() and p.token_version = u.token_version""";

    private final JdbcTemplate jdbc;
    private final UserTokens tokens;
    private final TableCheck table;

    PhonePassRepository(JdbcTemplate jdbc, UserTokens tokens, Clock clock) {
        this.jdbc = jdbc;
        this.tokens = tokens;
        table = new TableCheck("phone_passes", "휴대폰 등록",
                () -> TableCheck.exists(jdbc, "orbit.phone_passes"), clock);
    }

    boolean ready() {
        return table.ready() && tokens.ready();
    }

    record Pass(long userId, OffsetDateTime expiresAt) {}

    Optional<Pass> find(String hash) {
        return jdbc.query("select p.user_id, p.expires_at" + LIVE + " and p.token_hash = ?",
                (rs, i) -> new Pass(rs.getLong(1), rs.getObject(2, OffsetDateTime.class)), hash).stream().findFirst();
    }

    /** 넘긴 것 중 살아 있는 것만. 한 번에 조회해요 */
    Set<String> live(Collection<String> hashes) {
        return new HashSet<>(jdbc.queryForList(
                "select p.token_hash" + LIVE + " and p.token_hash = any(string_to_array(?, ','))",
                String.class, String.join(",", hashes)));
    }

    List<PhonePassService.Phone> list(long userId, String currentHash) {
        return jdbc.query("select p.id, p.name, p.created_at, p.last_seen_at, p.expires_at, p.token_hash" + LIVE
                + " and p.user_id = ? order by p.created_at, p.id",
                (rs, i) -> new PhonePassService.Phone(rs.getLong(1), rs.getString(2),
                        rs.getObject(3, OffsetDateTime.class), rs.getObject(4, OffsetDateTime.class),
                        rs.getObject(5, OffsetDateTime.class), rs.getString(6).equals(currentHash)), userId);
    }

    void deleteByHash(String hash) {
        jdbc.update("delete from phone_passes where token_hash = ?", hash);
    }

    /**
     * 등록하기 전에 이 휴대폰 쿠키의 줄(누구 것이든)과 내 풀린 줄을 지워요.
     * 한 번에 id 순으로 잠가서, 두 사람이 서로의 옛 휴대폰을 동시에 등록해도 서로 기다리지 않아요
     */
    void clear(long userId, int version, String hash) {
        jdbc.update("""
                delete from phone_passes where id in (
                    select id from phone_passes
                     where token_hash = ? or (user_id = ? and (expires_at <= now() or token_version <> ?))
                     order by id for update)""", hash, userId, version);
    }

    int count(long userId) {
        return jdbc.queryForObject("select count(*) from phone_passes where user_id = ?", Integer.class, userId);
    }

    void insert(long userId, String hash, String name, int version) {
        jdbc.update("""
                insert into phone_passes(user_id, token_hash, name, token_version, expires_at)
                values (?, ?, ?, ?, now() + make_interval(days => ?))""",
                userId, hash, name, version, PhonePassService.DAYS);
    }

    /** 내 살아 있는 등록만 마지막으로 연 시각을 적어요. extend 면 기한도 늘려요 */
    boolean touch(long userId, String hash, boolean extend) {
        return jdbc.update("""
                update phone_passes p set last_seen_at = now(),
                       expires_at = case when ? then now() + make_interval(days => ?) else p.expires_at end
                  from users u
                 where u.id = p.user_id and p.user_id = ? and p.token_hash = ?
                   and p.expires_at > now() and p.token_version = u.token_version""",
                extend, PhonePassService.DAYS, userId, hash) > 0;
    }

    void delete(long userId, long id) {
        jdbc.update("delete from phone_passes where user_id = ? and id = ?", userId, id);
    }

    /** 비밀번호를 바꾼 휴대폰 남기기. 이미 풀린 등록은 되살리지 않아요 */
    void keep(long userId, String hash, int before, int after) {
        jdbc.update("""
                update phone_passes set token_version = ?
                 where user_id = ? and token_hash = ? and token_version = ? and expires_at > now()""",
                after, userId, hash, before);
    }
}
